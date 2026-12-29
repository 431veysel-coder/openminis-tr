package com.openminis.app.ciseat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-ci-event-loop] Olaya dayalı döngü: tekrar yok, kesintide yeniden dene, çoklu dal. */
class CiEventLoopTest {

    private fun fail(branch: String, runId: Long, sha: String = "a1") =
        CiSignal.RunObserved(branch = branch, runId = runId, sha = sha, ok = false)

    private fun ok(branch: String, runId: Long, sha: String = "a1") =
        CiSignal.RunObserved(branch = branch, runId = runId, sha = sha, ok = true)

    @Test
    fun failed_run_dispatches_fix_once() {
        val (s1, a1) = CiEventLoop.reduce(emptyMap(), fail("feat/x", 100))
        assertEquals(listOf(CiAction.DispatchFix("feat/x", 100, 1)), a1)
        assertEquals(LoopPhase.FIXING, s1["feat/x"]!!.phase)
        // aynı koşu yeniden gözlenirse: yeni iş YOK (dedupe)
        val (_, a2) = CiEventLoop.reduce(s1, fail("feat/x", 100))
        assertTrue(a2.isEmpty())
    }

    @Test
    fun green_run_closes_the_loop() {
        val (s1, _) = CiEventLoop.reduce(emptyMap(), fail("feat/x", 100))
        val (s2, a2) = CiEventLoop.reduce(s1, ok("feat/x", 101, "b2"))
        assertEquals(listOf(CiAction.Close("feat/x", 101)), a2)
        assertEquals(LoopPhase.DONE, s2["feat/x"]!!.phase)
        assertEquals(0, s2["feat/x"]!!.attempts)
    }

    @Test
    fun interrupted_agent_is_retried_until_max_attempts() {
        var state: Map<String, BranchLoop> = emptyMap()
        var actions: List<CiAction> = emptyList()
        var sig: CiSignal = fail("feat/x", 100)
        state = CiEventLoop.reduce(state, sig).first
        repeat(3) {
            val r = CiEventLoop.reduce(state, CiSignal.AgentInterrupted("feat/x", 100, "süreç öldü"))
            state = r.first
            actions = r.second
        }
        assertEquals(LoopPhase.GAVE_UP, state["feat/x"]!!.phase)
        assertTrue(actions.single() is CiAction.GiveUp)
    }

    @Test
    fun agent_done_waits_for_next_observation_then_failure_reuses_loop() {
        var state = CiEventLoop.reduce(emptyMap(), fail("feat/x", 100)).first
        val (s2, a2) = CiEventLoop.reduce(state, CiSignal.AgentDone("feat/x", 100))
        assertTrue(a2.isEmpty())
        assertEquals(LoopPhase.WAITING, s2["feat/x"]!!.phase)
        // yeni kırmızı koşu (farklı runId) → ikinci deneme
        val (s3, a3) = CiEventLoop.reduce(s2, fail("feat/x", 102, "c3"))
        assertEquals(listOf(CiAction.DispatchFix("feat/x", 102, 2)), a3)
        assertEquals(2, s3["feat/x"]!!.attempts)
    }

    @Test
    fun branches_are_independent() {
        var state = CiEventLoop.reduce(emptyMap(), fail("feat/a", 1, "a1")).first
        val (s2, a2) = CiEventLoop.reduce(state, fail("feat/b", 2, "b1"))
        state = s2
        assertEquals(listOf(CiAction.DispatchFix("feat/b", 2, 1)), a2)
        assertEquals(LoopPhase.FIXING, state["feat/a"]!!.phase)
        assertEquals(LoopPhase.FIXING, state["feat/b"]!!.phase)
        // a kapanır, b açık kalır
        val (s3, _) = CiEventLoop.reduce(state, ok("feat/a", 3, "a2"))
        assertEquals(listOf("feat/b"), CiEventLoop.activeBranches(s3).map { it.branch })
    }

    @Test
    fun new_sha_keeps_counting_until_green_closes_the_loop() {
        var state = CiEventLoop.reduce(emptyMap(), fail("feat/x", 1, "s1")).first
        state = CiEventLoop.reduce(state, CiSignal.AgentDone("feat/x", 1)).first
        val (s2, a2) = CiEventLoop.reduce(state, fail("feat/x", 2, "s2"))
        assertEquals(CiAction.DispatchFix("feat/x", 2, 2), a2.single())
        assertEquals(2, s2["feat/x"]!!.attempts)
        val (s3, _) = CiEventLoop.reduce(s2, ok("feat/x", 3, "s3"))
        assertEquals(0, s3["feat/x"]!!.attempts)
    }
}
