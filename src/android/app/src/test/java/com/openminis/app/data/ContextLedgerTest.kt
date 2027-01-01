package com.openminis.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.openminis.app.security.Decision
import com.openminis.app.security.PermissionMode
import com.openminis.app.security.SecurityGateImpl
import com.openminis.app.tools.ContextTool
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [T-baglam-defteri] Dış bellek defteri: dosya → yol + 1 satır özet; içerik
 * deftere girmez; render en fazla 12 satır; şema INDEX.json ile uyumlu.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ContextLedgerTest {

    private lateinit var context: Context
    private val gate = SecurityGateImpl().apply { setPermissionMode(PermissionMode.ASK) }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ContextLedger.clear(context, "s1")
    }

    @Test
    fun `record stores pointer not content and computes sha lines bytes`() {
        val content = "satir1\nsatir2\nsatir3"
        ContextLedger.record(context, "s1", "src/GitMask.kt", "remote URL maskeleme", content = content)
        val e = ContextLedger.list(context, "s1").single()
        assertEquals("src/GitMask.kt", e.path)
        assertEquals(3, e.lines)
        assertEquals(content.toByteArray().size.toLong(), e.bytes)
        assertEquals(64, e.sha256.length)
        assertTrue(e.summary.contains("maskeleme"))
        // içerik defterde yok
        assertFalse(e.summary.contains("satir1"))
    }

    @Test
    fun `summary is masked and truncated`() {
        ContextLedger.record(context, "s1", "a.kt", "token sk-abcdefghijklmnopqrstuvwxyz012345 " + "x".repeat(200), content = "")
        val e = ContextLedger.list(context, "s1").single()
        assertFalse(e.summary.contains("sk-abcdef"))
        assertTrue(e.summary.length <= 120)
    }

    @Test
    fun `same path updates in place and remove works`() {
        ContextLedger.record(context, "s1", "a.kt", "ilk", content = "1")
        ContextLedger.record(context, "s1", "a.kt", "ikinci", content = "12")
        val all = ContextLedger.list(context, "s1")
        assertEquals(1, all.size)
        assertEquals("ikinci", all[0].summary)
        assertTrue(ContextLedger.remove(context, "s1", "a.kt"))
        assertTrue(ContextLedger.list(context, "s1").isEmpty())
        assertFalse(ContextLedger.remove(context, "s1", "a.kt"))
    }

    @Test
    fun `render is bounded to twelve lines plus header`() {
        for (i in 1..20) ContextLedger.record(context, "s1", "f$i.kt", "dosya $i", content = "x")
        val text = ContextLedger.render(context, "s1")
        val lines = text.lines()
        assertEquals(13, lines.size) // başlık + 12 satır
        assertTrue(lines[0].contains("20 dosya"))
        assertTrue(lines[0].contains("son 12"))
        assertTrue(context.let { ContextLedger.hint(it, "s1") }.contains("20 dosya"))
    }

    @Test
    fun `ledger max entries is capped at 200`() {
        for (i in 1..205) ContextLedger.record(context, "s1", "f$i.kt", "s", content = "")
        assertEquals(200, ContextLedger.list(context, "s1").size)
    }

    @Test
    fun `schema matches the kod-hazirlik INDEX field names`() {
        ContextLedger.record(context, "s1", "a.kt", "özet", content = "abc")
        val f = java.io.File(java.io.File(context.filesDir, "context-ledger"), "s1.json")
        val o = JSONObject(f.readText())
        assertEquals(1, o.getInt("schema"))
        val entry = o.getJSONArray("files").getJSONObject(0)
        for (k in listOf("path", "summary", "bytes", "lines", "sha256", "status")) {
            assertTrue("alan yok: $k", entry.has(k))
        }
    }

    @Test
    fun `tool defter read is automatic and defter_guncelle asks`() {
        val d1 = gate.decide(gate.classify(ContextTool.NAME, """{"action":"defter"}"""), PermissionMode.ASK)
        assertTrue(d1 is Decision.Allow)
        val d2 = gate.decide(gate.classify(ContextTool.NAME, """{"action":"defter_guncelle"}"""), PermissionMode.ASK)
        assertTrue(d2 is Decision.NeedConfirm)
        assertTrue(ContextTool.READ_ACTIONS.contains("defter"))
        assertTrue(ContextTool.WRITE_ACTIONS.contains("defter_guncelle"))
    }

    @Test
    fun `hook auto-records a written file as A then M on rewrite`() {
        val f = java.io.File(context.filesDir, "hook-demo.kt")
        f.writeText("a\nb\n")
        com.openminis.app.tools.ContextLedgerHook.record(
            context, "s1", "demo/hook-demo.kt", f, "ilk yazma", status = "A",
        )
        val e1 = ContextLedger.list(context, "s1").single()
        assertEquals("A", e1.status)
        assertEquals(2, e1.lines)
        assertEquals(4L, e1.bytes)
        f.writeText("a\nb\nc\n")
        com.openminis.app.tools.ContextLedgerHook.record(
            context, "s1", "demo/hook-demo.kt", f, "", status = "M",
        )
        val e2 = ContextLedger.list(context, "s1").single()
        assertEquals("M", e2.status)
        assertEquals("demo/hook-demo.kt", e2.summary) // boş özet yola düşer
        assertEquals(3, e2.lines)
    }

    @Test
    fun `hook ignores blank session and blank path`() {
        val f = java.io.File(context.filesDir, "nope.txt")
        com.openminis.app.tools.ContextLedgerHook.record(context, "", "a.kt", f, "x")
        com.openminis.app.tools.ContextLedgerHook.record(context, "s1", "  ", f, "x")
        assertTrue(ContextLedger.list(context, "s1").isEmpty())
        assertTrue(ContextLedger.list(context, "").isEmpty())
    }

    @Test
    fun `status reports the ledger count without a separate defter call`() {
        ContextLedger.record(context, "s1", "a.kt", "özet", content = "abc")
        val r = ContextTool.execute("""{"tool_title":"t","action":"status"}""", "s1", context)
        assertTrue(r.output.contains("\"defter\": 1") || r.output.contains("\"defter\":1"))
    }

    @Test
    fun `tool write then read round trips through the execute path`() {
        val w = ContextTool.execute(
            """{"tool_title":"t","action":"defter_guncelle","path":"x.kt","summary":"deneme","content":"ab"}""",
            "s1", context,
        )
        assertTrue(w.success)
        assertTrue(w.output.contains("\"saved\": \"x.kt\""))
        val r = ContextTool.execute("""{"tool_title":"t","action":"defter"}""", "s1", context)
        assertTrue(r.success)
        assertTrue(r.output.contains("x.kt"))
        assertTrue(r.output.contains("deneme"))
    }
}
