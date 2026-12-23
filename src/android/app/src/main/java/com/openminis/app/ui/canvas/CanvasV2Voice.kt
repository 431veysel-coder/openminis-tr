package com.openminis.app.ui.canvas

/**
 * [T-live-canvas-v2] Eller serbest döngü: kullanıcı mikrofonla bir istek
 * gönderdikten sonra ajan turu bittiğinde dinleme kendiliğinden yeniden
 * başlar (en fazla [maxRestarts] tur — sonsuz döngüye girmemek için).
 * Saf durum makinesi, JVM'de test edilir.
 */
class CanvasHandsFreeCycle(private val maxRestarts: Int = 20) {
    var restarts: Int = 0
        private set
    var awaitingReply: Boolean = false
        private set
    var active: Boolean = false
        private set

    fun toggle(): Boolean {
        active = !active
        if (!active) awaitingReply = false
        return active
    }

    /** Komut gönderildi → ajan turu bitince yeniden dinle. */
    fun onSent() {
        if (active && restarts < maxRestarts) awaitingReply = true
    }

    /** Ajan turu bitti; true dönerse mikrofon yeniden açılmalı. */
    fun onBusyChanged(busy: Boolean): Boolean {
        if (!busy && awaitingReply) {
            awaitingReply = false
            restarts++
            return restarts <= maxRestarts
        }
        return false
    }

    fun reset() {
        restarts = 0
        awaitingReply = false
    }
}

/** [T-live-canvas-v2] TTS: ajan turu bitince okunacak kısa metni seçer. */
object CanvasSpeech {
    fun pickReadable(messages: List<Pair<String, String>>, maxChars: Int = 220): String? {
        val last = messages.lastOrNull { it.first == "assistant" && it.second.isNotBlank() }?.second ?: return null
        val clean = last
            .replace(Regex("```[\\s\\S]*?```"), " ")           // code blocks
            .replace(Regex("`[^`\n]+`"), " ")                  // inline code `...`
            .replace(Regex("[#*_>]"), " ")                     // markdown chars
            .replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return null
        return if (clean.length <= maxChars) clean else clean.take(maxChars).trimEnd() + "…"
    }
}
