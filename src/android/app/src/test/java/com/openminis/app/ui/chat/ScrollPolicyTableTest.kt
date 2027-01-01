package com.openminis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-chat-scroll-single-owner] Decision table for the single scroll
 * authority (sohbet-penceresi-atolye, Faz 1.1).
 *
 * `ChatScrollPolicy` owns every "may the viewport move?" decision;
 * `ChatScrollController` only applies commands. `ChatScrollPolicyTest`
 * pins the individual transitions, this file pins the whole table: state x
 * event -> state, plus the two derived answers (`isPinned`,
 * `allowsContentScroll`) and the near-bottom follow rule that used to live
 * inline in `ChatSubAgentBar`.
 */
class ScrollPolicyTableTest {

    private fun policy() = ChatScrollPolicy()

    private fun stateName(p: ChatScrollPolicy): String = when (val m = p.current) {
        is ScrollMode.Pinned -> "Pinned"
        is ScrollMode.Reading -> "Reading"
    }

    // ── Pinned x event ─────────────────────────────────────────────────────

    @Test
    fun `pinned x dragStop at bottom stays pinned`() {
        val p = policy()
        p.onDragStop(atBottom = true, anchorKey = "user:u1", anchorOffset = 40)
        assertEquals("Pinned", stateName(p))
        assertTrue(p.allowsContentScroll())
    }

    @Test
    fun `pinned x dragStop off bottom becomes reading at the drag anchor`() {
        val p = policy()
        p.onDragStop(atBottom = false, anchorKey = "mdblock:m1:b:0", anchorOffset = 128)
        assertEquals("Reading", stateName(p))
        val m = p.current as ScrollMode.Reading
        assertEquals("mdblock:m1:b:0", m.anchorKey)
        assertEquals(128, m.anchorOffset)
        assertFalse(p.allowsContentScroll())
    }

    @Test
    fun `pinned x rearm becomes reading at the settle anchor`() {
        val p = policy()
        p.rearmIfDraggedAway("user:u2", 64)
        val m = p.current as ScrollMode.Reading
        assertEquals("user:u2", m.anchorKey)
        assertEquals(64, m.anchorOffset)
    }

    @Test
    fun `pinned x landReading becomes reading`() {
        val p = policy()
        p.landReading("user:u1", 0)
        assertEquals("Reading", stateName(p))
    }

    @Test
    fun `pinned x pin stays pinned`() {
        val p = policy()
        p.pin()
        assertTrue(p.isPinned)
    }

    @Test
    fun `pinned x reset stays pinned`() {
        val p = policy()
        p.rearmIfDraggedAway("x", 1)
        p.reset()
        assertEquals("Pinned", stateName(p))
    }

    // ── Reading x event ────────────────────────────────────────────────────

    @Test
    fun `reading x dragStop at bottom returns to pinned`() {
        val p = policy()
        p.landReading("user:u1", 0)
        p.onDragStop(atBottom = true, anchorKey = "user:u1", anchorOffset = 0)
        assertEquals("Pinned", stateName(p))
        assertTrue(p.allowsContentScroll())
    }

    @Test
    fun `reading x dragStop off bottom keeps the new anchor`() {
        val p = policy()
        p.landReading("user:u1", 0)
        p.onDragStop(atBottom = false, anchorKey = "user:u5", anchorOffset = 9)
        val m = p.current as ScrollMode.Reading
        assertEquals("user:u5", m.anchorKey)
        assertEquals(9, m.anchorOffset)
    }

    @Test
    fun `reading x rearm never overrides the reading anchor`() {
        val p = policy()
        p.landReading("user:u1", 0)
        p.rearmIfDraggedAway("user:u9", 7)
        val m = p.current as ScrollMode.Reading
        assertEquals("user:u1", m.anchorKey)
        assertEquals(0, m.anchorOffset)
    }

    @Test
    fun `reading x pin returns to pinned`() {
        val p = policy()
        p.landReading("user:u1", 0)
        p.pin()
        assertTrue(p.isPinned)
        assertTrue(p.allowsContentScroll())
    }

    @Test
    fun `reading x landReading replaces the anchor`() {
        val p = policy()
        p.landReading("user:u1", 0)
        p.landReading("mdblock:m3:b:1", 33)
        val m = p.current as ScrollMode.Reading
        assertEquals("mdblock:m3:b:1", m.anchorKey)
        assertEquals(33, m.anchorOffset)
    }

    @Test
    fun `reading x reset starts a new session pinned`() {
        val p = policy()
        p.landReading("user:u1", 0)
        p.reset()
        assertEquals("Pinned", stateName(p))
    }

    // ── derived answers ────────────────────────────────────────────────────

    @Test
    fun `content scroll is allowed exactly while pinned`() {
        val p = policy()
        assertTrue(p.allowsContentScroll())
        p.landReading("user:u1", 0)
        assertFalse(p.allowsContentScroll())
        p.pin()
        assertTrue(p.allowsContentScroll())
    }

    @Test
    fun `a reading anchor of null key is still reading`() {
        val p = policy()
        p.landReading(null, 0)
        assertEquals("Reading", stateName(p))
        assertFalse(p.isPinned)
    }

    // ── near-bottom follow rule (sub-agent bar) ────────────────────────────

    @Test
    fun `tail follow is off for an empty list`() {
        assertFalse(shouldFollowTail(totalItems = 0, lastVisibleIndex = 0))
    }

    @Test
    fun `tail follow is on when the last item is visible`() {
        assertTrue(shouldFollowTail(totalItems = 12, lastVisibleIndex = 11))
    }

    @Test
    fun `tail follow allows one partially visible row of slack`() {
        assertTrue(shouldFollowTail(totalItems = 12, lastVisibleIndex = 10))
    }

    @Test
    fun `tail follow is off when the user is two rows away`() {
        assertFalse(shouldFollowTail(totalItems = 12, lastVisibleIndex = 9))
    }

    @Test
    fun `single row list follows from index zero`() {
        assertTrue(shouldFollowTail(totalItems = 1, lastVisibleIndex = 0))
    }
}
