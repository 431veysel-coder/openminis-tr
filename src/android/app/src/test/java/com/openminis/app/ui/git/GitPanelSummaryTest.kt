package com.openminis.app.ui.git

import com.openminis.app.git.GitCli.GitBranchRef
import com.openminis.app.git.GitCli.GitCommit
import com.openminis.app.git.GitCli.GitFileEntry
import com.openminis.app.git.GitCli.GitRepoInfo
import com.openminis.app.git.GitCli.GitStashEntry
import com.openminis.app.git.GitCli.GitStatus
import com.openminis.app.git.GitCli.NumStat
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Locks the clipboard JSON export shape the panel copies. */
class GitPanelSummaryTest {

    private fun sampleState(): GitPanelState {
        val entries = listOf(
            GitFileEntry("a.txt", "a.txt", 'M', staged = true),
            GitFileEntry("b.txt", "b.txt", 'M', staged = false),
            GitFileEntry("new.txt", "new.txt", '?', staged = false, untracked = true),
            GitFileEntry("c.txt", "c.txt", 'R', staged = true, origPath = "old/c.txt"),
        )
        val log = listOf(
            GitCommit(
                hash = "f".repeat(40),
                shortHash = "fffffff",
                author = "Ada",
                epochSeconds = 1700000000L,
                subject = "initial",
                parents = listOf("e".repeat(40)),
                refs = listOf("HEAD -> main", "origin/main"),
            ),
        )
        return GitPanelState(
            loading = false,
            repo = GitRepoInfo(isRepo = true, root = "/repo/openminis-tr", branch = "main"),
            status = GitStatus(ahead = 2, behind = 1, upstream = "origin/main", entries = entries),
            log = log,
            lastCommit = log.first(),
            remote = "https://github.com/x/y.git",
            branches = listOf(
                GitBranchRef("main", isCurrent = true, lastSubject = "initial", upstream = "origin/main"),
                GitBranchRef("origin/main", isCurrent = false, lastSubject = "initial", isRemote = true),
            ),
            stashes = listOf(GitStashEntry(0, "WIP on main")),
            stagedNumstat = mapOf("a.txt" to NumStat(added = 3, deleted = 1)),
            unstagedNumstat = mapOf("b.txt" to NumStat(added = 0, deleted = 2)),
        )
    }

    @Test
    fun `summary carries repo identity and sync numbers`() {
        val json = JSONObject(GitPanelSummary.build(sampleState()))
        val repo = json.getJSONObject("repo")
        assertTrue(repo.getBoolean("isRepo"))
        assertEquals("openminis-tr", repo.getString("name"))
        assertEquals("/repo/openminis-tr", repo.getString("path"))
        assertEquals("main", repo.getString("branch"))
        assertEquals("origin/main", repo.getString("upstream"))
        assertEquals(2, repo.getInt("ahead"))
        assertEquals(1, repo.getInt("behind"))
        assertFalse(repo.getBoolean("shallow"))
        assertFalse(repo.getBoolean("detached"))
    }

    @Test
    fun `changes are grouped and keep rename and numstat`() {
        val changes = JSONObject(GitPanelSummary.build(sampleState())).getJSONObject("changes")
        assertEquals(2, changes.getJSONArray("staged").length())
        assertEquals(1, changes.getJSONArray("changes").length())
        assertEquals(1, changes.getJSONArray("untracked").length())
        assertEquals(1, changes.getJSONArray("stashes").length())
        val staged = changes.getJSONArray("staged")
        var sawRename = false
        for (i in 0 until staged.length()) {
            val o = staged.getJSONObject(i)
            if (o.getString("path") == "c.txt") {
                assertEquals("old/c.txt", o.getString("renameFrom"))
                assertEquals("R", o.getString("code"))
                sawRename = true
            }
            if (o.getString("path") == "a.txt") {
                assertEquals(3, o.getInt("added"))
                assertEquals(1, o.getInt("deleted"))
            }
        }
        assertTrue(sawRename)
        val untracked = changes.getJSONArray("untracked").getJSONObject(0)
        assertEquals("new.txt", untracked.getString("path"))
        assertTrue(untracked.getBoolean("untracked"))
        val totals = changes.getJSONObject("totals")
        assertEquals(4, totals.getInt("files"))
        assertEquals(3, totals.getInt("added"))
        assertEquals(3, totals.getInt("deleted"))
    }

    @Test
    fun `commit window is capped and marks truncation`() {
        val commits = (0..80).map { i ->
            GitCommit("${i}x", "$i", "a", i.toLong(), "s$i")
        }
        val state = sampleState().copy(log = commits)
        val json = JSONObject(GitPanelSummary.build(state))
        assertEquals(GitPanelSummary.MAX_COMMITS, json.getJSONArray("commits").length())
        assertTrue(json.getBoolean("commitWindowTruncated"))
        val first = json.getJSONArray("commits").getJSONObject(0)
        assertEquals("0x", first.getString("hash"))
        assertEquals(0, first.getJSONArray("parents").length())
    }

    @Test
    fun `non-repo state still produces valid json`() {
        val json = JSONObject(GitPanelSummary.build(GitPanelState(loading = false, repo = GitRepoInfo(isRepo = false, error = "no repo"))))
        assertFalse(json.getJSONObject("repo").getBoolean("isRepo"))
        assertEquals("no repo", json.getJSONObject("repo").getString("error"))
        assertEquals(0, json.getJSONArray("commits").length())
        assertEquals(0, json.getJSONObject("changes").getJSONArray("staged").length())
    }
}
