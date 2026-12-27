package com.openminis.app.gitprep

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-git-prep-status] Git hazırlık kapısı ve kodlayıcı testleri. */
class GitPrepGateTest {

    @Test
    fun gateBlocksWhenAnyFileNotReady() {
        val items = listOf(
            GitPrepItem("a.kt", GitPrepStatus.READY),
            GitPrepItem("b.kt", GitPrepStatus.IN_PROGRESS),
        )
        val v = GitPrepGate.check(listOf("a.kt", "b.kt"), items)
        assertFalse(v.canStart)
        assertEquals(listOf("b.kt"), v.blocking.map { it.path })
        assertTrue(v.reason.contains("b.kt"))
    }

    @Test
    fun gateBlocksUnlistedPath() {
        val v = GitPrepGate.check(listOf("a.kt"), emptyList())
        assertFalse(v.canStart)
        assertEquals(GitPrepStatus.BLOCKED, v.blocking.single().status)
    }

    @Test
    fun gateAllowsWhenAllReadyOrEmpty() {
        val items = listOf(GitPrepItem("a.kt", GitPrepStatus.READY))
        assertTrue(GitPrepGate.check(listOf("a.kt"), items).canStart)
        assertTrue(GitPrepGate.check(emptyList(), items).canStart)
    }

    @Test
    fun readyPathsFiltersOutNonReady() {
        val items = listOf(
            GitPrepItem("a.kt", GitPrepStatus.READY),
            GitPrepItem("b.kt", GitPrepStatus.WONT_DO),
            GitPrepItem("c.kt", GitPrepStatus.READY),
        )
        assertEquals(listOf("a.kt", "c.kt"), GitPrepGate.readyPaths(listOf("a.kt", "b.kt", "c.kt"), items))
    }

    @Test
    fun parseAcceptsNameAndLabel() {
        assertEquals(GitPrepStatus.READY, GitPrepStatus.parse("ready"))
        assertEquals(GitPrepStatus.IN_PROGRESS, GitPrepStatus.parse("Hazırlanıyor"))
        assertEquals(GitPrepStatus.WONT_DO, GitPrepStatus.parse("WONT_DO"))
        assertNull(GitPrepStatus.parse("nope"))
    }

    @Test
    fun codecRoundTrip() {
        val list = listOf(GitPrepItem("a.kt", GitPrepStatus.READY, "not", 42L))
        assertEquals(list, GitPrepCodec.decode(GitPrepCodec.encode(list)))
        assertTrue(GitPrepCodec.decode("bad").isEmpty())
        assertNotNull(GitPrepCodec.decode("""[{"path":"a","status":"READY"}]""").single())
    }
}
