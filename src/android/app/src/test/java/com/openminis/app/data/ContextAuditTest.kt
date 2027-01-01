package com.openminis.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * [T-oturum-baglam-02] Bağlam olayları denetim kaydı:
 * satır → JSONL, maskeleme + kırpma, oturum süzgeci, satır tavanı + günlük arşiv.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ContextAuditTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ContextAudit.resetForTest(context)
    }

    @Test
    fun `record then recent returns the event with mask and clip`() {
        ContextAudit.record(context, "compact", "s1", "tüm geçmiş", ok = true)
        val long = "sk-abcdefghijklmnopqrstuvwxyz012345 " + "x".repeat(400)
        ContextAudit.record(context, "undo_compact", "s1", long, ok = false)

        val all = ContextAudit.recent(context, 10)
        assertEquals(2, all.size)
        assertEquals("compact", all[0].kind)
        assertTrue(all[0].ok)
        assertFalse(all[1].ok)
        assertFalse("sır maskelenmeli", all[1].detail.contains("sk-abcdefgh"))
        assertTrue("detay kırpılmalı", all[1].detail.length <= ContextAudit.DETAIL_MAX)
    }

    @Test
    fun `forSession filters to the session and respects the limit`() {
        ContextAudit.record(context, "compact", "s1", "a")
        ContextAudit.record(context, "compact", "s2", "b")
        ContextAudit.record(context, "undo_compact", "s1", "c")
        val s1 = ContextAudit.forSession(context, "s1", 10)
        assertEquals(2, s1.size)
        assertTrue(s1.all { it.sessionId == "s1" })
        assertEquals(1, ContextAudit.forSession(context, "s1", 1).size)
        assertTrue(ContextAudit.forSession(context, "yok", 10).isEmpty())
    }

    @Test
    fun `line cap rotates overflow into a daily archive`() {
        val f = File(context.filesDir, "context_audit.jsonl")
        // Tavanı aşacak kadar satır yaz (doğrudan dosyaya, sonra bir kayıt tetikler)
        val filler = (1..ContextAudit.MAX_LINES + 20).joinToString("\n") {
            """{"atMs":$it,"kind":"fill","sessionId":"s1","detail":"d$it","ok":true}"""
        }
        f.writeText(filler + "\n")
        ContextAudit.record(context, "compact", "s1", "son")

        val lines = f.readLines().filter { it.isNotBlank() }
        assertTrue("tavandan fazla satır kalmamalı: ${lines.size}", lines.size <= ContextAudit.MAX_LINES)
        val archives = context.filesDir.listFiles()
            ?.filter { it.name.startsWith("context_audit-") && it.name.endsWith(".jsonl") }
            ?: emptyList()
        assertTrue("günlük arşiv oluşmalı", archives.isNotEmpty())
        val archived = archives.first().readLines().count { it.isNotBlank() }
        assertTrue("taşan satırlar arşive yazılmalı: $archived", archived >= 20)
        assertEquals("son", ContextAudit.recent(context, 1).single().detail)
    }
}
