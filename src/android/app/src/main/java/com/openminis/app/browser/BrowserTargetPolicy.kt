package com.openminis.app.browser

import org.json.JSONObject

/**
 * [T-browser-target] Çift yönlü tarayıcının saf politikası: `target` normalizasyonu,
 * bölge kırpma, koordinat ölçekleme, çerez paylaşım bayrağı ve ajan oturum raporu.
 * Android bağımlılığı yok — JVM testinde doğrudan koşar.
 */
object BrowserTargetPolicy {

    const val TARGET_USER = "user"
    const val TARGET_AI = "ai"

    /** Bilinmeyen/boş değer geriye uyumlu olarak `user`'a düşer. */
    fun normalizeTarget(raw: String?): String {
        val v = raw?.trim()?.lowercase().orEmpty()
        return if (v == TARGET_AI) TARGET_AI else TARGET_USER
    }

    /** Bölgeyi görüntü sınırına kırpar; geçersizse null (= tam görüntü). */
    fun clampRegion(region: List<Int>?, width: Int, height: Int): IntArray? {
        if (region == null || region.size != 4 || width <= 0 || height <= 0) return null
        val x = region[0].coerceIn(0, width - 1)
        val y = region[1].coerceIn(0, height - 1)
        val w = region[2].coerceIn(1, width - x)
        val h = region[3].coerceIn(1, height - y)
        return intArrayOf(x, y, w, h)
    }

    /** `ai` modunda ekran koordinatı → görüntü koordinatı (scale + crop). */
    fun toImagePoint(screenX: Int, screenY: Int, scale: Float, crop: IntArray?, cropWidth: Int = 0): IntArray {
        val s = if (scale <= 0f) 1f else scale
        val ix = (screenX / s).toInt()
        val iy = (screenY / s).toInt()
        if (crop == null) return intArrayOf(ix, iy)
        val w = if (cropWidth > 0) cropWidth else crop[2]
        val cx = (ix - crop[0]).coerceIn(0, crop[2] - 1)
        val cy = (iy - crop[1]).coerceIn(0, crop[3] - 1)
        return intArrayOf(cx, cy)
    }

    /** Çerez paylaşımı varsayılan CAPALI; ayar açıkça true ise paylaşılır. */
    fun shareSessionEnabled(raw: String?): Boolean = raw?.trim()?.lowercase() == "true"

    /** Hassas form alanı seçicisi (password, kart numarası, CVV, OTP). */
    fun isSensitiveField(fieldRole: String, inputType: String, autocomplete: String, name: String, id: String): Boolean {
        val a = (fieldRole + " " + inputType + " " + autocomplete + " " + name + " " + id).lowercase()
        return a.contains("password") || a.contains("cc-number") || a.contains("cc-csc") ||
            a.contains("card") || a.contains("cvv") || a.contains("otp") || a.contains("one-time-code")
    }
}

/** [T-browser-ai-session] Ajan tarayıcısı oturum raporu (saf model). */
data class BrowserAiSessionReport(
    val sessionId: String,
    val startedAtMs: Long,
    val endedAtMs: Long = 0L,
    val steps: Int = 0,
    val urls: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val aborted: Boolean = false,
) {
    fun durationMs(): Long = if (endedAtMs > startedAtMs) endedAtMs - startedAtMs else 0L

    fun summary(): String = "adım=$steps · süre=" + (durationMs() / 1000) + " sn · hata=" + errors.size +
        (if (aborted) " · durduruldu" else "")

    fun toJson(): JSONObject = JSONObject()
        .put("sessionId", sessionId).put("startedAtMs", startedAtMs).put("endedAtMs", endedAtMs)
        .put("steps", steps).put("aborted", aborted)
        .put("urls", org.json.JSONArray(urls.take(MAX_URLS)))
        .put("errors", org.json.JSONArray(errors.take(MAX_ERRORS)))

    companion object {
        const val MAX_URLS = 20
        const val MAX_ERRORS = 10

        fun fromJson(o: JSONObject): BrowserAiSessionReport = BrowserAiSessionReport(
            sessionId = o.optString("sessionId"),
            startedAtMs = o.optLong("startedAtMs"),
            endedAtMs = o.optLong("endedAtMs"),
            steps = o.optInt("steps"),
            urls = o.optJSONArray("urls")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
            errors = o.optJSONArray("errors")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
            aborted = o.optBoolean("aborted"),
        )

        /** Adım ekle: url ve hata listeleri sınırları aşınca sondan kırpılır. */
        fun step(r: BrowserAiSessionReport, url: String?, error: String? = null): BrowserAiSessionReport = r.copy(
            steps = r.steps + 1,
            urls = if (url.isNullOrBlank()) r.urls else (r.urls + url).takeLast(MAX_URLS),
            errors = if (error.isNullOrBlank()) r.errors else (r.errors + error).takeLast(MAX_ERRORS),
        )
    }
}
