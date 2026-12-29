package com.openminis.app.ciseat

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [T-ci-event-loop] Döngü durumu: kalıcılık, dal bağımsızlığı, olay tetikleme. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CiLoopStoreTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        CiLoopStore.resetForTest()
        context.getSharedPreferences("minis_ci_loop", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() = setUp()

    @Test
    fun red_run_marks_branch_fixing_and_green_closes_it() {
        val a1 = CiLoopStore.onRunObserved(context, "feat/a", 10L, "s1", ok = false, logTail = "x")
        assertTrue(a1.single() is CiAction.DispatchFix)
        assertEquals(LoopPhase.FIXING, CiLoopStore.loops.value["feat/a"]!!.phase)
        val a2 = CiLoopStore.onRunObserved(context, "feat/a", 11L, "s2", ok = true)
        assertTrue(a2.single() is CiAction.Close)
        assertEquals(LoopPhase.DONE, CiLoopStore.loops.value["feat/a"]!!.phase)
    }

    @Test
    fun two_branches_do_not_interfere() {
        CiLoopStore.onRunObserved(context, "feat/a", 1L, "a", ok = false, logTail = "a")
        CiLoopStore.onRunObserved(context, "feat/b", 2L, "b", ok = false, logTail = "b")
        assertEquals(2, CiLoopStore.activeLoops(context).size)
        CiLoopStore.onRunObserved(context, "feat/a", 3L, "a2", ok = true)
        assertEquals(listOf("feat/b"), CiLoopStore.activeLoops(context).map { it.branch })
    }

    @Test
    fun state_survives_encode_decode() {
        CiLoopStore.onRunObserved(context, "feat/z", 9L, "sha", ok = false, logTail = "z")
        val raw = CiLoopStore.encode(CiLoopStore.loops.value)
        val back = CiLoopStore.decode(raw)
        assertEquals("feat/z", back.keys.single())
        assertEquals(LoopPhase.FIXING, back["feat/z"]!!.phase)
        assertEquals(1, back["feat/z"]!!.attempts)
        assertTrue(CiLoopStore.decode("bozuk").isEmpty())
    }

    @Test
    fun agent_interrupted_retries_then_gives_up() {
        CiLoopStore.onRunObserved(context, "feat/q", 5L, "q", ok = false, logTail = "q")
        CiLoopStore.onAgentInterrupted(context, "feat/q", 5L, "süreç öldü")
        CiLoopStore.onAgentDone(context, "feat/q", 5L)
        CiLoopStore.onRunObserved(context, "feat/q", 6L, "q2", ok = false, logTail = "q")
        assertEquals(LoopPhase.FIXING, CiLoopStore.loops.value["feat/q"]!!.phase)
    }
}
