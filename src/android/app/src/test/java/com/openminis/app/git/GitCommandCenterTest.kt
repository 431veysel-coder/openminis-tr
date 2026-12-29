package com.openminis.app.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** [T-git-command-center] Yıkıcılık, reset modları, akış etiketleri, günlük kırpma. */
class GitCommandCenterTest {

    @Test
    fun destructive_actions_require_confirmation_unknown_is_conservative() {
        assertTrue(GitCommandCenter.requiresConfirmation("reset_hard"))
        assertTrue(GitCommandCenter.requiresConfirmation("push_lease"))
        assertFalse(GitCommandCenter.requiresConfirmation("fetch"))
        assertFalse(GitCommandCenter.requiresConfirmation("push"))
        assertTrue(GitCommandCenter.requiresConfirmation("bilinmeyen"))
        assertNotNull(GitCommandCenter.action("rebase")?.warning)
    }

    @Test
    fun reset_args_match_mode() {
        assertEquals(listOf("reset", "--hard", "HEAD~1"), GitCommandCenter.resetArgs(GitResetMode.HARD))
        assertEquals(listOf("reset", "--soft", "abc123"), GitCommandCenter.resetArgs(GitResetMode.SOFT, "abc123"))
        assertFalse(GitCommandCenter.resetArgs(GitResetMode.MIXED).contains("--hard"))
        assertTrue(GitResetMode.HARD.danger)
    }

    @Test
    fun in_progress_labels_detected_from_git_dir() {
        val dir = Files.createTempDirectory("gitdir").toFile()
        assertNull(GitCommandCenter.inProgressLabel(dir))
        File(dir, "rebase-merge").mkdirs()
        assertEquals("Rebase sürüyor", GitCommandCenter.inProgressLabel(dir))
        assertEquals("git rebase --continue" to "git rebase --abort", GitCommandCenter.continueCommands("Rebase sürüyor"))
        assertEquals("git merge --abort", GitCommandCenter.continueCommands("Birleştirme sürüyor")?.second)
        assertNull(GitCommandCenter.continueCommands("bilinmeyen"))
        File(dir, "rebase-merge").delete()
        File(dir, "MERGE_HEAD").writeText("x")
        assertEquals("Birleştirme sürüyor", GitCommandCenter.inProgressLabel(dir))
    }

    @Test
    fun ref_name_validation() {
        listOf("main", "feat/ekosistem-v2", "release/v1.2.3", "hotfix_1").forEach {
            assertTrue("geçerli olmalı: $it", GitCommandCenter.isValidRefName(it))
        }
        listOf("", "-bad", ".hidden", "a b", "a..b", "a~1", "a^", "a:b", "a?", "a*", "a[0]", "a//b", "@", "x.lock", "başlık").forEach {
            assertFalse("geçersiz olmalı: $it", GitCommandCenter.isValidRefName(it))
        }
    }

    @Test
    fun remote_url_validation() {
        listOf(
            "https://github.com/a/b.git", "git@github.com:a/b.git", "ssh://git@host/repo",
            "/srv/git/repo.git", "C:\\repo",
        ).forEach { assertTrue("geçerli olmalı: $it", GitCommandCenter.validRemoteUrl(it)) }
        listOf("", "github.com/a/b", "file//bad", "not a url at all").forEach {
            assertFalse("geçersiz olmalı: $it", GitCommandCenter.validRemoteUrl(it))
        }
    }

    @Test
    fun journal_keeps_last_n_and_drops_blanks() {
        val lines = (1..70).map { "git komut $it" } + listOf("", "   ")
        val trimmed = GitCommandCenter.trimJournal(lines, 50)
        assertEquals(50, trimmed.size)
        assertEquals("git komut 21", trimmed.first())
        assertEquals("git komut 70", trimmed.last())
        assertTrue(GitCommandCenter.trimJournal(emptyList()).isEmpty())
    }

    @Test
    fun short_title_and_checkout_block() {
        assertEquals("fix: ilk satır", GitCommandCenter.shortTitle("\nfix: ilk satır\n\ndetay"))
        assertEquals(60, GitCommandCenter.shortTitle("x".repeat(100)).length)
        assertTrue(GitCommandCenter.checkoutBlocked(3, force = false))
        assertFalse(GitCommandCenter.checkoutBlocked(3, force = true))
        assertFalse(GitCommandCenter.checkoutBlocked(0, force = false))
    }
}
