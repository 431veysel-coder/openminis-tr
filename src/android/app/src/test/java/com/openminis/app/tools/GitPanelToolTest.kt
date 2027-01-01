package com.openminis.app.tools

import com.openminis.app.security.Decision
import com.openminis.app.security.PermissionMode
import com.openminis.app.security.SecurityGateImpl
import com.openminis.app.security.WorkToolGatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-git-panel-tool] `git_panel` ajel aracı: gate sınıflandırması + saf
 * doğrulama yardımcıları (dal adı / repo yolu).
 */
class GitPanelToolTest {

    private val gate = SecurityGateImpl().apply { setPermissionMode(PermissionMode.ASK) }

    @Test
    fun `read actions are auto-allowed and write actions need confirmation`() {
        for (a in GitPanelTool.READ_ACTIONS) {
            val cmd = gate.classify(GitPanelTool.NAME, """{"action":"$a"}""")
            val d = gate.decide(cmd, PermissionMode.ASK)
            assertTrue("$a okuma otomatik izinli olmalı, gelen $d", d is Decision.Allow)
        }
        for (a in GitPanelTool.WRITE_ACTIONS) {
            val d = gate.decide(gate.classify(GitPanelTool.NAME, """{"action":"$a"}"""), PermissionMode.ASK)
            assertTrue("$a onay istemeli, gelen $d", d is Decision.NeedConfirm)
        }
    }

    @Test
    fun `gate registry knows git_panel and defaults to status`() {
        assertTrue(WorkToolGatePolicy.NAMES.contains("git_panel"))
        assertTrue(WorkToolGatePolicy.isReadOnly("git_panel", "{}"))
        assertEquals("status", WorkToolGatePolicy.actionOf("{}", "git_panel"))
        assertFalse(WorkToolGatePolicy.isReadOnly("git_panel", """{"action":"commit"}"""))
        assertFalse(WorkToolGatePolicy.isReadOnly("git_panel", """{"action":"stage"}"""))
        assertTrue(WorkToolGatePolicy.isReadOnly("git_panel", """{"action":"conflicts"}"""))
    }

    @Test
    fun `refs read actions stay automatic and ref writes ask`() {
        for (a in listOf("tags", "audit")) {
            val d = gate.decide(gate.classify(GitPanelTool.NAME, """{"action":"$a"}"""), PermissionMode.ASK)
            assertTrue("$a okuma olmalı, gelen $d", d is Decision.Allow)
        }
        for (a in listOf("tag", "remote_set", "fetch")) {
            val d = gate.decide(gate.classify(GitPanelTool.NAME, """{"action":"$a"}"""), PermissionMode.ASK)
            assertTrue("$a onay istemeli, gelen $d", d is Decision.NeedConfirm)
            assertTrue("$a WRITE_ACTIONS içinde olmalı", GitPanelTool.WRITE_ACTIONS.contains(a))
        }
    }

    @Test
    fun `forbidden destructive actions are not part of the tool surface`() {
        val all = GitPanelTool.READ_ACTIONS + GitPanelTool.WRITE_ACTIONS
        for (bad in listOf("push", "push_force", "force_push", "reset_hard", "clean", "rebase")) {
            assertFalse("$bad araç yüzeyinde olmamalı", all.contains(bad))
        }
        // [T-git-panel-undo] yıkıcı eylemler yüzeyde ama onay sınıfında.
        for (ok in listOf("discard", "reset", "revert", "amend", "undo")) {
            assertTrue("$ok yüzeyde olmalı", all.contains(ok))
        }
    }

    @Test
    fun `reset hard mode is rejected before reaching git`() {
        val d = gate.decide(gate.classify(GitPanelTool.NAME, """{"action":"reset","mode":"hard"}"""), PermissionMode.ASK)
        assertTrue(d is Decision.NeedConfirm)
    }

    @Test
    fun `undo restore record round trips through GitUndo`() {
        val tmp = java.nio.file.Files.createTempDirectory("gitundo").toFile()
        try {
            java.io.File(tmp, ".git").mkdirs()
            val e = com.openminis.app.git.GitUndo.Entry(
                id = "u1", kind = "discard", paths = listOf("a.txt"), atMs = 1L,
            )
            com.openminis.app.git.GitUndo.save(tmp, e)
            val last = com.openminis.app.git.GitUndo.last(tmp)
            assertEquals("discard", last?.kind)
            assertEquals(listOf("a.txt"), last?.paths)
            com.openminis.app.git.GitUndo.clear(tmp)
            assertNull(com.openminis.app.git.GitUndo.last(tmp))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `branch names are validated before reaching git`() {
        assertNull(GitPanelTool.validateBranchName("feature/login"))
        assertNull(GitPanelTool.validateBranchName("release-1.2.3"))
        assertNotNull(GitPanelTool.validateBranchName(""))
        assertNotNull(GitPanelTool.validateBranchName("-delete"))
        assertNotNull(GitPanelTool.validateBranchName("a;rm -rf /"))
        assertNotNull(GitPanelTool.validateBranchName("a b"))
        assertNotNull(GitPanelTool.validateBranchName("a..b"))
        assertNotNull(GitPanelTool.validateBranchName("a//b"))
        assertNotNull(GitPanelTool.validateBranchName("main.lock"))
        assertNotNull(GitPanelTool.validateBranchName("$(whoami)"))
    }

    @Test
    fun `repo paths reject traversal absolute and backslash`() {
        assertNull(GitPanelTool.validateRepoPath("app/src/main.kt"))
        assertNotNull(GitPanelTool.validateRepoPath(""))
        assertNotNull(GitPanelTool.validateRepoPath("/etc/passwd"))
        assertNotNull(GitPanelTool.validateRepoPath("../other.txt"))
        assertNotNull(GitPanelTool.validateRepoPath("a/../../b"))
        assertNotNull(GitPanelTool.validateRepoPath("a\\b"))
    }
}
