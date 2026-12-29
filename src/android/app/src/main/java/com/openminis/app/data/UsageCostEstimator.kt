package com.openminis.app.data

import com.openminis.app.data.db.UsageRecord
import org.json.JSONObject

/**
 * [T-usage-cost] Kayıtlardan **tahmini** USD maliyet hesabı.
 *
 * UI Room varlığına doğrudan dokunamaz (mimari kural) — bu yüzden hesap data
 * katmanında durur, ekran yalnız sonucu gösterir.
 */
data class UsageCostTotal(val usd: Double, val unpricedModels: Int, val pricedModels: Int)

fun estimateUsageCost(
    records: List<UsageRecord>,
    overrides: Map<String, ModelPrice> = emptyMap(),
): UsageCostTotal {
    var usd = 0.0
    val unpriced = HashSet<String>()
    val priced = HashSet<String>()
    for (r in records) {
        val u = try { JSONObject(r.tokenUsage) } catch (_: Exception) { continue }
        val mid = r.modelId.orEmpty()
        val price = UsagePricingCatalog.resolve(mid, overrides)
        if (price == null) {
            unpriced += mid
            continue
        }
        priced += mid
        usd += UsageCost.compute(
            inputTokens = u.optLong("inputTokens", 0),
            outputTokens = u.optLong("outputTokens", 0),
            cacheReadTokens = u.optLong("cacheReadTokens", 0),
            cacheWriteTokens = u.optLong("cacheCreationTokens", 0),
            price = price,
        ).totalUsd
    }
    return UsageCostTotal(usd, unpriced.size, priced.size)
}
