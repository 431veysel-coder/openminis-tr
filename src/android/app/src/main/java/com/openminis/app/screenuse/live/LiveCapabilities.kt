package com.openminis.app.screenuse.live

/**
 * [T-live-intervention-v2] Model yetenek kaydı ve canlı hat seçimi.
 *
 * Her modelin okuma biçimi farklı: kimi görüntü alır, kimi yalnız metin okur,
 * kimisi kendi gerçek zamanlı oturumuna sahiptir. Bu dosya yalnız *karar*
 * verir (saf mantık, Android bağımlılığı yok — JVM testinde doğrulanır).
 */
data class LiveModelProfile(
    val modelId: String,
    val hasImageInput: Boolean,
    val hasAudioInput: Boolean,
    val hasAudioOutput: Boolean,
    val providerType: String,
)

data class LiveLaneDecision(
    val lane: LiveLane,
    val reason: String,
    /** Bu modelle sesli (mikrofon) giriş mümkün mü. */
    val canHear: Boolean,
    /** Bu modelin sesi kendisi mi üretiyor (native) yoksa ayrı TTS mi gerekir. */
    val modelSpeaks: Boolean,
    /** Ekranı görüntüyle mi (true) ağaç metniyle mi (false) okuyacağız. */
    val readsPixels: Boolean,
) {
    fun label(): String = when (lane) {
        LiveLane.NATIVE_REALTIME -> "Gerçek zamanlı oturum"
        LiveLane.PIPELINE -> "Sesli+ekran hattı"
        LiveLane.TURN_BASED -> "Sıralı ekran döngüsü"
    }
}

object LiveCapabilityPolicy {

    private val LIVE_MODEL_HINTS = listOf("native-audio", "-live", "live-", "realtime")

    fun looksLikeLiveModel(modelId: String): Boolean {
        val id = modelId.lowercase()
        return LIVE_MODEL_HINTS.any { id.contains(it) }
    }

    /**
     * [T-canli-ekran-03-model] Gerçek zamanlı taşıma **sağlayıcıya gömülü değil**:
     * `provider_live.json` o sağlayıcı için `native` satırı tanımlamışsa true.
     * Yeni sağlayıcı eklemek = JSON'a `native` satırı (kod değişikliği yok).
     */
    fun isNativeRealtimeProvider(providerType: String): Boolean =
        ProviderLivePolicy.hasNative(providerType)

    fun decide(p: LiveModelProfile): LiveLaneDecision {
        val native = isNativeRealtimeProvider(p.providerType) && looksLikeLiveModel(p.modelId)
        return when {
            native -> LiveLaneDecision(
                lane = LiveLane.NATIVE_REALTIME,
                reason = "model canlı oturum destekliyor (${p.providerType})",
                canHear = true,
                modelSpeaks = true,
                readsPixels = true,
            )
            p.hasImageInput -> LiveLaneDecision(
                lane = LiveLane.PIPELINE,
                reason = "görsel girdi var; ses hattı VAD+ASR+TTS ile kurulur",
                canHear = true,
                modelSpeaks = p.hasAudioOutput,
                readsPixels = true,
            )
            p.hasAudioInput || p.hasAudioOutput -> LiveLaneDecision(
                lane = LiveLane.PIPELINE,
                reason = "ses var ama görüntü yok; ekran ağaç metniyle okunur",
                canHear = p.hasAudioInput,
                modelSpeaks = p.hasAudioOutput,
                readsPixels = false,
            )
            else -> LiveLaneDecision(
                lane = LiveLane.TURN_BASED,
                reason = "model yalnız metin; ekran ağaç metni + sıralı ajan döngüsü kullanılır",
                canHear = false,
                modelSpeaks = false,
                readsPixels = false,
            )
        }
    }

    /** Seçili modelin bu kanalı gerçekten kullanıp kullanamayacağını tek cümlede söyler. */
    fun describe(decision: LiveLaneDecision, p: LiveModelProfile): String {
        val readMode = if (decision.readsPixels) "ekranı görüntüyle görür" else "ekranı ağaç metniyle okur"
        val voice = if (decision.canHear) "sesli giriş" else "sesli giriş yok"
        return "${p.modelId}: ${decision.label()} — $readMode, $voice (${decision.reason})"
    }
}
