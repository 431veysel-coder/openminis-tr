package com.openminis.app.ui.settings

import com.openminis.app.data.db.UsageRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-usage-cost] Kayıtlardan tahmini USD maliyet: fiyatsız model ayrı sayılır. */
class UsageCostSectionTest {

    private fun rec(model: String, input: Long, output: Long) = UsageRecord(
        modelId = model,
        modelDisplayName = model,
        providerType = "anthropic",
        providerInstanceId = "i1",
        hasSnapshot = true,
        tokenUsage = """{"inputTokens":$input,"outputTokens":$output}""",
        createdAt = 1_700_000_000_000,
        sessionId = "s1",
    )

    @Test
    fun priced_model_uses_catalog_price() {
        val t = estimateUsageCost(listOf(rec("claude-sonnet-4-5", 1_000_000, 0)))
        assertEquals(3.0, t.usd, 1e-6)
        assertEquals(1, t.pricedModels)
        assertEquals(0, t.unpricedModels)
    }

    @Test
    fun unpriced_model_is_counted_separately_and_adds_zero() {
        val t = estimateUsageCost(listOf(rec("bilinmeyen-model-x", 500_000, 500_000)))
        assertEquals(0.0, t.usd, 0.0)
        assertEquals(1, t.unpricedModels)
        assertEquals(0, t.pricedModels)
    }

    @Test
    fun broken_token_json_is_skipped_not_crashing() {
        val bad = rec("claude-sonnet-4-5", 0, 0).copy(tokenUsage = "{bozuk")
        val t = estimateUsageCost(listOf(bad, rec("gpt-4o", 1_000_000, 0)))
        assertTrue(t.usd > 0.0)
        assertEquals(1, t.pricedModels)
    }
}
