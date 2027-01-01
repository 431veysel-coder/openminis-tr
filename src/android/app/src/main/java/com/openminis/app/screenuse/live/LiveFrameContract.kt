package com.openminis.app.screenuse.live

/**
 * [T-canli-ekran-01-akis] Kare akışı hız sözleşmesi (atölye 02.1).
 *
 * Tek karar noktası: kare aralığı, ölçek, JPEG kalite, kalp atışı ve tek kare
 * boyut tavanı. `LiveInterventionEngine` döngüsü bu sözleşmeyi kullanır.
 */
data class LiveFrameContract(
    val intervalMs: Long = DEFAULT_INTERVAL_MS,
    val scale: Float = DEFAULT_SCALE,
    val jpegQuality: Int = DEFAULT_JPEG_QUALITY,
    val heartbeatMs: Long = DEFAULT_HEARTBEAT_MS,
    val maxFrameBytes: Int = MAX_FRAME_BYTES,
) {
    /** Kalite düşüş basamakları (tavan aşıldıkça). */
    fun qualityFor(attempt: Int): Int =
        (jpegQuality - attempt * 15).coerceAtLeast(MIN_JPEG_QUALITY)

    companion object {
        const val DEFAULT_INTERVAL_MS = 250L
        const val MIN_INTERVAL_MS = 100L
        const val MAX_INTERVAL_MS = 1000L
        const val DEFAULT_SCALE = 0.45f
        const val MIN_SCALE = 0.2f
        const val MAX_SCALE = 1.0f
        const val DEFAULT_JPEG_QUALITY = 70
        const val MIN_JPEG_QUALITY = 40
        const val MAX_JPEG_QUALITY = 90
        const val DEFAULT_HEARTBEAT_MS = 5_000L
        const val MAX_FRAME_BYTES = 160 * 1024

        /** Tercihlerden sözleşme üret; değerler sınırlanır. */
        fun fromPrefs(intervalMs: Long, scale: Float, jpegQuality: Int): LiveFrameContract =
            LiveFrameContract(
                intervalMs = intervalMs.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS),
                scale = scale.coerceIn(MIN_SCALE, MAX_SCALE),
                jpegQuality = jpegQuality.coerceIn(MIN_JPEG_QUALITY, MAX_JPEG_QUALITY),
            )
    }
}
