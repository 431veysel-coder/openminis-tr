package com.openminis.app.ciseat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-git-task-desk] Git görev kuyruğu saf akış testleri. */
class GitTaskFlowTest {

    private val base = GitTask(id = "t1", title = "Derlemeyi düzelt", brief = "brief", maxAttempts = 3)

    @Test
    fun startIncrementsAttempt() {
        val t = GitTaskFlow.start(base, 1000L)
        assertEquals(GitTaskStatus.RUNNING, t.status)
        assertEquals(1, t.attempt)
        assertEquals(1000L, t.updatedAtMs)
    }

    @Test
    fun failureRequeuesWhileAttemptsRemain() {
        val first = GitTaskFlow.start(base, 1L)
        val retry = GitTaskFlow.onFailure(first, "timeout", 2L)
        assertEquals(GitTaskStatus.QUEUED, retry.status)
        assertEquals("timeout", retry.lastError)
    }

    @Test
    fun failureBecomesTerminalAfterMaxAttempts() {
        var t = base
        repeat(3) { t = GitTaskFlow.onFailure(GitTaskFlow.start(t, 1L), "err", 2L) }
        assertEquals(GitTaskStatus.FAILED, t.status)
        assertEquals(3, t.attempt)
    }

    @Test
    fun successStoresResult() {
        val t = GitTaskFlow.onSuccess(GitTaskFlow.start(base, 1L), "düzeltme önerisi", 5L)
        assertEquals(GitTaskStatus.DONE, t.status)
        assertEquals("düzeltme önerisi", t.result)
        assertNull(t.lastError)
    }

    @Test
    fun needsFixRespectsAttemptCap() {
        val t = GitTaskFlow.start(base, 1L)
        val fix = GitTaskFlow.needsFix(t, "log tail", 9L)
        assertEquals(GitTaskStatus.NEEDS_FIX, fix!!.status)
        val capped = base.copy(attempt = 3)
        assertNull(GitTaskFlow.needsFix(capped, "log", 9L))
    }

    @Test
    fun codecRoundTrip() {
        val t = base.copy(files = listOf("a.kt", "b.kt"), branch = "main", lastError = "x")
        val decoded = GitTaskCodec.decode(GitTaskCodec.encode(listOf(t)))
        assertEquals(listOf(t), decoded)
        assertTrue(GitTaskCodec.decode("bad").isEmpty())
    }
}
