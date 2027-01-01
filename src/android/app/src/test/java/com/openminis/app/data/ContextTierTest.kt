package com.openminis.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.openminis.app.security.Decision
import com.openminis.app.security.PermissionMode
import com.openminis.app.security.SecurityGateImpl
import com.openminis.app.tools.ContextTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [T-oturum-baglam-00] ContextTier tablosu + ContextManager karar/kayıt +
 * `context` aracı gate sınıfları.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ContextTierTest {

    private lateinit var context: Context
    private val gate = SecurityGateImpl().apply { setPermissionMode(PermissionMode.ASK) }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ContextManager.resetForTest(context)
        CompactMarkerArchive.resetForTest(context)
    }

    @Test
    fun `four tiers map window sizes and keep invariants`() {
        assertEquals("small", ContextTier.forWindow(16_000).name)
        assertEquals("medium", ContextTier.forWindow(48_000).name)
        assertEquals("large", ContextTier.forWindow(100_000).name)
        assertEquals("xl", ContextTier.forWindow(200_000).name)
        for (w in listOf(32_000, 48_000, 64_000, 100_000, 128_000, 200_000, 1_000_000)) {
            val t = ContextTier.forWindow(w)
            assertTrue("$w: ${ContextTier.invariants(t)}", ContextTier.invariants(t).isEmpty())
        }
        assertTrue(ContextTier.forWindow(16_000).exhaustedOnly)
        assertFalse(ContextTier.forWindow(16_000).autoCompactAllowed)
    }

    @Test
    fun `small tier only reports exhausted near the ceiling`() {
        val t = ContextTier.forWindow(20_000)
        assertEquals(ContextTier.Decision.OK, t.decide(10_000))
        assertEquals(ContextTier.Decision.EXHAUSTED, t.decide(19_000))
    }

    @Test
    fun `trim and compact decisions follow the table thresholds`() {
        val t = ContextTier.forWindow(100_000)
        assertEquals(50_000, t.trimL1At)
        assertEquals(70_000, t.trimL2At)
        assertEquals(85_000, t.trimL3At)
        assertEquals(75_000, t.compactAt)
        assertEquals(ContextTier.Decision.OK, t.decide(10_000))
        assertEquals(ContextTier.Decision.TRIM, t.decide(55_000))
        assertEquals(ContextTier.TrimLevel.L1_STRIP_THINKING, t.trimLevelFor(55_000))
        assertEquals(ContextTier.TrimLevel.L2_STUB_TOOL_OUTPUTS, t.trimLevelFor(80_000))
        assertEquals(ContextTier.Decision.COMPACT, t.decide(76_000))
    }

    @Test
    fun `buffer tokens override the percent inside the 50 to 95 band`() {
        val t = ContextTier.forWindow(100_000, bufferTokens = 10_000)
        assertEquals(90_000, t.compactAt)
        val clamped = ContextTier.forWindow(100_000, bufferTokens = 90_000)
        assertEquals(50_000, clamped.compactAt)
        val pct = ContextTier.forWindow(100_000, compactPercent = 60)
        assertEquals(60_000, pct.compactAt)
    }

    @Test
    fun `tier policy matches ContextPolicy for the same window`() {
        for (w in listOf(48_000, 100_000, 200_000)) {
            val tier = ContextTier.forWindow(w)
            val policy = ContextPolicy.forContextWindow(w)
            assertEquals("$w compact", policy.compactThreshold, tier.compactAt)
            assertEquals("$w offload", policy.offloadThreshold, tier.offloadAt)
            assertEquals("$w tier", policy.exhaustedOnly, tier.exhaustedOnly)
        }
    }

    @Test
    fun `zero or negative window yields a closed tier`() {
        val t = ContextTier.forWindow(0)
        assertEquals(0, t.window)
        assertTrue(t.exhaustedOnly)
        assertEquals(ContextTier.Decision.EXHAUSTED, t.decide(100))
    }

    @Test
    fun `manager records a snapshot and read actions return it`() {
        ContextManager.record(context, "s1", tokens = 60_000, window = 100_000, markers = 2)
        val snap = ContextManager.snapshot(context, "s1")
        assertNotNull(snap)
        assertEquals(60, snap!!.percent)
        assertEquals("TRIM", snap.decision)
        assertEquals("large", snap.tier)

        val status = ContextTool.execute("""{"tool_title":"t","action":"status"}""", "s1", context)
        assertTrue(status.success)
        assertTrue(status.output.contains("\"decision\": \"TRIM\""))

        val stats = ContextTool.execute("""{"tool_title":"t","action":"stats"}""", "s1", context)
        assertTrue(stats.success)
        assertTrue(stats.output.contains("invalidatedMarkers"))
    }

    @Test
    fun `session without a snapshot reports an error instead of zeroes`() {
        val r = ContextTool.execute("""{"tool_title":"t","action":"status"}""", "yok", context)
        assertFalse(r.success)
    }

    @Test
    fun `write actions fail cleanly when the context hooks are not installed`() {
        ContextManager.record(context, "s1", tokens = 80_000, window = 100_000)
        val r = ContextTool.execute("""{"tool_title":"t","action":"compact"}""", "s1", context)
        assertFalse(r.success)
        assertTrue(r.output.contains("NOT_RUNNING"))
    }

    @Test
    fun `write actions use the hooks and release the single-flight lock`() {
        ContextManager.record(context, "s1", tokens = 80_000, window = 100_000)
        var called: String? = null
        ContextManager.hooks = object : ContextManager.Hooks {
            override suspend fun compact(sessionId: String, throughId: String?): String? { called = "compact:$sessionId"; return null }
            override suspend fun undoCompact(sessionId: String, markerId: String): String? { called = "undo:$markerId"; return null }
            override suspend fun clearToolResults(sessionId: String): String? { called = "clear_tool"; return null }
            override suspend fun clearReasoning(sessionId: String): String? { called = "clear_reason"; return null }
            override fun markerCount(sessionId: String): Int = 1
        }
        val r = ContextTool.execute("""{"tool_title":"t","action":"compact"}""", "s1", context)
        assertTrue(r.success)
        assertEquals("compact:s1", called)
        assertFalse("kilit bırakılmalı", ContextManager.isBusy())

        // ikinci çağrı kilit doluysa BUSY
        assertTrue(ContextManager.tryBegin())
        val busy = ContextTool.execute("""{"tool_title":"t","action":"clear_reasoning"}""", "s1", context)
        assertFalse(busy.success)
        assertTrue(busy.output.contains("BUSY"))
        ContextManager.release()
    }

    @Test
    fun `preview returns numbers without applying`() {
        ContextManager.record(context, "s1", tokens = 90_000, window = 100_000)
        val r = ContextTool.execute("""{"tool_title":"t","action":"compact","preview":true}""", "s1", context)
        assertTrue(r.success)
        assertTrue(r.output.contains("\"preview\": true"))
    }

    @Test
    fun `gate classifies context reads as allow and writes as confirm`() {
        for (a in listOf("status", "breakdown", "stats", "markers")) {
            val d = gate.decide(gate.classify(ContextTool.NAME, """{"action":"$a"}"""), PermissionMode.ASK)
            assertTrue("$a okuma olmalı, gelen $d", d is Decision.Allow)
        }
        for (a in listOf("compact", "clear_tool_results", "clear_reasoning", "undo_compact")) {
            val d = gate.decide(gate.classify(ContextTool.NAME, """{"action":"$a"}"""), PermissionMode.ASK)
            assertTrue("$a onay istemeli, gelen $d", d is Decision.NeedConfirm)
        }
        assertTrue(com.openminis.app.security.WorkToolGatePolicy.isReadOnly("context", "{}"))
    }

    @Test
    fun `tool has no session parameter and marker archive keeps masked previews`() {
        val def = ContextTool.definition()
        assertFalse(def.parameters.containsKey("session"))
        CompactMarkerArchive.install(context)
        CompactMarkerArchive.pending?.invoke("m1", "s1", "özet sk-abcdefghijklmnopqrstuvwxyz012345")
        val list = CompactMarkerArchive.forSession(context, "s1")
        assertEquals(1, list.size)
        assertFalse(list[0].summaryPreview.contains("sk-abcdef"))
        assertNull(ContextManager.snapshot(context, "olmayan"))
    }
}
