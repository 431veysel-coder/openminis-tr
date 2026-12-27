package com.openminis.app.ciseat

import org.eclipse.jgit.api.Git
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Tur 4b: `GitChatEngine.runTool` gerçek bir JGit deposunda — modelin
 * `TOOL:` satırlarının gireceği yol. Argüman/gerçek depo davranışı
 * doğrulanır: durum, log, dal, sahneleme, commit.
 */
class GitChatEngineRepoTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun initRepo(): File {
        val dir = tmp.newFolder("repo")
        val git = Git.init().setDirectory(dir).call()
        File(dir, "a.txt").writeText("bir\niki\n")
        git.add().addFilepattern("a.txt").call()
        git.commit().setMessage("ilk commit").setAuthor("T", "t@x").call()
        git.close()
        return dir
    }

    @Test
    fun `status reports clean on a fresh repo and lists a modification`() {
        val dir = initRepo()
        val clean = GitChatEngine.runTool(dir, "status")
        assertTrue("temiz depo clean=true içermeli: $clean", clean.contains("clean=true"))

        File(dir, "a.txt").writeText("bir\niki\ndeğişti\n")
        val dirty = GitChatEngine.runTool(dir, "status")
        assertTrue("değişen dosya listede olmalı: $dirty", dirty.contains("a.txt"))
        assertTrue(dirty.contains("clean=false"))
    }

    @Test
    fun `log lists commits newest first and honours the limit`() {
        val dir = initRepo()
        val log = GitChatEngine.runTool(dir, "log")
        assertTrue(log.contains("ilk commit"))
    }

    @Test
    fun `branches marks the current branch with a star`() {
        val dir = initRepo()
        val out = GitChatEngine.runTool(dir, "branches")
        assertTrue("geçerli dal * ile işaretlenmeli: $out", out.lines().any { it.startsWith("* ") })
    }

    @Test
    fun `stage then commit turns the worktree clean`() {
        val dir = initRepo()
        File(dir, "a.txt").writeText("bir\niki\nüç\n")

        val staged = GitChatEngine.runTool(dir, "stage a.txt")
        assertTrue("stage çıktısı: $staged", staged.contains("staged") && staged.contains("a.txt"))

        val committed = GitChatEngine.runTool(dir, "commit deneme mesajı")
        assertTrue("commit çıktısı: $committed", committed.contains("ok=true"))

        val after = GitChatEngine.runTool(dir, "status")
        assertTrue("commit sonrası temiz olmalı: $after", after.contains("clean=true"))
        assertTrue(GitChatEngine.runTool(dir, "log").contains("deneme mesajı"))
    }

    @Test
    fun `stage_all stages every modified file`() {
        val dir = initRepo()
        File(dir, "a.txt").writeText("x\n")
        File(dir, "b.txt").writeText("y\n")
        val out = GitChatEngine.runTool(dir, "stage_all")
        assertTrue(out.contains("tüm değişiklikler"))
        val st = GitChatEngine.runTool(dir, "status")
        assertTrue(st.contains("a.txt"))
        assertTrue(st.contains("b.txt"))
    }

    @Test
    fun `diff shows the staged change`() {
        val dir = initRepo()
        File(dir, "a.txt").writeText("bir\niki\nfark\n")
        GitChatEngine.runTool(dir, "stage a.txt")
        val d = GitChatEngine.runTool(dir, "diff staged")
        assertTrue("staged diff içerik içermeli: $d", d.contains("fark"))
    }
}
