package com.openminis.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-model-connection] Anahtar maskeleme, endpoint kontrolü, sağlık özeti. */
class ModelConnectionHealthTest {

    @Test
    fun mask_key_hides_middle() {
        assertEquals("—", ModelConnection.maskApiKey(""))
        assertEquals("••••", ModelConnection.maskApiKey("abcd"))
        assertEquals("sk-••••34", ModelConnection.maskApiKey("sk-123456789034"))
        assertFalse(ModelConnection.maskApiKey("sk-secret-123456").contains("secret"))
    }

    @Test
    fun endpoint_check_flags_missing_and_insecure() {
        val ok = ModelConnection.checkEndpoint("https://api.example.com/v1", "sk-abc")
        assertTrue(ok.ok)
        assertTrue(ok.problems.isEmpty())

        val missingUrl = ModelConnection.checkEndpoint("", "sk-abc")
        assertFalse(missingUrl.ok)
        assertTrue(missingUrl.problems.any { it.contains("Base URL yok") })

        val noKey = ModelConnection.checkEndpoint("https://api.example.com", "", requiresKey = true)
        assertTrue(noKey.problems.any { it.contains("anahtarı") })
        assertTrue(ModelConnection.checkEndpoint("https://api.example.com", "", requiresKey = false).ok)

        val insecure = ModelConnection.checkEndpoint("http://api.example.com", "sk-abc")
        assertTrue(insecure.problems.any { it.contains("http") })
        assertTrue(ModelConnection.checkEndpoint("http://localhost:8080", "sk-abc").ok)
        assertTrue(ModelConnection.checkEndpoint("http://10.0.2.2:8080", "sk-abc").ok)
    }

    @Test
    fun summarize_probes_and_levels() {
        val probes = listOf(
            ConnectionProbe("p", true, 200, 1),
            ConnectionProbe("p", true, 300, 2),
            ConnectionProbe("p", true, 400, 3),
        )
        val h = ModelConnection.summarize("p", probes)
        assertEquals(3, h.total)
        assertEquals(3, h.okCount)
        assertEquals(300L, h.avgLatencyMs)
        assertEquals(HealthLevel.GOOD, h.level())
        assertEquals(3L, h.lastOkAtMs)

        val bad = ModelConnection.summarize("p", listOf(ConnectionProbe("p", false, 100, 5, "403")))
        assertEquals(HealthLevel.BAD, bad.level())
        assertEquals("403", bad.lastError)

        val unknown = ModelConnection.summarize("p", emptyList())
        assertEquals(HealthLevel.UNKNOWN, unknown.level())
        assertEquals(HealthLevel.WARN, ModelConnection.summarize("p", listOf(ConnectionProbe("p", true, 5000, 1))).level())
    }

    @Test
    fun probe_order_bad_first_and_latency_format() {
        val health = listOf(
            ConnectionHealth("good", 5, 5, 100),
            ConnectionHealth("bad", 5, 1, 100),
            ConnectionHealth("unknown", 0, 0, 0),
        )
        assertEquals(listOf("bad", "unknown", "good"), ModelConnection.probeOrder(health))
        assertEquals("120 ms", ModelConnection.formatLatency(120))
        assertEquals("1,5 sn", ModelConnection.formatLatency(1500))
    }

    @Test
    fun summarize_all_and_filter_models() {
        val list = listOf(ConnectionHealth("a", 2, 2, 100), ConnectionHealth("b", 2, 0, 100))
        assertTrue(ModelConnection.summarizeAll(list).startsWith("1/2 iyi"))
        assertTrue(ModelConnection.summarizeAll(list).contains("1 kötü"))
        assertEquals("Bağlantı yok", ModelConnection.summarizeAll(emptyList()))
        val models = listOf("gpt-5.2", "claude-sonnet-5", "gpt-4o", "gpt-5.2-mini")
        assertEquals(listOf("claude-sonnet-5", "gpt-4o", "gpt-5.2", "gpt-5.2-mini"), ModelConnection.filterModels(models, ""))
        assertEquals(listOf("gpt-4o", "gpt-5.2", "gpt-5.2-mini"), ModelConnection.filterModels(models, "gpt"))
        assertEquals(listOf("gpt-5.2", "gpt-5.2-mini"), ModelConnection.filterModels(models, "gpt-5"))
    }
}
