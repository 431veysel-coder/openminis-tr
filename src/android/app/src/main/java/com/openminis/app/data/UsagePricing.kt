package com.openminis.app.data

import org.json.JSONObject

/**
 * [T-usage-pricing] Token kullanımı için yaklaşık USD fiyatları.
 *
 * Katalog **statik ve yaklaşıktır** (yayınlanmış liste fiyatlarından yuvarlanmış
 * değerler, 1M token başına USD); UI her yerde "tahmini" der. Kullanıcı
 * `usage_pricing` prefs JSON'u ile model başına kendi fiyatını yazar ve katalog
 * ezilir (`modelId → {inputPerM, outputPerM, cacheReadPerM, cacheWritePerM}`).
 */
data class ModelPrice(
    val inputPerM: Double,
    val outputPerM: Double,
    val cacheReadPerM: Double = inputPerM * 0.1,
    val cacheWritePerM: Double = inputPerM * 1.25,
) {
    fun isValid(): Boolean = inputPerM >= 0 && outputPerM >= 0 && cacheReadPerM >= 0 && cacheWritePerM >= 0

    fun toJson(): JSONObject = JSONObject()
        .put("inputPerM", inputPerM)
        .put("outputPerM", outputPerM)
        .put("cacheReadPerM", cacheReadPerM)
        .put("cacheWritePerM", cacheWritePerM)

    companion object {
        fun parse(o: JSONObject?): ModelPrice? {
            if (o == null) return null
            val input = o.optDouble("inputPerM", -1.0)
            val output = o.optDouble("outputPerM", -1.0)
            if (input.isNaN() || output.isNaN() || input < 0 || output < 0) return null
            val p = ModelPrice(
                inputPerM = input,
                outputPerM = output,
                cacheReadPerM = o.optDouble("cacheReadPerM", input * 0.1),
                cacheWritePerM = o.optDouble("cacheWritePerM", input * 1.25),
            )
            return p.takeIf { it.isValid() }
        }
    }
}

/** Bir kullanım satırının maliyet dökümü (USD). */
data class CostBreakdown(
    val inputUsd: Double = 0.0,
    val outputUsd: Double = 0.0,
    val cacheReadUsd: Double = 0.0,
    val cacheWriteUsd: Double = 0.0,
    val totalUsd: Double = 0.0,
    /** Fiyatı tanımsız modeller — hesaba katılmaz, ayrıca raporlanır. */
    val unpriced: Int = 0,
)

/** Saf maliyet hesabı: bayt yerine token, fiyat 1M başına. */
object UsageCost {

    /**
     * Token sayıları 1M başına fiyatla çarpılır. [price] null ise (fiyat
     * tanımsız) toplam 0 döner ve `unpriced=1` işaretlenir — sessizce 0'a
     * sayılmaz, UI rozetle ayırır.
     */
    fun compute(
        inputTokens: Long,
        outputTokens: Long,
        cacheReadTokens: Long = 0,
        cacheWriteTokens: Long = 0,
        price: ModelPrice?,
    ): CostBreakdown {
        if (price == null) return CostBreakdown(unpriced = 1)
        val inUsd = inputTokens / 1_000_000.0 * price.inputPerM
        val outUsd = outputTokens / 1_000_000.0 * price.outputPerM
        val crUsd = cacheReadTokens / 1_000_000.0 * price.cacheReadPerM
        val cwUsd = cacheWriteTokens / 1_000_000.0 * price.cacheWritePerM
        return CostBreakdown(inUsd, outUsd, crUsd, cwUsd, inUsd + outUsd + crUsd + cwUsd)
    }

    /** İki dönem toplamı arasındaki yüzde fark; önceki 0 ise null (sonsuz). */
    fun percentChange(current: Double, previous: Double): Double? {
        if (previous <= 0.0) return null
        return (current - previous) / previous * 100.0
    }

    /** "12,3%" gibi kısa gösterim; nokta yerine virgül (tr) ve işaret. */
    fun formatPercent(value: Double?): String {
        if (value == null) return "—"
        val sign = if (value > 0.05) "+" else ""
        return sign + String.format(java.util.Locale.US, "%.1f%%", value).replace('.', ',')
    }

    fun formatUsd(value: Double): String {
        val v = if (value < 0.01 && value > 0) "<0,01" else String.format(java.util.Locale.US, "%.2f", value).replace('.', ',')
        return "$$v"
    }
}

/** Statik katalog + kullanıcı geçersiz kılmaları. */
object UsagePricingCatalog {

    /** Yayınlanmış liste fiyatlarından yuvarlanmış, 1M token başına USD. */
    private val BUILTIN: Map<String, ModelPrice> = mapOf(
        // Anthropic
        "claude-opus-4-8" to ModelPrice(15.0, 75.0),
        "claude-opus-4-6" to ModelPrice(15.0, 75.0),
        "claude-sonnet-5" to ModelPrice(3.0, 15.0),
        "claude-sonnet-4-6" to ModelPrice(3.0, 15.0),
        "claude-sonnet-4-5" to ModelPrice(3.0, 15.0),
        "claude-haiku-4-5" to ModelPrice(1.0, 5.0),
        // OpenAI
        "gpt-5.5" to ModelPrice(1.25, 10.0),
        "gpt-5.2" to ModelPrice(1.25, 10.0),
        "gpt-5.3-codex" to ModelPrice(1.25, 10.0),
        "gpt-4o" to ModelPrice(2.5, 10.0),
        "gpt-4o-mini" to ModelPrice(0.15, 0.6),
        "o3" to ModelPrice(2.0, 8.0),
        "o4-mini" to ModelPrice(1.1, 4.4),
        // Google
        "gemini-3-pro-preview" to ModelPrice(1.25, 10.0),
        "gemini-3-flash-preview" to ModelPrice(0.15, 0.6),
        "gemini-2.5-pro" to ModelPrice(1.25, 10.0),
        "gemini-2.5-flash" to ModelPrice(0.30, 2.5),
        "gemini-2.5-flash-lite" to ModelPrice(0.10, 0.40),
        // OpenRouter/relay örnekleri
        "anthropic/claude-sonnet-4" to ModelPrice(3.0, 15.0),
    )

    /** Kullanıcı özel fiyatları katalogu ezer (modelId → fiyat). */
    fun resolve(modelId: String, overrides: Map<String, ModelPrice> = emptyMap()): ModelPrice? {
        overrides[modelId]?.let { return it }
        // Sağlayıcı öneki ("openai/gpt-4o") varsa çıplak id ile de dene.
        val bare = modelId.substringAfterLast('/')
        overrides[bare]?.let { return it }
        return BUILTIN[modelId] ?: BUILTIN[bare]
    }

    /** Prefs JSON'undan geçersiz kılmaları okur; bozuk kayıtlar atlanır. */
    fun parseOverrides(raw: String?): Map<String, ModelPrice> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, ModelPrice>()
        runCatching {
            val o = JSONObject(raw)
            o.keys().forEach { k ->
                ModelPrice.parse(o.optJSONObject(k))?.let { out[k] = it }
            }
        }
        return out
    }

    /** Kullanıcı geçersiz kılması olup olmadığını denetler. */
    fun isBuiltin(modelId: String): Boolean =
        BUILTIN.containsKey(modelId) || BUILTIN.containsKey(modelId.substringAfterLast('/'))
}
