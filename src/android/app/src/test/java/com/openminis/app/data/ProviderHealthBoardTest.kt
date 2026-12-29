package com.openminis.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-model-connection-09] Pano: kart satırı, test sırası, özet, model süzgeci, JSON. */
class ProviderHealthBoardTest {

    private fun probe(id: String, ok: Boolean, ms: Long, at: Long = 1000L) = ConnectionProbe(id, ok, ms, at, if (ok) "" else "403")

    @Test
    fun card_line_has_clock_latency_and_mark() {
        val line = ProviderHealthBoard.cardLine(ProviderTestOutcome("p", true, 820, 1000))
        assertTrue(line.contains("820 ms"))
        assertTrue(line.contains("✓"))
        assertTrue(ProviderHealthBoard.cardLine(ProviderTestOutcome("p", false, 1200, 1000)).contains("✗"))
    }

    @Test
    fun test_all_order_puts_bad_first_and_unseen_last() {
        val probes = listOf(probe("iyi", true, 100), probe("kotu", false, 500))
        val order = ProviderHealthBoard.testAllOrder(listOf("iyi", "kotu", "yeni"), probes)
        assertEquals("kotu", order.first())
        // bilinmeyen (test edilmemiş) sağlık, iyi olanın önüne gelir (BAD → UNKNOWN → WARN → GOOD)
        assertEquals("yeni", order[1])
        assertEquals("iyi", order.last())
        assertEquals(3, order.size)
    }

    @Test
    fun summary_counts_and_untested() {
        val probes = listOf(probe("a", true, 100), probe("b", false, 200))
        val s = ProviderHealthBoard.summaryLine(listOf("a", "b", "c"), probes)
        assertTrue(s.contains("1/2 iyi"))
        assertTrue(s.contains("1 test edilmedi"))
        assertEquals("Henüz test yok", ProviderHealthBoard.summaryLine(listOf("a"), emptyList()).substringBefore(" ·"))
    }

    @Test
    fun model_filter_enabled_only_and_context_sort() {
        val models = listOf("gpt-4o" to 128000, "claude-sonnet-4-5" to 200000, "gpt-5.2" to 400000)
        val filtered = ProviderHealthBoard.filterModelList(models, "gpt", enabledOnly = false, enabled = emptySet())
        assertEquals(listOf("gpt-4o", "gpt-5.2"), filtered.map { it.first })
        val enabledOnly = ProviderHealthBoard.filterModelList(models, "", enabledOnly = true, enabled = setOf("gpt-5.2"))
        assertEquals(listOf("gpt-5.2"), enabledOnly.map { it.first })
        val byCtx = ProviderHealthBoard.filterModelList(models, "", enabledOnly = false, enabled = emptySet(), sortByContext = true)
        assertEquals("gpt-5.2", byCtx.first().first)
    }

    @Test
    fun endpoint_warning_and_strong_flag() {
        val http = ProviderHealthBoard.endpointWarnings("http://api.example.com", "sk-x")
        assertFalse(http.ok)
        assertTrue(ProviderHealthBoard.isStrongWarning(http))
        val local = ProviderHealthBoard.endpointWarnings("http://localhost:8080", "sk-x")
        assertTrue(local.ok)
        assertFalse(ProviderHealthBoard.isStrongWarning(local))
    }

    @Test
    fun probes_json_roundtrip_caps_at_50() {
        val probes = (1..60).map { probe("p", it % 2 == 0, it.toLong(), it.toLong()) }
        val json = ProviderHealthBoard.probesToJson(probes)
        val back = ProviderHealthBoard.probesFromJson(json)
        assertEquals(ProviderHealthBoard.MAX_PROBES, back.size)
        assertEquals(11L, back.first().atMs)
        assertTrue(ProviderHealthBoard.probesFromJson("bozuk").isEmpty())
    }
}
