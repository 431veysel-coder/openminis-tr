package com.openminis.app.screenuse.live

/**
 * [T-live-intervention-v2] Canlı Müdahale v2 çekirdek tipleri.
 *
 * Modelden bağımsız ortak temsil: hangi model seçili olursa olsun ekrandan
 * çıkan şey [ScreenSnapshot]'tır. Taşıma katmanı bu temsili kendi biçimine
 * çevirir (native realtime → JPEG kare, pipeline → görsel ya da ağaç metni).
 */
enum class LiveLane {
    /** Sağlayıcının kendi gerçek zamanlı oturumu (Gemini Live, OpenAI Realtime). */
    NATIVE_REALTIME,

    /** VAD + ASR + görgülü LLM + TTS hattı — realtime olmayan modeller için. */
    PIPELINE,

    /** Mevcut `live_screen` sıralı ajan döngüsü (metin ağırlıklı modeller). */
    TURN_BASED,
}

enum class LivePhase {
    IDLE,
    STARTING,
    WATCHING,
    LISTENING,
    SPEAKING,
    INTERVENING,
    PAUSED_BY_USER,
    RECONNECTING,
    DEGRADED,
    STOPPED,
}

/**
 * Ekrandan alınan tek bir anlık görüntü.
 *
 * [jpeg] görsel yeteneği olan modellere, [treeText] ise görsel girdisi olmayan
 * modellere gider. [changedRatio] 0..1 arası değişim oranıdır (8x8 ızgara).
 */
class ScreenSnapshot(
    val takenAtMs: Long,
    val displayId: Int,
    val width: Int,
    val height: Int,
    val jpeg: ByteArray? = null,
    val treeText: String? = null,
    val changedRatio: Float = 0f,
    val secure: Boolean = false,
    /** 8x8 gri ızgara imzası — [ScreenChangeGate] değişim kararı için. */
    val signature: IntArray? = null,
)

/** Taşıma katmanına verilen girişler. */
sealed class LiveInput {
    class Frame(val snapshot: ScreenSnapshot) : LiveInput()
    class Audio(val pcm16: ByteArray, val sampleRate: Int = 16_000) : LiveInput()
    class Text(val text: String, val turnComplete: Boolean = false) : LiveInput()
    class ToolResult(val id: String, val name: String, val json: String) : LiveInput()
}
