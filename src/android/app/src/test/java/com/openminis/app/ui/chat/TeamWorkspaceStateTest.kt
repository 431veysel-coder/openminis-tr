package com.openminis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-team-workspace] Saf durum mantığı: sıralama, rozet, özet, seçim, filtre. */
class TeamWorkspaceStateTest {

    private fun agent(
        id: String,
        status: String = "idle",
        queued: Int = 0,
        running: Int = 0,
        error: String = "",
        model: String = "gpt-5.2",
        lastActive: Long = 0L,
    ) = TeamAgentRow(id, id.uppercase(), model, status, error, queued, running, lastActive)

    @Test
    fun badge_prefers_error_then_working_then_queue() {
        assertEquals(TeamBadge.ERROR, agent("a", status = "idle", error = "patladı").badge())
        assertEquals(TeamBadge.WORKING, agent("a", running = 1).badge())
        assertEquals(TeamBadge.QUEUED, agent("a", queued = 2).badge())
        assertEquals(TeamBadge.PAUSED, agent("a", status = "paused").badge())
        assertEquals(TeamBadge.IDLE, agent("a", status = "weird").badge())
    }

    @Test
    fun sort_puts_working_first_and_recent_first() {
        val rows = listOf(
            agent("idle1", lastActive = 10),
            agent("work", running = 1, lastActive = 1),
            agent("idle2", lastActive = 20),
            agent("err", error = "x"),
        )
        val sorted = sortTeamAgents(rows).map { it.id }
        assertEquals("work", sorted.first())
        assertEquals("err", sorted[1])
        assertEquals(listOf("idle2", "idle1"), sorted.takeLast(2))
    }

    @Test
    fun upsert_replaces_or_appends() {
        val a = agent("a")
        val one = upsertTeamAgent(listOf(a), a.copy(queuedTasks = 3))
        assertEquals(3, one.single().queuedTasks)
        val two = upsertTeamAgent(one, agent("b"))
        assertEquals(2, two.size)
    }

    @Test
    fun summary_counts_by_badge() {
        val rows = listOf(
            agent("w", running = 1),
            agent("q", queued = 1),
            agent("e", error = "boom"),
            agent("i"),
            agent("p", status = "paused"),
        )
        val s = summarizeTeam(rows)
        assertEquals(5, s.total)
        assertEquals(1, s.working)
        assertEquals(1, s.queued)
        assertEquals(1, s.errors)
        assertEquals(2, s.idle)
    }

    @Test
    fun filter_by_query_badge_and_model() {
        val rows = listOf(
            agent("a", running = 1, model = "claude-sonnet-5"),
            agent("b", status = "idle", model = "gpt-5.2"),
        )
        assertEquals(listOf("a"), filterTeamAgents(rows, query = "CLAUDE").map { it.id })
        assertEquals(listOf("a"), filterTeamAgents(rows, badge = TeamBadge.WORKING).map { it.id })
        assertEquals(2, filterTeamAgents(rows).size)
    }

    @Test
    fun pick_agent_prefers_least_loaded_and_skips_errors() {
        val rows = listOf(
            agent("err", error = "x"),
            agent("busy", running = 2),
            agent("free", queued = 0),
            agent("paused", status = "paused"),
        )
        assertEquals("free", pickAgentForTask(rows)?.id)
        assertNull(pickAgentForTask(listOf(agent("e", error = "x"))))
        assertTrue(pickAgentForTask(emptyList()) == null)
    }

    @Test
    fun model_ranking_by_count() {
        val rows = listOf(
            agent("a", model = "gpt-5.2"),
            agent("b", model = "gpt-5.2"),
            agent("c", model = "claude-sonnet-5"),
            agent("d", model = ""),
        )
        assertEquals(listOf("gpt-5.2" to 2, "claude-sonnet-5" to 1), modelRanking(rows))
    }
}
