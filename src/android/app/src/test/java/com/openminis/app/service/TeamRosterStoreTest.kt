package com.openminis.app.service

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TeamRosterStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun setUp() {
        TeamRosterStore.resetForTest()
        TeamRosterStore.setFilesDirForTest(tmp.root)
    }

    @After
    fun tearDown() {
        TeamRosterStore.resetForTest()
    }

    private fun member(id: String, sid: String, title: String) =
        SubAgentActivityTracker.Member(
            id = id,
            parentSessionId = sid,
            parentToolId = "tool-1",
            title = title,
            role = "Android Mühendisi",
            model = "gemini-3.6-flash",
            lastStep = "Dosya yazılıyor",
            startedAt = 1_000L,
        )

    @Test
    fun record_keepsMemberWhileTrackerWouldDropIt() {
        val sid = "s1"
        TeamRosterStore.record(member("m1", sid, "Bildirim ekranı"))
        assertEquals(1, TeamRosterStore.entries(sid).size)
        assertEquals("running", TeamRosterStore.entries(sid).first().status)
        assertNotNull(TeamRosterStore.entries(sid).first().startedAt.takeIf { it > 0 })
    }

    @Test
    fun end_marksDoneAndSurvivesReloadFromDisk() {
        val sid = "s2"
        TeamRosterStore.record(member("m2", sid, "API sözleşmesi"))
        TeamRosterStore.end("m2", "done")
        TeamRosterStore.flushForTest()

        TeamRosterStore.resetForTest()
        val reloaded = TeamRosterStore.loadNowForTest(sid)
        assertEquals(1, reloaded.size)
        assertEquals("done", reloaded.first().status)
        assertTrue(reloaded.first().endedAt > 0L)
        assertEquals("API sözleşmesi", reloaded.first().title)
        assertEquals("Android Mühendisi", reloaded.first().role)
    }

    @Test
    fun end_keepsStoppedWhenFailureArrivesAfterStop() {
        val sid = "s3"
        TeamRosterStore.record(member("m3", sid, "Görev"))
        TeamRosterStore.end("m3", "stopped")
        TeamRosterStore.end("m3", "failed")
        assertEquals("stopped", TeamRosterStore.entries(sid).first().status)
    }

    @Test
    fun toMember_mapsArchivedEntryForPanel() {
        val sid = "s4"
        TeamRosterStore.record(member("m4", sid, "Tasarım"))
        TeamRosterStore.end("m4", "stopped")
        val m = TeamRosterStore.entries(sid).first().toMember()
        assertEquals("m4", m.id)
        assertEquals("stopped", m.error)
        assertEquals(1_000L, m.startedAt)
    }

    @Test
    fun record_boundsStepsPerMember() {
        val sid = "s5"
        val steps = (1..80).map {
            SubAgentActivityTracker.Step(id = "s$it", kind = "tool", title = "t$it", toolName = "shell_execute")
        }
        TeamRosterStore.record(member("m5", sid, "Uzun iş").copy(steps = steps))
        assertEquals(60, TeamRosterStore.entries(sid).first().steps.size)
    }
}
