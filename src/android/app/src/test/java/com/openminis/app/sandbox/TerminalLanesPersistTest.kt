package com.openminis.app.sandbox

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * [T-tmux-lanes-persist] Lane'ler süreç ölümünden sonra diskten geri yüklenir:
 * metadata + koşu geçmişi `filesDir/terminal_lanes.json` içindedir.
 * Restore edilen koşularda `running` false olmalı (süreç ölmüşse koşu bitmiştir).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TerminalLanesPersistTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TerminalLanes.resetForTest()
        File(context.filesDir, "terminal_lanes.json").delete()
    }

    @After
    fun tearDown() {
        TerminalLanes.resetForTest()
        File(context.filesDir, "terminal_lanes.json").delete()
    }

    @Test
    fun `lanes survive a process restart`() {
        TerminalLanes.attach(context)
        val lane = TerminalLanes.create("owner-a", "derleme")!!
        TerminalLanes.rename("owner-a", lane.id, "derleme-2")

        // süreç yeniden başladı
        TerminalLanes.resetForTest()
        TerminalLanes.attach(context)

        val restored = TerminalLanes.list("owner-a")
        assertEquals(1, restored.size)
        assertEquals(lane.id, restored.single().id)
        assertEquals("derleme-2", restored.single().label)
    }

    @Test
    fun `closed lanes stay closed after restart`() {
        TerminalLanes.attach(context)
        val lane = TerminalLanes.create("owner-a", "x")!!
        TerminalLanes.close("owner-a", lane.id)

        TerminalLanes.resetForTest()
        TerminalLanes.attach(context)
        assertTrue(TerminalLanes.list("owner-a").isEmpty())
    }

    @Test
    fun `codec round-trips runs and marks running runs finished`() {
        TerminalLanes.attach(context)
        val lane = TerminalLanes.create("owner-a", "run")!!
        val withRun = lane.copy(
            runs = listOf(
                TerminalLanes.LaneRun(id = 1, command = "echo hi", startedAtMs = 100L, finishedAtMs = 120L, exitCode = 0, outputTail = "hi", running = false),
                TerminalLanes.LaneRun(id = 2, command = "sleep 99", startedAtMs = 200L, running = true),
            ),
        )
        val json = TerminalLanes.encodeLanes(listOf(withRun))
        val decoded = TerminalLanes.decodeLanes(json)
        assertEquals(1, decoded.size)
        val runs = decoded.single().runs
        assertEquals(2, runs.size)
        assertEquals("echo hi", runs[0].command)
        assertEquals(0, runs[0].exitCode)
        assertEquals("hi", runs[0].outputTail)
        assertFalse(runs[0].running)
        // süreç ölmüş sayılır → running false, exitCode null
        assertFalse(runs[1].running)
        assertEquals(null, runs[1].exitCode)
        assertEquals("sleep 99", runs[1].command)
    }

    @Test
    fun `corrupt persistence file never crashes attach and falls back to empty`() {
        File(context.filesDir, "terminal_lanes.json").writeText("{not json")
        TerminalLanes.attach(context)
        assertTrue(TerminalLanes.list().isEmpty())
        // sonrasında yeni lane açılabilir
        val lane = TerminalLanes.create("owner-a", "y")
        assertTrue(lane != null)
    }
}
