package com.openminis.app.ui.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Locks the raw-git-stderr → action kind classifier: the panel's notice bar
 * must never show a bare `fatal:` line or a watchdog `Killed` line when the
 * failure has a known human explanation.
 */
class GitPanelErrorTextTest {

    @Test
    fun `auth failures map to AUTH before permission`() {
        assertEquals(
            GitErrorKind.AUTH,
            GitErrorText.classify("fatal: could not read Username for 'https://github.com': terminal prompts disabled"),
        )
        assertEquals(
            GitErrorKind.AUTH,
            GitErrorText.classify("git@github.com: Permission denied (publickey)."),
        )
        assertEquals(GitErrorKind.AUTH, GitErrorText.classify("remote: Invalid username or password."))
    }

    @Test
    fun `network failures map to NETWORK`() {
        assertEquals(
            GitErrorKind.NETWORK,
            GitErrorText.classify("fatal: unable to access 'https://github.com/x/y.git/': Could not resolve host: github.com"),
        )
        assertEquals(GitErrorKind.NETWORK, GitErrorText.classify("ssh: connect to host github.com port 22: Connection timed out"))
    }

    @Test
    fun `push rejection maps to NON_FAST_FORWARD not conflict`() {
        assertEquals(
            GitErrorKind.NON_FAST_FORWARD,
            GitErrorText.classify("! [rejected] main -> main (non-fast-forward)\nerror: failed to push some refs"),
        )
        assertEquals(
            GitErrorKind.NON_FAST_FORWARD,
            GitErrorText.classify("! [rejected] main -> main (fetch first)"),
        )
    }

    @Test
    fun `missing upstream is its own kind`() {
        assertEquals(
            GitErrorKind.NO_UPSTREAM,
            GitErrorText.classify("fatal: The current branch feature/x has no upstream branch."),
        )
        assertEquals(GitErrorKind.NO_UPSTREAM, GitErrorText.classify("There is no tracking information for the current branch."))
    }

    @Test
    fun `dirty worktree refusals map to CONFLICT`() {
        assertEquals(
            GitErrorKind.CONFLICT,
            GitErrorText.classify("error: Your local changes to the following files would be overwritten by checkout:\n\ta.txt"),
        )
        assertEquals(GitErrorKind.CONFLICT, GitErrorText.classify("error: CONFLICT (content): Merge conflict in a.txt"))
    }

    @Test
    fun `nothing to commit and empty message are distinguished`() {
        assertEquals(GitErrorKind.NOTHING_TO_COMMIT, GitErrorText.classify("nothing to commit, working tree clean"))
        assertEquals(GitErrorKind.NOTHING_TO_COMMIT, GitErrorText.classify("No local changes to save"))
        assertEquals(GitErrorKind.EMPTY_MESSAGE, GitErrorText.classify("Aborting commit due to empty commit message."))
    }

    @Test
    fun `environment failures map to disk, permission, lock and not-repo`() {
        assertEquals(GitErrorKind.DISK_FULL, GitErrorText.classify("fatal: write error: No space left on device"))
        assertEquals(GitErrorKind.PERMISSION, GitErrorText.classify("error: unable to write new index file: Permission denied"))
        assertEquals(GitErrorKind.LOCKED, GitErrorText.classify("fatal: Unable to create '/repo/.git/index.lock': File exists."))
        assertEquals(GitErrorKind.NOT_REPO, GitErrorText.classify("fatal: not a git repository (or any of the parent directories): .git"))
    }

    @Test
    fun `unknown text is not classified and falls back to cleaned raw`() {
        assertNull(GitErrorText.classify("some brand new failure"))
        assertNull(GitErrorText.classify(""))
        assertNull(GitErrorText.classify(null))
        assertEquals("fatal: something odd", GitErrorText.clean("fatal: something odd"))
    }

    @Test
    fun `clean strips shell watchdog noise and caps length`() {
        val noisy = "Killed\n/bin/bash: line 42: 123 Killed\nfatal: something odd\n( sleep 600; kill -TERM -$$ )"
        assertEquals("fatal: something odd", GitErrorText.clean(noisy))
        val long = "x".repeat(400)
        val cleaned = GitErrorText.clean(long)!!
        assertEquals(GitErrorText.clean(long)!!.length, cleaned.length)
        assertTrue(cleaned.endsWith("…"))
        assertEquals(241, cleaned.length)
    }

    @Test
    fun `success words are not mangled`() {
        assertNull(GitErrorText.classify("pushed"))
        assertEquals("pushed", GitErrorText.clean("pushed"))
    }
}
