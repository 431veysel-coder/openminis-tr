package com.openminis.app.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import com.openminis.app.data.UsageCost
import com.openminis.app.data.UsagePricingCatalog
import com.openminis.app.data.db.UsageRecord
import org.json.JSONObject

/**
 * [T-usage-cost] Kayıtlardan **tahmini** USD maliyet: model başına fiyat
 * katalogdan çözülür (`UsagePricingCatalog.resolve`), tanımsızlar ayrı sayılır.
 * Pure hesap — UI yalnız gösterir.
 */
internal data class UsageCostTotal(val usd: Double, val unpricedModels: Int, val pricedModels: Int)

internal fun estimateUsageCost(
    records: List<UsageRecord>,
    overrides: Map<String, com.openminis.app.data.ModelPrice> = emptyMap(),
): UsageCostTotal {
    var usd = 0.0
    val unpriced = HashSet<String>()
    val priced = HashSet<String>()
    for (r in records) {
        val u = try { JSONObject(r.tokenUsage) } catch (_: Exception) { continue }
        val price = UsagePricingCatalog.resolve(r.modelId, overrides)
        if (price == null) {
            unpriced += r.modelId
            continue
        }
        priced += r.modelId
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

/** [T-usage-cost] Kart üstünde tek satır: "tahmini maliyet ≈ $X · N fiyatsız model". */
@Composable
internal fun UsageCostLine(records: List<UsageRecord>, modifier: Modifier = Modifier) {
    val total = androidx.compose.runtime.remember(records) { estimateUsageCost(records) }
    if (records.isEmpty()) return
    Text(
        text = "Tahmini maliyet ≈ " + UsageCost.formatUsd(total.usd) +
            (if (total.unpricedModels > 0) " · ${total.unpricedModels} fiyatsız model" else ""),
        style = MaterialTheme.typography.bodySmall,
        fontSize = 12.sp,
        modifier = modifier,
    )
}
