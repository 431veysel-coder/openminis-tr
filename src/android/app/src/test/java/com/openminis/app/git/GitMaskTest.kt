package com.openminis.app.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-git-panel-hardening] Remote URL kimlik bilgisi maskeleme ve görüntü biçimi.
 * Saf fonksiyonlar — Android'siz test.
 */
class GitMaskTest {

    @Test
    fun `display form strips scheme user and dot-git`() {
        assertEquals("github.com/o/r", GitMask.displayRemote("https://github.com/o/r.git"))
        assertEquals("github.com/o/r", GitMask.displayRemote("https://user:ghp_secret@github.com/o/r.git"))
        assertEquals("github.com/o/r", GitMask.displayRemote("git@github.com:o/r.git"))
        assertEquals("github.com/o/r", GitMask.displayRemote("ssh://git@github.com/o/r"))
        assertNull(GitMask.displayRemote(null))
        assertNull(GitMask.displayRemote("  "))
    }

    @Test
    fun `display never leaks credentials`() {
        val shown = GitMask.displayRemote("https://user:ghp_abcdef123456@github.com/o/r.git")
        assertFalse(shown!!.contains("ghp_"))
        assertFalse(shown.contains("user"))
    }

    @Test
    fun `hasCredentials detects userinfo only for scheme urls`() {
        assertTrue(GitMask.hasCredentials("https://user:token@github.com/o/r.git"))
        assertTrue(GitMask.hasCredentials("https://ghp_xxx@github.com/o/r.git"))
        assertFalse(GitMask.hasCredentials("https://github.com/o/r.git"))
        assertFalse(GitMask.hasCredentials("git@github.com:o/r.git"))
        assertFalse(GitMask.hasCredentials(null))
        assertFalse(GitMask.hasCredentials(""))
    }

    @Test
    fun `maskRemoteUrl replaces userinfo with a star marker`() {
        assertEquals(
            "https://***@github.com/o/r.git",
            GitMask.maskRemoteUrl("https://user:ghp_secret@github.com/o/r.git"),
        )
        assertEquals(
            "https://***@github.com/o/r.git",
            GitMask.maskRemoteUrl("https://token@github.com/o/r.git"),
        )
        assertEquals(
            "https://github.com/o/r.git",
            GitMask.maskRemoteUrl("https://github.com/o/r.git"),
        )
        assertEquals("git@github.com:o/r.git", GitMask.maskRemoteUrl("git@github.com:o/r.git"))
        assertNull(GitMask.maskRemoteUrl(null))
    }

    @Test
    fun `maskRemoteUrl keeps path and query intact`() {
        assertEquals(
            "https://***@host.example:8443/team/repo.git?x=1",
            GitMask.maskRemoteUrl("https://u:p@host.example:8443/team/repo.git?x=1"),
        )
    }
}
