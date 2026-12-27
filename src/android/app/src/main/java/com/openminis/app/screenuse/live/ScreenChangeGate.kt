package com.openminis.app.screenuse.live

import kotlin.math.abs

/**
 * [T-live-intervention-v2] Değişim tabanlı kare zamanlayıcı.
 *
 * Sürekli sabit fps pahalı ve gereksiz: ekran değişmediyse aynı kareyi
 * göndermemek gerekir. Bu kapı 8x8 gri ızgara imzasını karşılaştırır,
 * kullanıcı etkileşiminden sonra kısa bir "sıcak pencere" açar ve iki
 * gönderim arasında en az [minGapMs] bırakır.
 */
class ScreenChangeGate(
    private val activeGapMs: Long = 800,
    private val quietGapMs: Long = 4_000,
    private val hotWindowMs: Long = 1_500,
    private val changeThreshold: Float = 0.04f,
    private val gridSize: Int = 8,
) {
    private var lastSignature: IntArray? = null
    private var lastEmitMs: Long = 0
    // 0 = "henüz etkileşim yok". Long.MIN_VALUE kullanmak `now - MIN_VALUE`
    // taşmasına yol açıyor ve sıcak pencereyi kalıcı olarak açık bırakıyordu.
    private var userInteractionAtMs: Long = 0

    fun markUserInteraction(nowMs: Long) {
        userInteractionAtMs = nowMs
    }

    /** 8x8 gri ızgara imzası: ARGB piksellerinden hücre ortalaması. */
    fun signatureOf(pixels: IntArray, width: Int, height: Int): IntArray {
        val cells = IntArray(gridSize * gridSize)
        if (width <= 0 || height <= 0 || pixels.isEmpty()) return cells
        val counts = IntArray(gridSize * gridSize)
        for (y in 0 until height) {
            val gy = (y * gridSize / height).coerceIn(0, gridSize - 1)
            val row = y * width
            for (x in 0 until width) {
                val gx = (x * gridSize / width).coerceIn(0, gridSize - 1)
                val p = pixels[row + x]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val luma = (r * 299 + g * 587 + b * 114) / 1000
                val idx = gy * gridSize + gx
                cells[idx] += luma
                counts[idx]++
            }
        }
        for (i in cells.indices) if (counts[i] > 0) cells[i] /= counts[i]
        return cells
    }

    /** İki imza arasındaki 0..1 değişim oranı. */
    fun diffRatio(a: IntArray, b: IntArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 1f
        var changed = 0
        for (i in a.indices) if (abs(a[i] - b[i]) > 12) changed++
        return changed.toFloat() / a.size
    }

    /**
     * Şimdi kare gönderilmeli mi?
     * @return gönderim kararı + neden (audit/telemetri için)
     */
    fun decide(nowMs: Long, signature: IntArray): Decision {
        val prev = lastSignature
        val diff = if (prev == null) 1f else diffRatio(prev, signature)
        val hot = userInteractionAtMs > 0 && nowMs >= userInteractionAtMs &&
            nowMs - userInteractionAtMs <= hotWindowMs
        val gap = if (hot) activeGapMs else quietGapMs
        val since = nowMs - lastEmitMs
        return when {
            prev == null -> emit(nowMs, signature, diff, "ilk kare")
            diff >= changeThreshold && since >= gap -> emit(nowMs, signature, diff, "değişim %.2f".format(diff))
            hot && since >= activeGapMs && diff >= changeThreshold / 2 -> emit(nowMs, signature, diff, "etkileşim sonrası")
            else -> Decision(false, diff, "değişim yok (%.2f) · bekleme %d ms".format(diff, (gap - since).coerceAtLeast(0)))
        }
    }

    private fun emit(nowMs: Long, signature: IntArray, diff: Float, reason: String): Decision {
        lastSignature = signature
        lastEmitMs = nowMs
        return Decision(true, diff, reason)
    }

    fun reset() {
        lastSignature = null
        lastEmitMs = 0
        userInteractionAtMs = 0
    }

    data class Decision(val emit: Boolean, val changedRatio: Float, val reason: String)
}
