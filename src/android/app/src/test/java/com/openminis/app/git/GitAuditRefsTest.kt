package com.openminis.app.git

import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
import java.io.File

/**
 * [T-git-03-refs] Denetim izi (2000 satır + rotasyon) ve etiket/uzak adres
 * doğrulayıcıları.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class GitAuditRefsTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        GitAudit.resetForTest(context)
    }

    @Test
    fun `audit records newest first when read and keeps meta`() {
        GitAudit.record(context, "commit", actor = "agent", detail = "mesaj", ok = true)
        GitAudit.record(context, "discard", actor = "user", detail = "a.kt", ok = false)
        val entries = GitAudit.recent(context, 10)
        assertEquals(2, entries.size)
        assertEquals("commit", entries[0].action)
        assertEquals("agent", entries[0].actor)
        assertEquals("discard", entries[1].action)
        assertFalse(entries[1].ok)
    }

    @Test
    fun `audit caps at 2000 lines and rotates overflow to a daily archive`() {
        val f = File(context.filesDir, "git_audit.jsonl")
        f.writeText((1..2005).joinToString("\n") { """{"ts":$it,"action":"x","actor":"a","detail":"","ok":true}""" })
        GitAudit.record(context, "commit", "agent", "son", true)
        val lines = f.readLines()
        assertTrue(lines.size <= GitAudit.MAX_LINES)
        val archives = File(context.filesDir, "git_audit").listFiles()?.filter { it.name.startsWith("audit-") } ?: emptyList()
        assertTrue(archives.isNotEmpty())
    }

    @Test
    fun `tag names follow branch-like rules`() {
        assertNull(com.openminis.app.tools.GitPanelTool.validateTagName("v1.2.3"))
        assertNull(com.openminis.app.tools.GitPanelTool.validateTagName("release-2026"))
        assertNotNull(com.openminis.app.tools.GitPanelTool.validateTagName(""))
        assertNotNull(com.openminis.app.tools.GitPanelTool.validateTagName("-bad"))
        assertNotNull(com.openminis.app.tools.GitPanelTool.validateTagName("a..b"))
        assertNotNull(com.openminis.app.tools.GitPanelTool.validateTagName("a b"))
        assertNotNull(com.openminis.app.tools.GitPanelTool.validateTagName("$(rm)"))
    }

    @Test
    fun `remote urls accept https ssh and git at forms only`() {
        assertNull(com.openminis.app.tools.GitPanelTool.validateRemoteUrl("https://github.com/o/r.git"))
        assertNull(com.openminis.app.tools.GitPanelTool.validateRemoteUrl("ssh://git@github.com/o/r.git"))
        assertNull(com.openminis.app.tools.GitPanelTool.validateRemoteUrl("git@github.com:o/r.git"))
        assertNotNull(com.openminis.app.tools.GitPanelTool.validateRemoteUrl("http://github.com/o/r.git"))
        assertNotNull(com.openminis.app.tools.GitPanelTool.validateRemoteUrl(""))
        assertNotNull(com.openminis.app.tools.GitPanelTool.validateRemoteUrl("https://x y/"))
        assertNotNull(com.openminis.app.tools.GitPanelTool.validateRemoteUrl("javascript:alert(1)"))
        assertNotNull(com.openminis.app.tools.GitPanelTool.validateRemoteUrl("https://github.com/" + "a".repeat(600)))
    }
}
