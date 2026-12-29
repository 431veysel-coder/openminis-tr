package com.openminis.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** [T-usage-cost] Maliyet, bütçe, aralık sınırları ve CSV kaçışı birim testleri. */
class UsageCostBudgetTest {

    @Test
    fun cost_math_and_unpriced_flag() {
        val price = ModelPrice(inputPerM = 3.0, outputPerM = 15.0)
        val c = UsageCost.compute(inputTokens = 1_000_000, outputTokens = 500_000, price = price)
        assertEquals(3.0, c.inputUsd, 1e-9)
        assertEquals(7.5, c.outputUsd, 1e-9)
        assertEquals(10.5, c.totalUsd, 1e-9)
        assertEquals(0, c.unpriced)

        val unknown = UsageCost.compute(1000, 1000, price = null)
        assertEquals(0.0, unknown.totalUsd, 0.0)
        assertEquals(1, unknown.unpriced)
    }

    @Test
    fun catalog_resolves_alias_and_overrides_win() {
        assertNotNull(UsagePricingCatalog.resolve("claude-sonnet-4-5"))
        assertNotNull(UsagePricingCatalog.resolve("openai/gpt-4o"))
        assertEquals(0.15, UsagePricingCatalog.resolve("gpt-4o-mini")!!.inputPerM, 1e-9)
        val custom = mapOf("gpt-4o-mini" to ModelPrice(1.0, 2.0))
        assertEquals(1.0, UsagePricingCatalog.resolve("gpt-4o-mini", custom)!!.inputPerM, 1e-9)
        assertNull(UsagePricingCatalog.resolve("hiç-bilinmeyen-model"))
        assertTrue(UsagePricingCatalog.isBuiltin("gpt-4o"))
        assertFalse(UsagePricingCatalog.isBuiltin("hiç-bilinmeyen-model"))
    }

    @Test
    fun overrides_parse_skips_broken_entries() {
        val raw = """{"gpt-4o":{"inputPerM":1.5,"outputPerM":5.0},"bozuk":{"inputPerM":-1,"outputPerM":2}}"""
        val parsed = UsagePricingCatalog.parseOverrides(raw)
        assertEquals(setOf("gpt-4o"), parsed.keys)
        assertTrue(UsagePricingCatalog.parseOverrides(null).isEmpty())
        assertTrue(UsagePricingCatalog.parseOverrides("not json").isEmpty())
    }

    @Test
    fun percent_change_and_formatters() {
        assertNull(UsageCost.percentChange(10.0, 0.0))
        assertEquals(50.0, UsageCost.percentChange(15.0, 10.0)!!, 1e-9)
        assertEquals("-50,0%", UsageCost.formatPercent(-50.0))
        assertEquals("+25,0%", UsageCost.formatPercent(25.0))
        assertEquals("—", UsageCost.formatPercent(null))
        assertEquals("$1,50", UsageCost.formatUsd(1.5))
        assertTrue(UsageCost.formatUsd(0.004).contains("0,01"))
    }

    @Test
    fun budget_levels() {
        val b = UsageBudget(monthlyUsd = 10.0, warnPercent = 80.0)
        assertEquals(BudgetLevel.OK, budgetLevel(1.0, b))
        assertEquals(BudgetLevel.WARN, budgetLevel(8.0, b))
        assertEquals(BudgetLevel.EXCEEDED, budgetLevel(10.0, b))
        assertEquals(BudgetLevel.UNSET, budgetLevel(50.0, UsageBudget()))
        assertNull(budgetPercent(5.0, UsageBudget()))
        assertEquals(50.0, budgetPercent(5.0, b)!!, 1e-9)
        assertEquals(8.0, UsageBudget(monthlyUsd = 10.0, warnPercent = 0.0).warnAtUsd(), 1e-9)
    }

    @Test
    fun range_bounds_follow_calendar() {
        val tz = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(tz).apply { set(2026, Calendar.MARCH, 15, 12, 0, 0); set(Calendar.MILLISECOND, 0) }
        val now = cal.timeInMillis

        val yesterday = UsageRangeBounds.bounds(UsageRangePreset.YESTERDAY, now, 0L)
        assertEquals(86_400_000L, yesterday.endMs - yesterday.startMs)
        assertFalse(yesterday.contains(now))

        val month = UsageRangeBounds.bounds(UsageRangePreset.THIS_MONTH, now, 0L)
        assertEquals(1.0, dayOfMonth(month.startMs, tz).toDouble(), 0.0)
        assertTrue(month.contains(now))
        assertEquals(Calendar.MARCH, monthOf(month.endMs - 1, tz))
        assertTrue(month.contains(now))

        val last = UsageRangeBounds.bounds(UsageRangePreset.LAST_MONTH, now, 0L)
        assertEquals(Calendar.FEBRUARY, monthOf(last.startMs, tz))
        assertEquals(Calendar.FEBRUARY, monthOf(last.endMs - 1, tz))
        assertEquals(28 * 86_400_000L, last.endMs - last.startMs)

        val week = UsageRangeBounds.bounds(UsageRangePreset.THIS_WEEK, now, 0L)
        assertEquals(Calendar.MONDAY, weekDay(week.startMs, tz))
        assertTrue(week.contains(now))
        assertEquals(7 * 86_400_000L, week.endMs - week.startMs)

        val custom = UsageRangeBounds.bounds(
            UsageRangePreset.CUSTOM, now, 0L,
            customStartMs = now - 2 * 86_400_000L, customEndMs = now,
        )
        assertTrue(custom.contains(now - 86_400_000L))
        assertTrue(custom.days() >= 2)
    }

    @Test
    fun csv_escape_bom_and_newlines() {
        assertEquals("a", UsageCsv.escape("a"))
        assertEquals("\"a,b\"", UsageCsv.escape("a,b"))
        assertEquals("\"a\"\"b\"", UsageCsv.escape("a\"b"))
        assertEquals("\"a\nb\"", UsageCsv.escape("a\nb"))
        val csv = UsageCsv.build(listOf("model", "token"), listOf(listOf("gpt-4o", "100"), listOf("a,b", "2")))
        assertTrue(csv.startsWith("\uFEFF"))
        assertTrue(csv.contains("\"a,b\",2"))
        assertTrue(csv.contains("\r\n"))
        assertEquals(3, csv.trim().split("\r\n").size)
    }

    private fun dayOfMonth(ms: Long, tz: TimeZone): Int =
        Calendar.getInstance(tz).apply { timeInMillis = ms }.get(Calendar.DAY_OF_MONTH)

    private fun monthOf(ms: Long, tz: TimeZone): Int =
        Calendar.getInstance(tz).apply { timeInMillis = ms }.get(Calendar.MONTH)

    private fun weekDay(ms: Long, tz: TimeZone): Int =
        Calendar.getInstance(tz).apply { timeInMillis = ms }.get(Calendar.DAY_OF_WEEK)
}
