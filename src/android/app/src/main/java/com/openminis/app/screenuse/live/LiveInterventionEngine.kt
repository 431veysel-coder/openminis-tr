package com.openminis.app.screenuse.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.openminis.app.MinisApp
import com.openminis.app.data.model.ProviderType
import com.openminis.app.screenuse.LiveScreenSession
import com.openminis.app.screenuse.ScreenUseController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-live-intervention-v2] Canlı Müdahale motoru — oturum durum makinesi.
 *
 * Akış: kullanıcı/ajan `start` → Gemini sağlayıcı + canlı model çözülür →
 * WebSocket açılır (`setup`) → ekran kareleri değişim kapısından geçerek
 * akar, mikrofon PCM'i gider → model sesle/metinle yanıtlar, araç çağrısı
 * gelirse `screen_read` ekran ağacını döner. Kullanıcı duraklatınca ses ve
 * kare akışı kesilir (yield).
 */
object LiveInterventionEngine {

    private const val FRAME_TICK_MS = 250L
    private const val TTL_TICK_MS = 1_000L
    private const val RENEW_BELOW_SEC = 120
    /** Güvenlik tavanı: oturum en fazla bu kadar açık kalabilir (yenileme bu tavanı aşamaz). */
    private const val MAX_SESSION_MS = 30 * 60 * 1000L
    private const val TAG_PREFIX = "live-v2"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    data class LiveStatus(
        val phase: LivePhase = LivePhase.IDLE,
        val model: String = "",
        val lane: LiveLane = LiveLane.NATIVE_REALTIME,
        val caption: String? = null,
        val framesSent: Int = 0,
        val audioChunksSent: Int = 0,
        val startedAtMs: Long = 0L,
        val lastError: String? = null,
        /** Mikrofon/sesli giriş bu oturumda gerçekten açık mı (pipeline hattında hayır). */
        val voiceInput: Boolean = false,
    )

    data class StartOutcome(val ok: Boolean, val message: String)

    private val _status = MutableStateFlow(LiveStatus())
    val status: StateFlow<LiveStatus> = _status.asStateFlow()

    private var transport: GeminiLiveTransport? = null
    private var mic: MicStream? = null
    private var speaker: SpeakerStream? = null
    private var frameJob: Job? = null
    private var ttlJob: Job? = null

    // [T-live-intervention-pipeline] Görgülü model hattı (Gemini Live faturalandırma istemez).
    private var pipelineChoice: LivePipelineRunner.Choice? = null
    private var tts: com.openminis.app.speech.TextToSpeechManager? = null
    @Volatile private var latestSnapshot: ScreenSnapshot? = null

    @Volatile private var appContext: Context? = null

    fun isRunning(): Boolean {
        val p = _status.value.phase
        return p != LivePhase.IDLE && p != LivePhase.STOPPED
    }

    private fun setPhase(phase: LivePhase, error: String? = null) {
        _status.value = _status.value.copy(
            phase = phase,
            lastError = error ?: _status.value.lastError,
        )
    }

    fun start(context: Context): StartOutcome {
        val ctx = context.applicationContext
        appContext = ctx
        if (isRunning()) return StartOutcome(false, "Canlı oturum zaten açık (${_status.value.phase}).")
        // [T-live-intervention-enabled] Ayarlardaki anahtar artık gerçekten kapı: kapalıysa oturum açılmaz.
        if (!LiveScreenSession.hasConsent(ctx)) {
            return StartOutcome(
                false,
                "Kullanıcı canlı ekran paylaşımını henüz onaylamadı. Ayarlar → Arka plan → 'Canlı ekran' " +
                    "veya 'Canlı müdahale' anahtarını onayladıktan sonra tekrar dene.",
            )
        }
        if (!LiveInterventionPrefs.enabled(ctx)) {
            return StartOutcome(
                false,
                "Canlı müdahale kapalı. Ayarlar → Arka plan → 'Canlı müdahale' anahtarını aç (ya da açıp tekrar dene).",
            )
        }
        if (ScreenUseController.isBlocked()) {
            return StartOutcome(false, "Ekran kullanımı duraklatıldı: ${ScreenUseController.blockedMessage()}")
        }
        // [T-live-intervention-pipeline] Önce görgülü model hattı: eğer açık bir görgülü
        // model (ör. qwen3-vl-30b) varsa ve kullanıcı pipeline tercih ettiyse native
        // Gemini Live'a hiç gerek kalmaz (Live faturalandırma istiyor).
        val pipe = LivePipelineRunner.resolve(ctx, LiveInterventionPrefs.modelOverride(ctx))
        if (pipe != null && LiveInterventionPrefs.preferPipeline(ctx)) {
            return startPipeline(ctx, pipe)
        }
        val resolved = resolveGemini(ctx)
            ?: return StartOutcome(
                false,
                "Görgülü model ya da Gemini anahtarı yok. Ayarlar → Sağlayıcılar'dan görgülü bir model " +
                    "(ör. qwen3-vl-30b) ya da Gemini ekleyin.",
            )
        val scale = LiveInterventionPrefs.frameScale(ctx)
        val voice = LiveInterventionPrefs.voiceName(ctx)
        LiveScreenSession.start(ctx, LiveScreenSession.MAX_TTL_SEC, by = "ai")
        _status.value = LiveStatus(
            phase = LivePhase.STARTING,
            model = resolved.model,
            lane = LiveLane.NATIVE_REALTIME,
            voiceInput = true,
            startedAtMs = System.currentTimeMillis(),
            lastError = null,
        )
        // Servis, motorun çalıştığını durumdan okur: önce durum, sonra servis.
        startSessionUi(ctx)
        speaker = SpeakerStream()
        connectTransport(ctx, resolved.apiKey, resolved.model, voice, scale)
        startTtlWatch(ctx)
        return StartOutcome(true, "Canlı müdahale başlıyor: ${resolved.model} · ${resolved.instanceLabel}")
    }

    private data class Resolved(val instanceId: String, val instanceLabel: String, val apiKey: String, val model: String)

    private fun resolveGemini(context: Context): Resolved? {
        val app = context as? MinisApp ?: return null
        val repo = app.providerRepositoryOrNull ?: return null
        val cfg = repo.config.value
        val instance = cfg.instances.firstOrNull { it.providerType == ProviderType.gemini && it.isEnabled }
            ?: return null
        val key = runCatching { repo.loadApiKey(instance.id) }.getOrNull().orEmpty()
        if (key.isBlank()) return null
        val override = LiveInterventionPrefs.modelOverride(context)
        val fromEntries = cfg.modelEntries
            .filter { it.providerInstanceId == instance.id }
            .map { it.model.id }
            .firstOrNull { LiveCapabilityPolicy.looksLikeLiveModel(it) }
        val model = listOf(override, fromEntries, GeminiLiveProtocol.DEFAULT_MODEL)
            .firstOrNull { !it.isNullOrBlank() }!!
        return Resolved(instance.id, instance.label.ifBlank { instance.id }, key, model)
    }

    /** [T-live-intervention-pipeline] Ekran karesi → görgülü model → kısa yanıt → seslendirme. */
    private fun startPipeline(ctx: Context, c: LivePipelineRunner.Choice): StartOutcome {
        val scale = LiveInterventionPrefs.frameScale(ctx)
        LiveScreenSession.start(ctx, LiveScreenSession.MAX_TTL_SEC, by = "ai")
        val canListen = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        _status.value = LiveStatus(
            phase = LivePhase.STARTING,
            model = c.modelId,
            lane = LiveLane.PIPELINE,
            startedAtMs = System.currentTimeMillis(),
            lastError = null,
            voiceInput = canListen,
        )
        startSessionUi(ctx)
        pipelineChoice = c
        ensureTts(ctx)
        startPipelineLoop(ctx, scale)
        if (canListen) startPipelineMic(ctx) else _status.value = _status.value.copy(
            lastError = "Mikrofon izni yok — sesli giriş kapalı (gözlemci)."
        )
        startTtlWatch(ctx)
        com.openminis.app.screenuse.LiveScreenMetrics.recordAction("intervention-start", c.modelId)
        com.openminis.app.screenuse.LiveScreenMetrics.audit(
            ctx, "intervention-start", c.modelId, JSONObject().put("lane", "pipeline"),
        )
        return StartOutcome(true, "Canlı müdahale (hat: görgülü model) başlıyor: ${c.displayName} · ${c.instanceLabel}")
    }

    /** [T-live-intervention-asr] Pipeline hattı için sesli giriş: sistem/ASR motoru
     *  konuşmayı metne çevirir → `say(text)` → son kare + metin modele gider.
     *  Böylece "sesli asistan" iddiası pipeline'da da doğru olur. */
    @Volatile private var asrActive = false

    private fun startPipelineMic(ctx: Context) {
        val mgr = com.openminis.app.speech.SpeechRecognitionManager
        runCatching { mgr.init(ctx) }
        asrActive = true
        armAsr(mgr)
    }

    private fun armAsr(mgr: com.openminis.app.speech.SpeechRecognitionManager) {
        if (!asrActive || !isRunning()) return
        runCatching {
            mgr.startRecording(
                onPartialOrFinal = { text, isFinal ->
                    if (isFinal && text.isNotBlank() && asrActive && isRunning()) {
                        say(text.trim())
                        scope.launch { delay(2_500); armAsr(mgr) }
                    }
                },
                onError = { _, _ ->
                    if (asrActive && isRunning()) scope.launch { delay(2_000); armAsr(mgr) }
                },
            )
        }
    }

    private fun stopPipelineMic() {
        asrActive = false
        runCatching { com.openminis.app.speech.SpeechRecognitionManager.cancelRecording() }
    }

    private fun ensureTts(ctx: Context) {
        if (tts != null) return
        runCatching {
            val m = com.openminis.app.speech.TextToSpeechManager()
            m.init(ctx)
            tts = m
        }
    }

    private fun speak(ctx: Context, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        ensureTts(ctx)
        // [T-live-intervention-asr] Pipeline'da TTS konuşurken dinlemeyi kes: aksi
        // halde mikrofon kendi sesini duyup sonsuz döngüye girer.
        val pipe = pipelineChoice != null
        if (pipe) stopPipelineMic()
        runCatching { tts?.speak(clean) }
        if (pipe) {
            scope.launch {
                val deadline = System.currentTimeMillis() + 20_000
                while (isActive && isRunning() && System.currentTimeMillis() < deadline) {
                    val speaking = runCatching { tts?.isSpeaking?.value == true }.getOrDefault(false)
                    if (!speaking) break
                    delay(300)
                }
                delay(600)
                if (isRunning() && pipelineChoice != null && _status.value.phase != LivePhase.PAUSED_BY_USER) {
                    startPipelineMic(ctx)
                }
            }
        }
    }

    private fun startPipelineLoop(ctx: Context, scale: Float) {
        frameJob?.cancel()
        frameJob = scope.launch {
            val source: FrameSource = AccessibilityFrameSource()
            val gate = ScreenChangeGate(activeGapMs = 1_500, quietGapMs = 6_000)
            setPhase(LivePhase.WATCHING)
            while (isActive && isRunning()) {
                val choice = pipelineChoice ?: break
                val snap = withContext(Dispatchers.IO) {
                    source.capture(scale = scale, includeJpeg = true, includeTree = true)
                }
                if (snap?.jpeg != null) {
                    latestSnapshot = snap
                    val decision = gate.decide(SystemClock.elapsedRealtime(), snap.signature ?: IntArray(0))
                    if (decision.emit) {
                        setPhase(LivePhase.LISTENING)
                        val answer = LivePipelineRunner.ask(
                            ctx, choice, snap, LivePipelineRunner.SCREEN_PROMPT, PIPELINE_INSTRUCTION,
                        )
                        if (!answer.isNullOrBlank()) {
                            _status.value = _status.value.copy(
                                caption = answer,
                                framesSent = _status.value.framesSent + 1,
                            )
                            com.openminis.app.screenuse.LiveScreenMetrics.recordFrame(
                                0L, snap.jpeg?.size ?: 0, "pipeline",
                            )
                            speak(ctx, answer)
                        }
                        if (isRunning()) setPhase(LivePhase.WATCHING)
                    }
                } else {
                    _status.value = _status.value.copy(lastError = source.lastError ?: "kare alınamadı")
                }
                delay(400)
            }
        }
    }

    private fun connectTransport(ctx: Context, apiKey: String, model: String, voice: String, scale: Float) {
        transport?.close()
        val t = GeminiLiveTransport(
            apiKey = apiKey,
            model = model,
            systemInstruction = SYSTEM_INSTRUCTION,
            voiceName = voice,
            tools = liveTools(),
            onEvent = { ev -> scope.launch { handleEvent(ctx, ev, scale) } },
            onClosed = { reason -> scope.launch { handleClosed(reason) } },
        )
        transport = t
        t.connect()
    }

    private suspend fun handleEvent(ctx: Context, ev: LiveServerEvent, scale: Float) {
        when (ev) {
            is LiveServerEvent.SetupComplete -> {
                setPhase(LivePhase.WATCHING)
                startFrameLoop(ctx, scale)
                startMic(ctx)
            }
            is LiveServerEvent.ServerContent -> {
                ev.audioPcm?.let { speaker?.write(it) }
                ev.text?.let { _status.value = _status.value.copy(caption = it) }
                if (ev.interrupted) speaker?.flush()
                if (ev.turnComplete) setPhase(LivePhase.WATCHING)
            }
            is LiveServerEvent.ToolCall -> respondToToolCall(ctx, ev)
            is LiveServerEvent.GoAway -> {
                setPhase(LivePhase.RECONNECTING)
                transport?.close()
            }
            is LiveServerEvent.SessionResumption -> Unit
            is LiveServerEvent.Error -> setPhase(LivePhase.DEGRADED, ev.message)
            is LiveServerEvent.Unknown -> Unit
        }
    }

    private suspend fun respondToToolCall(ctx: Context, call: LiveServerEvent.ToolCall) {
        val response = when (call.name) {
            "screen_read" -> {
                val snap = withContext(Dispatchers.IO) {
                    AccessibilityFrameSource().capture(scale = 0.3f, includeJpeg = false, includeTree = true)
                }
                val text = snap?.treeText ?: "Ekran ağacı okunamadı (erişilebilirlik servisi kapalı olabilir)."
                JSONObject().put("text", text.take(6000))
            }
            "stop_live" -> {
                scope.launch { stop() }
                JSONObject().put("ok", true)
            }
            else -> JSONObject().put("error", "bilinmeyen araç: ${call.name}")
        }
        transport?.sendToolResponse(call.id, call.name, response.toString())
    }

    private suspend fun handleClosed(reason: String?) {
        if (!isRunning()) return
        val phase = _status.value.phase
        if (phase == LivePhase.RECONNECTING && appContext != null) {
            val ctx = appContext!!
            val resolved = resolveGemini(ctx) ?: run { setPhase(LivePhase.DEGRADED, "Sağlayıcı bulunamadı"); return }
            delay(1_000)
            connectTransport(ctx, resolved.apiKey, resolved.model, LiveInterventionPrefs.voiceName(ctx), LiveInterventionPrefs.frameScale(ctx))
            return
        }
        setPhase(LivePhase.STOPPED, reason)
        cleanup()
    }

    private fun startFrameLoop(ctx: Context, scale: Float) {
        frameJob?.cancel()
        frameJob = scope.launch {
            val source: FrameSource = AccessibilityFrameSource()
            val gate = ScreenChangeGate()
            while (isActive && isRunning()) {
                val snap = withContext(Dispatchers.IO) {
                    source.capture(scale = scale, includeJpeg = true, includeTree = false)
                }
                if (snap?.jpeg != null) {
                    val sig = snap.signature ?: IntArray(0)
                    val decision = gate.decide(SystemClock.elapsedRealtime(), sig)
                    if (decision.emit) {
                        if (transport?.sendFrame(snap.jpeg) == true) {
                            _status.value = _status.value.copy(
                                framesSent = _status.value.framesSent + 1,
                                caption = _status.value.caption,
                            )
                            com.openminis.app.screenuse.LiveScreenMetrics.recordFrame(
                                0L, snap.jpeg.size, "live-realtime",
                            )
                        }
                    }
                } else {
                    _status.value = _status.value.copy(lastError = source.lastError ?: "kare alınamadı")
                }
                delay(FRAME_TICK_MS)
            }
        }
    }

    private fun startMic(ctx: Context) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _status.value = _status.value.copy(lastError = "Mikrofon izni yok — sesli giriş kapalı.")
            return
        }
        mic?.stop()
        val m = MicStream(sampleRate = 16_000) { chunk ->
            if (transport?.sendAudio(chunk) == true) {
                _status.value = _status.value.copy(audioChunksSent = _status.value.audioChunksSent + 1)
            }
        }
        mic = m
        if (!m.start()) {
            _status.value = _status.value.copy(lastError = "Mikrofon başlatılamadı.")
        }
    }

    private fun startTtlWatch(ctx: Context) {
        ttlJob?.cancel()
        ttlJob = scope.launch {
            while (isActive && isRunning()) {
                // [T-live-intervention-ttl] Oturum motor çalıştığı sürece yaşar: süre
                // dolmadan yenilenir; yalnızca kullanıcı dışarıdan kapatırsa (anahtar /
                // live_screen stop) motor durur. Eski davranış: 120 sn sonra kendiliğinden
                // ölüyordu ve araç açıklamasındaki "uzun TTL" iddiası yalan oluyordu.
                val s = LiveScreenSession.state.value
                if (!s.active) {
                    setPhase(LivePhase.STOPPED, "oturum kullanıcı tarafından kapatıldı")
                    stop()
                    break
                }
                val started = _status.value.startedAtMs
                if (started > 0 && System.currentTimeMillis() - started > MAX_SESSION_MS) {
                    setPhase(LivePhase.STOPPED, "oturum güvenlik tavanına ulaştı (30 dk)")
                    stop()
                    break
                }
                if (LiveScreenSession.remainingSec() < RENEW_BELOW_SEC) {
                    LiveScreenSession.start(ctx, LiveScreenSession.MAX_TTL_SEC, by = "ai")
                }
                delay(TTL_TICK_MS)
            }
        }
    }

    /** Ön plan servisi + kalıcı bildirim (ekranda durdurma düğmesi + arka planda mikrofon).
     *  Servis `microphone` FGS tipiyle bildirildi: RECORD_AUDIO yoksa tip doğrulaması
     *  SecurityException atar → o durumda servisi hiç başlatma (gözlemci modu). */
    private fun startSessionUi(ctx: Context) {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        runCatching {
            val i = android.content.Intent(ctx, com.openminis.app.service.LiveInterventionService::class.java)
            i.action = com.openminis.app.service.LiveInterventionService.ACTION_START
            ContextCompat.startForegroundService(ctx, i)
        }
    }

    private fun stopSessionUi(ctx: Context?) {
        val c = ctx ?: return
        runCatching {
            val i = android.content.Intent(c, com.openminis.app.service.LiveInterventionService::class.java)
            i.action = com.openminis.app.service.LiveInterventionService.ACTION_STOP
            c.startService(i)
        }
    }

    fun pauseByUser() {
        if (!isRunning()) return
        mic?.stop()
        stopPipelineMic()
        speaker?.flush()
        frameJob?.cancel()
        setPhase(LivePhase.PAUSED_BY_USER)
    }

    fun resumeByUser(context: Context) {
        if (_status.value.phase != LivePhase.PAUSED_BY_USER) return
        val ctx = context.applicationContext
        setPhase(LivePhase.WATCHING)
        if (pipelineChoice != null) {
            startPipelineLoop(ctx, LiveInterventionPrefs.frameScale(ctx))
            if (_status.value.voiceInput) startPipelineMic(ctx)
        } else {
            startFrameLoop(ctx, LiveInterventionPrefs.frameScale(ctx))
            startMic(ctx)
        }
    }

    /** Modelin konuşmasına metinle araya gir (kullanıcının "şunu söyle" komutu). */
    fun say(text: String): Boolean {
        // [T-live-intervention-pipeline] Görgülü model hattında: son kare + kullanıcı metni → yanıt → ses.
        val pipe = pipelineChoice
        if (pipe != null) {
            val ctx = appContext ?: return false
            scope.launch {
                val answer = LivePipelineRunner.ask(ctx, pipe, latestSnapshot, text, SYSTEM_INSTRUCTION)
                if (!answer.isNullOrBlank()) {
                    _status.value = _status.value.copy(caption = answer)
                    speak(ctx, answer)
                }
            }
            return true
        }
        val t = transport ?: return false
        return t.sendText(text)
    }

    fun stop() {
        val wasRunning = isRunning()
        val ctx = appContext
        transport?.close()
        cleanup()
        // Bildirimdeki "Durdur" da stop() çağırır: zaten durmuşsa servise tekrar
        // startService göndermeyip yineleme döngüsünü kesiyoruz.
        if (wasRunning) {
            stopSessionUi(ctx)
            com.openminis.app.screenuse.LiveScreenMetrics.recordAction("intervention-stop")
            com.openminis.app.screenuse.LiveScreenMetrics.audit(ctx, "intervention-stop")
        }
        // lastError korunur: "neden durdu" (süre doldu / kullanıcı kapattı) kaybolmasın.
        _status.value = LiveStatus(phase = LivePhase.STOPPED, lastError = _status.value.lastError)
    }

    private fun cleanup() {
        frameJob?.cancel()
        stopPipelineMic()
        ttlJob?.cancel()
        scope.coroutineContext.cancelChildren()
        mic?.stop(); mic = null
        speaker?.stop(); speaker = null
        transport = null
        runCatching { tts?.stop() }
        tts = null
        pipelineChoice = null
        latestSnapshot = null
        runCatching { if (LiveScreenSession.isActive()) { appContext?.let { LiveScreenSession.stop(it) } ?: LiveScreenSession.stop() } }
        _status.value = _status.value.copy(phase = if (_status.value.phase == LivePhase.DEGRADED) LivePhase.DEGRADED else LivePhase.STOPPED)
    }

    internal val PIPELINE_INSTRUCTION: String = """
        Sen Minis X Ultra'nın ekran gözlemcisisin. Kullanıcının Android ekranının anlık karelerini
        görüyorsun; sesli giriş YOK, kullanıcı metinle yazar. Kısa, net konuş. Ekranda bir sorun ya da
        fırsat görürsen tek cümleyle söyle; uzun açıklama yapma.
    """.trimIndent()

    val SYSTEM_INSTRUCTION: String = """
        Sen Minis X Ultra'nın canlı müdahale asistanısın. Kullanıcının Android ekranını canlı görüyorsun
        ve sesini duyuyorsun. Kısa, net, doğrudan konuş; gereksiz açıklama yapma. Ekranda gördüğün
        bir sorunu ya da fırsatı fark ettiğinde kullanıcıya tek cümleyle söyle. Erişilebilirlik
        ağacının metni gerekiyorsa screen_read aracını çağır. Kullanıcı işlemi bitirmek isterse
        stop_live aracını çağır.
    """.trimIndent()

    internal fun liveTools(): List<JSONObject> = listOf(
        JSONObject().put(
            "functionDeclarations",
            JSONArray()
                .put(
                    JSONObject()
                        .put("name", "screen_read")
                        .put("description", "Ekranın erişilebilirlik ağacını metin döker (etiket, düğme, koordinat).")
                        .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject())),
                )
                .put(
                    JSONObject()
                        .put("name", "stop_live")
                        .put("description", "Canlı ekran oturumunu kapatır.")
                        .put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject())),
                ),
        ),
    )
}
