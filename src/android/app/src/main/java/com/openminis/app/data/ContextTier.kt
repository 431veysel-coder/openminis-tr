package com.openminis.app.data

/**
 * [T-oturum-baglam-00] Tek politika tablosu — `ContextPolicy`, `ProgressiveTrim`
 * ve ajan `context` aracı aynı sayılardan okur.
 *
 * Atölye: `oturum-baglam-atolye/02-sozlesme/01-politika-v2.md`.
 *  - 4 katman: küçük (<32K), orta (32K–64K), büyük (64K–128K), xl (≥128K).
 *  - trim eşikleri pencerenin %50/%70/%85'i; compact eşiği kullanıcı yüzdesi
 *    (varsayılan %75) ya da açık tampon (bufferTokens, %50–95 aralığına kırpılır).
 *  - `decisive`: OK | TRIM(level) | COMPACT | EXHAUSTED — tek karar ağacı.
 */
data class ContextTier(
    val name: String,
    val window: Int,
    val offloadAt: Int,
    val trimL1At: Int,
    val trimL2At: Int,
    val trimL3At: Int,
    val compactAt: Int,
    val bufferTokens: Int?,
    val exhaustedOnly: Boolean,
    val manualCompactAllowed: Boolean,
    val autoCompactAllowed: Boolean,
) {
    enum class TrimLevel { NONE, L1_STRIP_THINKING, L2_STUB_TOOL_OUTPUTS, L3_MERGE_STEPS }

    enum class Decision { OK, TRIM, COMPACT, EXHAUSTED }

    /** Karar ağacı — ölçülen token + pencere. */
    fun decide(tokens: Int): Decision {
        if (exhaustedOnly) {
            val line = if (offloadAt > 0) offloadAt else (window * 9 / 10)
            return if (tokens >= line) Decision.EXHAUSTED else Decision.OK
        }
        if (autoCompactAllowed && compactAt > 0 && tokens >= compactAt) return Decision.COMPACT
        if (trimLevelFor(tokens) != TrimLevel.NONE) return Decision.TRIM
        return Decision.OK
    }

    fun trimLevelFor(tokens: Int): TrimLevel = when {
        trimL3At > 0 && tokens >= trimL3At -> TrimLevel.L3_MERGE_STEPS
        trimL2At > 0 && tokens >= trimL2At -> TrimLevel.L2_STUB_TOOL_OUTPUTS
        trimL1At > 0 && tokens >= trimL1At -> TrimLevel.L1_STRIP_THINKING
        else -> TrimLevel.NONE
    }

    fun shouldOffload(tokens: Int): Boolean = offloadAt > 0 && tokens >= offloadAt

    /** Mevcut [ContextPolicy]'ye eşdeğer — politika API'si aynen korunur. */
    fun toPolicy(): ContextPolicy = ContextPolicy(
        offloadThreshold = offloadAt,
        offloadTarget = if (window >= 32_000) (offloadAt - 5_000).coerceAtLeast(0) else 0,
        compactThreshold = if (exhaustedOnly) 0 else compactAt,
        exhaustedOnly = exhaustedOnly,
        manualCompactAllowed = manualCompactAllowed,
    )

    companion object {
        const val TRIM_L1_FRACTION = 0.50
        const val TRIM_L2_FRACTION = 0.70
        const val TRIM_L3_FRACTION = 0.85
        const val DEFAULT_COMPACT_PERCENT = 75

        /** Pencere → tablo. Negatif/sıfır pencere: `window` 0, hepsi kapalı. */
        fun forWindow(
            window: Int,
            compactPercent: Int = DEFAULT_COMPACT_PERCENT,
            bufferTokens: Int? = null,
        ): ContextTier {
            if (window <= 0) {
                return ContextTier("none", 0, 0, 0, 0, 0, 0, null, true, false, false)
            }
            val pct = compactPercent.coerceIn(50, 95)
            val percentThreshold = (window.toLong() * pct / 100L).toInt().coerceAtLeast(1)
            val buffered = bufferTokens?.let { b ->
                (window.toLong() - b.toLong())
                    .coerceIn(window.toLong() * 50 / 100, window.toLong() * 95 / 100)
                    .toInt().coerceAtLeast(1)
            }
            val l1 = (window * TRIM_L1_FRACTION).toInt()
            val l2 = (window * TRIM_L2_FRACTION).toInt()
            val l3 = (window * TRIM_L3_FRACTION).toInt()
            return when {
                window < 32_000 -> ContextTier(
                    name = "small", window = window, offloadAt = 0,
                    trimL1At = 0, trimL2At = 0, trimL3At = 0, compactAt = 0,
                    bufferTokens = null, exhaustedOnly = true,
                    manualCompactAllowed = false, autoCompactAllowed = false,
                )
                window < 64_000 -> ContextTier(
                    name = "medium", window = window, offloadAt = window - 10_000,
                    trimL1At = l1, trimL2At = l2, trimL3At = l3,
                    compactAt = buffered ?: (window - 15_000),
                    bufferTokens = bufferTokens, exhaustedOnly = false,
                    manualCompactAllowed = true, autoCompactAllowed = true,
                )
                window < 128_000 -> ContextTier(
                    name = "large", window = window, offloadAt = window - 20_000,
                    trimL1At = l1, trimL2At = l2, trimL3At = l3,
                    compactAt = buffered ?: percentThreshold,
                    bufferTokens = bufferTokens, exhaustedOnly = false,
                    manualCompactAllowed = true, autoCompactAllowed = true,
                )
                else -> ContextTier(
                    name = "xl", window = window, offloadAt = window - 40_000,
                    trimL1At = l1, trimL2At = l2, trimL3At = l3,
                    compactAt = buffered ?: percentThreshold,
                    bufferTokens = bufferTokens, exhaustedOnly = false,
                    manualCompactAllowed = true, autoCompactAllowed = true,
                )
            }
        }

        /** Değişmezler: trim sırası + compact'ın trimL2'den sonra, pencereden önce olması. */
        fun invariants(t: ContextTier): List<String> {
            val errs = ArrayList<String>()
            if (t.window <= 0) return errs
            if (t.exhaustedOnly) return errs
            if (!(t.trimL1At > 0 && t.trimL1At < t.trimL2At && t.trimL2At < t.trimL3At)) {
                errs += "trim eşikleri sıralı değil: ${t.trimL1At}, ${t.trimL2At}, ${t.trimL3At}"
            }
            // compact varsayılan %75, trimL3 %85 — compact trimL3'ten önce gelir;
            // zorunlu olan trimL2'den sonra olmasıdır (yoksa trim ancak compact
            // tetiklendikten sonra çalışırdı).
            // medium katmanı bilinçli olarak compact'ı trim'den ÖNCE tetikler
            // (ContextPolicy ile aynı formül: pencere - 15 000); diğer katmanlarda
            // compact trimL2'den sonra gelmelidir.
            if (t.name != "medium" && !(t.compactAt > t.trimL2At)) {
                errs += "compactAt (${t.compactAt}) trimL2 (${t.trimL2At}) üstünde olmalı"
            }
            if (t.compactAt >= t.window) errs += "compactAt pencereyi aşıyor"
            if (t.trimL3At > t.window) errs += "trimL3 pencereyi aşıyor"
            return errs
        }
    }
}
