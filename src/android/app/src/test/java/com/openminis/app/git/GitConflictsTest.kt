package com.openminis.app.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-git-panel-conflict] Çakışma ayrıştırma + çözme (saf mantık, Android'siz).
 */
class GitConflictsTest {

    private val sample = """
        başlık
        <<<<<<< HEAD
        bizim satır
        =======
        onların satırı
        >>>>>>> origin/main
        son
    """.trimIndent() + "\n"

    @Test
    fun `hasConflict detects marker trio`() {
        assertTrue(GitConflicts.hasConflict(sample))
        assertFalse(GitConflicts.hasConflict("düz metin"))
        assertFalse(GitConflicts.hasConflict("<<<<<<< eksik"))
    }

    @Test
    fun `parse extracts ours and theirs blocks with line numbers`() {
        val blocks = GitConflicts.parse(sample)
        assertEquals(1, blocks.size)
        assertEquals("bizim satır", blocks[0].ours)
        assertEquals("onların satırı", blocks[0].theirs)
        assertEquals(2, blocks[0].startLine)
        assertEquals(1, GitConflicts.count(sample))
    }

    @Test
    fun `resolve ours keeps our side and drops markers`() {
        val out = GitConflicts.resolve(sample, GitConflicts.Choice.OURS)
        assertTrue(out.contains("bizim satır"))
        assertFalse(out.contains("onların satırı"))
        assertFalse(out.contains("<<<<<<<"))
        assertFalse(out.contains(">>>>>>>"))
        assertTrue(out.startsWith("başlık\n"))
        assertTrue(out.endsWith("son\n"))
    }

    @Test
    fun `resolve theirs keeps their side`() {
        val out = GitConflicts.resolve(sample, GitConflicts.Choice.THEIRS)
        assertTrue(out.contains("onların satırı"))
        assertFalse(out.contains("bizim satır"))
    }

    @Test
    fun `resolve both keeps ours first then theirs`() {
        val out = GitConflicts.resolve(sample, GitConflicts.Choice.BOTH)
        val iOurs = out.indexOf("bizim satır")
        val iTheirs = out.indexOf("onların satırı")
        assertTrue(iOurs >= 0 && iTheirs > iOurs)
    }

    @Test
    fun `multi-block and missing trailing newline are handled`() {
        val two = "<<<<<<< HEAD\na\n=======\nb\n>>>>>>> x\norta\n<<<<<<< HEAD\nc\n=======\nd\n>>>>>>> y"
        assertEquals(2, GitConflicts.count(two))
        val out = GitConflicts.resolve(two, GitConflicts.Choice.OURS)
        assertTrue(out.contains("a"))
        assertTrue(out.contains("c"))
        assertTrue(out.contains("orta"))
        assertFalse(out.contains("<<<<<<<"))
    }

    @Test
    fun `diff3 base block is skipped`() {
        val diff3 = "<<<<<<< HEAD\nbizim\n||||||| base\ntaban\n=======\nonlar\n>>>>>>> other\n"
        val blocks = GitConflicts.parse(diff3)
        assertEquals(1, blocks.size)
        assertEquals("bizim", blocks[0].ours)
        assertEquals("onlar", blocks[0].theirs)
        assertFalse(GitConflicts.resolve(diff3, GitConflicts.Choice.BOTH).contains("taban"))
    }

    @Test
    fun `conflicting paths are distinct and sorted`() {
        val entries = listOf(
            GitCli.GitFileEntry("b.kt", code = 'U', staged = true),
            GitCli.GitFileEntry("b.kt", code = 'U', staged = false),
            GitCli.GitFileEntry("a.kt", code = 'U', staged = true),
            GitCli.GitFileEntry("c.kt", code = 'M', staged = false),
        )
        assertEquals(listOf("a.kt", "b.kt"), GitConflicts.conflictingPaths(entries))
        assertTrue(GitConflicts.conflictingPaths(emptyList()).isEmpty())
    }

    @Test
    fun `no conflict markers means unchanged text`() {
        val plain = "bir\niki\n"
        assertEquals(plain, GitConflicts.resolve(plain, GitConflicts.Choice.OURS))
        assertEquals(0, GitConflicts.count(plain))
    }
}
