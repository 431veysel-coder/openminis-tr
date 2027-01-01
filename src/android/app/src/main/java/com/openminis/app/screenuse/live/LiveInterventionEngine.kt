package com.openminis.app.screenuse.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.openminis.app.MinisApp
import com.openminis.app.data.model.ProviderType
import com.openminis.app.screenuse.LiveScreenSession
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

    private var transport: LiveNativeTransport? = null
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
        // [T-canli-ekran-03-model] sağlayıcı politikasını assets'ten tazele
        ProviderLivePolicy.load(ctx)
        if (isRunning()) return StartOutcome(false, "Canlı oturum zaten açık (${_status.value.phase}).")
        // [T-canli-ekran-00-guvenlik] Tek kapı: consent + live_screen + live_intervention + duraklatma.
        LiveGate.canStart(ctx).let { v ->
            if (!v.allowed) return StartOutcome(false, v.reason ?: "canlı ekran izni yok")
        }
        // [T-live-intervention-pipeline] Önce görgülü model hattı: eğer açık bir görgülü
        // model (ör. qwen3-vl-30b) varsa ve kullanıcı pipeline tercih ettiyse native
        // Gemini Live'a hiç gerek kalmaz (Live faturalandırma istiyor).
        val pipe = LivePipelineRunner.resolve(ctx, LiveInterventionPrefs.modelOverride(ctx))
        if (pipe != null && LiveInterventionPrefs.preferPipeline(ctx)) {
            return startPipeline(ctx, pipe)
        }
        val resolved = resolveNative(ctx)
        if (resolved == null) {
            // [T-canli-ekran-08-faz3-native] native hat yoksa görgülü modele düş (fallback).
            val fallbackPipe = LivePipelineRunner.resolve(ctx, LiveInterventionPrefs.modelOverride(ctx))
            if (fallbackPipe != null) return startPipeline(ctx, fallbackPipe)
            return StartOutcome(
                false,
                "Canlı için uygun model yok. Ayarlar → Sağlayıcılar'dan görgülü bir model " +
                    "(ör. qwen3-vl-30b) ya da canlı destekli bir sağlayıcı (Gemini, OpenAI, xAI) ekleyin.",
            )
        }
        currentProviderType = resolved.providerType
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
        startGoalWatcher(ctx)
        speaker = SpeakerStream()
        connectTransport(ctx, resolved.apiKey, resolved.model, voice, scale)
        startTtlWatch(ctx)
        return StartOutcome(true, "Canlı müdahale başlıyor: ${resolved.model} · ${resolved.instanceLabel}")
    }

    private data class Resolved(
        val instanceId: String, val instanceLabel: String, val apiKey: String, val model: String,
        val providerType: String = "gemini",
    )

    /**
     * [T-canli-ekran-03-model] Sağlayıcıdan bağımsız gerçek zamanlı hat seçimi.
     * `provider_live.json` içinde `native` satırı olan her sağlayıcı adaydır
     * (bugün gemini; yarın OpenAI/xAI satırı eklenirse otomatik aday olur).
     * Kullanıcının `modelOverride` seçimi önce gelir.
     */
    private fun resolveNative(context: Context): Resolved? {
        val app = context as? MinisApp ?: return null
        val repo = app.providerRepositoryOrNull ?: return null
        val cfg = repo.config.value
        val override = LiveInterventionPrefs.modelOverride(context).trim()
        // 1) Kullanıcı seçimi: o modele ait etkin örnek + native satırı olan sağlayıcı
        if (override.isNotEmpty()) {
            val e = cfg.modelEntries.firstOrNull { it.uuid == override || it.model.id == override }
            if (e != null) {
                val inst = cfg.instances.firstOrNull { it.id == e.providerInstanceId && it.isEnabled }
                if (inst != null && ProviderLivePolicy.hasNative(inst.providerType.name)) {
                    val key = runCatching { repo.loadApiKey(inst.id) }.getOrNull().orEmpty()
                    if (key.isNotBlank()) {
                        return Resolved(inst.id, inst.label.ifBlank { inst.id }, key, e.model.id, inst.providerType.name)
                    }
                }
            }
        }
        // 2) native satırı olan ilk etkin sağlayıcı
        for (inst in cfg.instances.filter { it.isEnabled }) {
            if (!ProviderLivePolicy.hasNative(inst.providerType.name)) continue
            val key = runCatching { repo.loadApiKey(inst.id) }.getOrNull().orEmpty()
            if (key.isBlank()) continue
            val fromEntries = cfg.modelEntries
                .filter { it.providerInstanceId == inst.id }
                .map { it.model.id }
                .firstOrNull { LiveCapabilityPolicy.looksLikeLiveModel(it) }
            val model = listOf(fromEntries, ProviderLivePolicy.nativeModel(inst.providerType.name), GeminiLiveProtocol.DEFAULT_MODEL)
                .firstOrNull { !it.isNullOrBlank() }!!
            return Resolved(inst.id, inst.label.ifBlank { inst.id }, key, model, inst.providerType.name)
        }
        return null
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
        startGoalWatcher(ctx)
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

    /** [T-canli-ekran-00-guvenlik] Eylem hiz siniri + onay penceresi defteri. */
    @Volatile private var actionLedger: LiveActionGuard.Ledger? = null

    /** [T-canli-ekran-02-arac] delegate_task ile gelen görev kuyruğu (04-gorev parçası tüketir). */
    val pendingGoals: java.util.concurrent.ConcurrentLinkedDeque<String> =
        java.util.concurrent.ConcurrentLinkedDeque()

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
                        // [T-canli-ekran-04-gorev] doğal dil → niyet → eylem / ajan görevi
                        val c = appContext
                        if (c != null) {
                            scope.launch { runCatching { handleUtterance(c, text.trim()) } }
                            scope.launch { delay(2_500); armAsr(mgr) }
                        }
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
            val source: FrameSource = LiveFrameSources.pick(ctx) ?: AccessibilityFrameSource()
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
        // [T-canli-ekran-08-faz3-native] taşıma seçimi sağlayıcı politikasından:
        // gemini → BidiGenerateContent, openai_realtime → OpenAI/xAI Realtime.
        val protocol = ProviderLivePolicy.protocol(currentProviderType) ?: "gemini"
        val onEv: (LiveServerEvent) -> Unit = { ev -> scope.launch { handleEvent(ctx, ev, scale) } }
        val onCl: (String?) -> Unit = { reason -> scope.launch { handleClosed(reason) } }
        val t: LiveNativeTransport = if (protocol == "openai_realtime") {
            OpenAiRealtimeTransport(
                apiKey = apiKey,
                model = model,
                systemInstruction = SYSTEM_INSTRUCTION,
                voiceName = voice,
                tools = liveTools(),
                baseUrl = ProviderLivePolicy.baseUrl(currentProviderType)
                    .ifBlank { OpenAiRealtimeProtocol.BASE_OPENAI },
                onEvent = onEv,
                onClosed = onCl,
            )
        } else {
            GeminiLiveTransport(
                apiKey = apiKey,
                model = model,
                systemInstruction = SYSTEM_INSTRUCTION,
                voiceName = voice,
                tools = liveTools(),
                onEvent = onEv,
                onClosed = onCl,
            )
        }
        transport = t
        t.connect()
    }

    /** [T-canli-ekran-08-faz3-native] Şu an çözülmüş native sağlayıcının tür adı. */
    @Volatile private var currentProviderType: String = "gemini"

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
        // [T-canli-ekran-00-guvenlik] Eylem korumasi (pause / hiz siniri / yasak / bilinmeyen).
        val guardLedger = actionLedger ?: LiveActionGuard.Ledger().also { actionLedger = it }
        val gateVerdict = LiveActionGuard.decide(
            guardLedger, call.name, SystemClock.elapsedRealtime(),
            paused = _status.value.phase == LivePhase.PAUSED_BY_USER,
        )
        if (!gateVerdict.allowed) {
            val err = JSONObject().put("ok", false).put("error", gateVerdict.reason ?: "reddedildi")
            transport?.sendToolResponse(call.id, call.name, err.toString())
            return
        }
        if (call.name == "stop_live") {
            scope.launch { stop() }
            transport?.sendToolResponse(call.id, call.name, JSONObject().put("ok", true).toString())
            return
        }
        if (call.name == "delegate_task") {
            // [T-canli-ekran-02-arac] Çok adımlı görev ajan döngüsüne devredilir
            // (canli-ekran-04-gorev): kuyruğa yazılır, model kullanıcıya "üzerindeyim" der.
            val goal = runCatching { JSONObject(call.argsJson).optString("goal") }.getOrNull().orEmpty()
            pendingGoals.addLast(goal.take(500))
            val ack = JSONObject().put("ok", true).put("detail", "görev kuyruğa alındı").put("queued", pendingGoals.size)
            transport?.sendToolResponse(call.id, call.name, ack.toString())
            return
        }
        val argsObj = runCatching { JSONObject(call.argsJson) }.getOrNull() ?: JSONObject()
        val args: Map<String, Any?> = buildMap {
            argsObj.keys().forEach { k -> put(k, argsObj.opt(k)) }
        }
        val res = withContext(Dispatchers.IO) { LiveActionExecutor.execute(ctx, call.name, args) }
        val response = if (res.ok) {
            JSONObject().put("ok", true).put("detail", res.detail)
        } else {
            JSONObject().put("ok", false).put("error", res.error ?: "başarısız")
        }
        com.openminis.app.screenuse.LiveScreenMetrics.audit(
            ctx, "live_" + call.name, res.detail.take(120), JSONObject().put("ok", res.ok),
        )
        transport?.sendToolResponse(call.id, call.name, response.toString())
    }

    private suspend fun handleClosed(reason: String?) {
        if (!isRunning()) return
        val phase = _status.value.phase
        if (phase == LivePhase.RECONNECTING && appContext != null) {
            val ctx = appContext!!
            val resolved = resolveNative(ctx) ?: run { setPhase(LivePhase.DEGRADED, "Sağlayıcı bulunamadı"); return }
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
            // [T-canli-ekran-01-akis] Kaynak düşüş zinciri + hız sözleşmesi.
            val contract = LiveInterventionPrefs.frameContract(ctx)
            val source: FrameSource = LiveFrameSources.pick(ctx) ?: AccessibilityFrameSource()
            val gate = ScreenChangeGate()
            var lastSentMs = 0L
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            while (isActive && isRunning()) {
                // [T-canli-ekran-08-faz3-native] ekran kapalıyken kare üretilmez.
                if (pm != null && !(com.openminis.app.vscreen.VscreenBackgroundLifecycle.framesAllowed(pm.isInteractive))) {
                    delay(contract.intervalMs)
                    continue
                }
                // [T-canli-ekran-00-guvenlik] Hassas uygulama öndeyse kare GÖNDERİLMEZ.
                val fg = runCatching {
                    com.openminis.app.accessibility.MinisAccessibilityService.getInstance()?.foregroundPackage()?.first
                }.getOrNull()
                if (LiveSensitiveApps.shouldSkipFrame(ctx, fg)) {
                    com.openminis.app.screenuse.LiveScreenMetrics.recordSkipped("sensitive-app")
                    delay(FRAME_TICK_MS)
                    continue
                }
                val snap = withContext(Dispatchers.IO) {
                    source.capture(
                        scale = contract.scale,
                        includeJpeg = true,
                        includeTree = false,
                        jpegQuality = contract.jpegQuality,
                    )
                }
                if (snap?.jpeg != null) {
                    val nowMs = SystemClock.elapsedRealtime()
                    val sig = snap.signature ?: IntArray(0)
                    val decision = gate.decide(nowMs, sig)
                    // [T-canli-ekran-01-akis] Değişim yoksa kalp atışı: heartbeatMs geçince yine gönder.
                    val heartbeat = lastSentMs == 0L || nowMs - lastSentMs >= contract.heartbeatMs
                    if (decision.emit || heartbeat) {
                        if (!decision.emit) com.openminis.app.screenuse.LiveScreenMetrics.recordForced()
                        // Tek kare tavanı: aşılırsa kalite kademeli düşer (en çok 2 basamak).
                        var jpeg: ByteArray = snap.jpeg ?: ByteArray(0)
                        var attempt = 1
                        while (jpeg.size > contract.maxFrameBytes && attempt <= 2) {
                            val retry = withContext(Dispatchers.IO) {
                                source.capture(
                                    scale = contract.scale,
                                    includeJpeg = true,
                                    includeTree = false,
                                    jpegQuality = contract.qualityFor(attempt),
                                )
                            }
                            if (retry?.jpeg == null) break
                            jpeg = retry.jpeg
                            attempt++
                        }
                        if (transport?.sendFrame(jpeg) == true) {
                            lastSentMs = nowMs
                            LiveFrameHistory.record(nowMs, jpeg.size, sig, snap.secure, fg)
                            _status.value = _status.value.copy(
                                framesSent = _status.value.framesSent + 1,
                                caption = _status.value.caption,
                            )
                            com.openminis.app.screenuse.LiveScreenMetrics.recordFrame(
                                0L, jpeg.size, "live-realtime",
                            )
                        }
                    } else {
                        com.openminis.app.screenuse.LiveScreenMetrics.recordSkipped("unchanged")
                    }
                } else {
                    _status.value = _status.value.copy(lastError = source.lastError ?: "kare alınamadı")
                }
                delay(contract.intervalMs)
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
    /** [T-canli-ekran-04-gorev] delegate_task kuyruğunu tüketen gözcü. */
    private var goalJob: Job? = null

    private fun startGoalWatcher(ctx: Context) {
        if (goalJob?.isActive == true) return
        goalJob = scope.launch {
            while (isActive && isRunning()) {
                val goal = pendingGoals.pollFirst()
                if (goal == null) {
                    delay(400)
                    continue
                }
                val task = LiveTaskLedger.enqueue(goal, System.currentTimeMillis())
                val sid = LiveTaskRunner.sessionFor(ctx)
                LiveTaskLedger.begin(task.id, sid, System.currentTimeMillis())
                announce(ctx, "üzerindeyim: " + goal.take(60))
                val (ok, summary) = LiveTaskRunner.runGoal(ctx, goal) { msg ->
                    _status.value = _status.value.copy(caption = msg.take(160))
                }
                LiveTaskLedger.finish(task.id, ok, summary, System.currentTimeMillis())
                announce(ctx, if (ok) "bitti: " + summary.take(120) else "yapamadım: " + summary.take(120))
                com.openminis.app.screenuse.LiveScreenMetrics.audit(
                    ctx, "live_delegate", summary.take(120), JSONObject().put("ok", ok),
                )
            }
        }
    }

    /** [T-canli-ekran-04-gorev] Sesli anons: caption + TTS (pipeline'da konuşur). */
    private fun announce(ctx: Context, text: String) { _status.value = _status.value.copy(caption = text.take(160)); speak(ctx, text) }

    /**
     * [T-canli-ekran-04-gorev] ASR metni → doğal dil yönlendirici → eylem.
     * Hızlı eylem doğrudan yürütülür; çok adımlı istek kuyruğa girer
     * (`delegate_task` ile aynı yol).
     */
    internal suspend fun handleUtterance(ctx: Context, text: String) {
        val table = LiveCommandParser.load(ctx)
        val intent = LiveCommandParser.parse(text, table)
        when (intent.kind) {
            LiveCommandParser.Kind.DELEGATE -> {
                pendingGoals.addLast(intent.goal.take(500))
                announce(ctx, "tamam, üzerindeyim")
            }
            LiveCommandParser.Kind.STOP -> stop()
            LiveCommandParser.Kind.PAUSE -> pauseByUser()
            LiveCommandParser.Kind.RESUME -> resumeByUser(ctx)
            LiveCommandParser.Kind.HOME -> runGuarded(ctx, "home", emptyMap())
            LiveCommandParser.Kind.BACK -> runGuarded(ctx, "key", mapOf("key" to "back"))
            LiveCommandParser.Kind.RECENTS -> runGuarded(ctx, "key", mapOf("key" to "recents"))
            LiveCommandParser.Kind.SWIPE -> {
                // Yön → ekran boyutuyla oransal koordinat (yoksa model koordinatı kullanır)
                runGuarded(ctx, "swipe", LiveActionExecutor.swipeArgsFor(ctx, intent.arg))
            }
            LiveCommandParser.Kind.LAUNCH -> if (intent.arg.isNotBlank()) runGuarded(ctx, "launch", mapOf("package" to intent.arg)) else say(text)
            LiveCommandParser.Kind.TEXT -> if (intent.arg.isNotBlank()) runGuarded(ctx, "text", mapOf("text" to intent.arg)) else say(text)
            else -> say(text)
        }
    }

    private suspend fun runGuarded(ctx: Context, tool: String, args: Map<String, Any?>) {
        // Sesle verilen komut kullanıcının kendi isteği → userConfirmed=true.
        val ledger = actionLedger ?: LiveActionGuard.Ledger().also { actionLedger = it }
        val d = LiveActionGuard.decide(
            ledger, tool, SystemClock.elapsedRealtime(),
            paused = _status.value.phase == LivePhase.PAUSED_BY_USER,
            userConfirmed = true,
        )
        if (!d.allowed) { announce(ctx, d.reason ?: "yapamıyorum"); return }
        val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LiveActionExecutor.execute(ctx, tool, args) }
        if (!res.ok) announce(ctx, res.error ?: "olmadı")
    }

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
        goalJob?.cancel()
        goalJob = null
        LiveTaskLedger.cancelRunning(System.currentTimeMillis())
        LiveTaskRunner.reset()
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
        Sen Minis X Ultra'nın canlı ekran asistanısın. Kullanıcının Android ekranını canlı görüyor,
        sesini duyuyor ve onunla konuşuyorsun. Kullanıcı doğal dille konuşur: "YouTube'a gir bu müziği
        aç", "ana ekrana dön", "WhatsApp'a gir şunu ara", "şu uygulamayı aç, şu işlemi yap".
        Kısa, net, doğrudan konuş; gereksiz açıklama yapma.

        Yapabileceklerin:
        - Ekranı oku: screen_read (erişilebilirlik ağacı — etiket, düğme, koordinat).
        - Eylem: tap, swipe, text, key, home, launch, apps, notifications.
        - Çok adımlı görev: delegate_task {goal} — tam ajana devreder (tüm araçlar, beceriler, kod).
        - Konuş: kısa cümlelerle ne yaptığını söyle ("YouTube'u açıyorum", "arama kutusuna yazdım").

        Kural: tek adımı kendin yap (hızlı yol). Birden çok adım gerektiren isteği delegate_task'a ver.
        Ekranda bir sorun/fırsat görürsen tek cümleyle söyle. Kullanıcı durdurmak isterse stop_live çağır.
    """.trimIndent()

    internal fun liveTools(): List<JSONObject> = listOf(
        JSONObject().put("functionDeclarations", JSONArray()
            .put(decl("screen_read", "Ekranın erişilebilirlik ağacını metin döker (etiket, düğme, koordinat)."))
            .put(decl("tap", "Ekranın (x,y) noktasına dokunur.",
                "x" to "number", "y" to "number"))
            .put(decl("swipe", "İki nokta arasında kaydırır (yukarı/aşağı/sağa/sola).",
                "x1" to "number", "y1" to "number", "x2" to "number", "y2" to "number", "duration_ms" to "number"))
            .put(decl("text", "Odaktaki metin alanına yazar (parola alanına yazamaz).",
                "text" to "string"))
            .put(decl("key", "Sistem tuşu: back | home | recents | notifications.",
                "key" to "string"))
            .put(decl("home", "Ana ekrana döner."))
            .put(decl("launch", "Uygulamayı başlatır (paket ya da ad, ör. whatsapp).",
                "package" to "string"))
            .put(decl("apps", "Kurulu uygulamaları ad + paket olarak listeler."))
            .put(decl("notifications", "Son bildirimleri listeler."))
            .put(decl("hand_to_user", "Yalnız kullanıcının yapabileceği adımı ona devreder.",
                "reason" to "string"))
            .put(decl("delegate_task", "Çok adımlı görevi tam ajana devreder (tüm araçlar, beceriler, kod).",
                "goal" to "string"))
            .put(decl("stop_live", "Canlı ekran oturumunu kapatır."))
        ),
    )

    private fun decl(name: String, description: String, vararg params: Pair<String, String>): JSONObject {
        val props = JSONObject()
        params.forEach { (k, type) -> props.put(k, JSONObject().put("type", type.uppercase())) }
        return JSONObject()
            .put("name", name)
            .put("description", description)
            .put("parameters", JSONObject().put("type", "OBJECT").put("properties", props))
    }
}
