package com.openminis.app.sandbox

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Tur 2 P1: tmux lane'lerinin yaşam döngüsü ve oturum kimliği çözümü.
 * Saf bellek içi — Android bağımlılığı yok.
 */
class TerminalLanesTest {

    @Before
    fun setUp() = TerminalLanes.resetForTest()

    @After
    fun tearDown() = TerminalLanes.resetForTest()

    @Test
    fun `lane session id round-trips owner and lane id`() {
        val sid = TerminalLanes.laneSessionId("sess-42", "l01")
        assertTrue(TerminalLanes.isLaneSession(sid))
        assertEquals("sess-42", TerminalLanes.ownerOf(sid))
        assertEquals("l01", TerminalLanes.laneIdOf(sid))
    }

    @Test
    fun `non lane session ids are ignored`() {
        assertFalse(TerminalLanes.isLaneSession("chat-123"))
        assertNull(TerminalLanes.ownerOf("chat-123"))
        assertNull(TerminalLanes.laneIdOf("subagent:owner:not-a-lane"))
    }

    @Test
    fun `create assigns unique ids and lists per owner`() {
        val a = TerminalLanes.create("owner-a", "build")
        val b = TerminalLanes.create("owner-a")
        val c = TerminalLanes.create("owner-b", "other")
        assertNotNull(a); assertNotNull(b); assertNotNull(c)
        assertTrue(a!!.id != b!!.id)
        assertEquals(listOf(a.id, b.id), TerminalLanes.list("owner-a").map { it.id })
        assertEquals(1, TerminalLanes.list("owner-b").size)
        assertEquals(3, TerminalLanes.list().size)
        assertEquals("build", a.label)
        assertEquals("terminal ${b.id}", b.label)
    }

    @Test
    fun `rename and close respect ownership`() {
        val lane = TerminalLanes.create("owner-a", "x")!!
        assertFalse(TerminalLanes.rename("owner-b", lane.id, "hijack"))
        assertTrue(TerminalLanes.rename("owner-a", lane.id, "yeni ad"))
        assertEquals("yeni ad", TerminalLanes.list("owner-a").single().label)
        assertFalse(TerminalLanes.close("owner-b", lane.id))
        assertTrue(TerminalLanes.close("owner-a", lane.id))
        assertTrue(TerminalLanes.list("owner-a").isEmpty())
    }

    @Test
    fun `lane cap is enforced`() {
        var created = 0
        repeat(40) { if (TerminalLanes.create("owner-a", "n$it") != null) created++ }
        assertEquals(12, created)
        assertNull(TerminalLanes.create("owner-a", "overflow"))
    }
}
