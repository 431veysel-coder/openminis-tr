package com.openminis.app.desktop

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** [T-desktop-window-*] resize kırpma, büyüt/geri yükle, kilit ve AI kapısı. */
class DesktopWindowStoreTest {

    @Before
    fun setUp() = DesktopWindowStore.resetForTest()

    @After
    fun tearDown() = DesktopWindowStore.resetForTest()

    private fun open() = DesktopWindowStore.open("miniapp", "demo", "Demo")!!

    @Test
    fun resize_clamps_into_range_and_keeps_inside() {
        val w = open()
        assertTrue(DesktopWindowStore.resize(w.id, 0.1f, 5f))
        val r = DesktopWindowStore.windows.value.single()
        assertEquals(0.3f, r.w, 0.0001f)
        assertEquals(1f, r.h, 0.0001f)
        assertTrue(r.x + r.w <= 1.0001f)
        assertTrue(r.y + r.h <= 1.0001f)
    }

    @Test
    fun maximize_restores_previous_geometry() {
        val w = open()
        DesktopWindowStore.resize(w.id, 0.5f, 0.4f)
        val before = DesktopWindowStore.windows.value.single()
        assertTrue(DesktopWindowStore.maximize(w.id, true))
        val max = DesktopWindowStore.windows.value.single()
        assertTrue(max.maximized)
        assertEquals(1f, max.w, 0.0001f)
        assertTrue(DesktopWindowStore.maximize(w.id, false))
        val back = DesktopWindowStore.windows.value.single()
        assertFalse(back.maximized)
        assertEquals(before.w, back.w, 0.0001f)
        assertEquals(before.x, back.x, 0.0001f)
    }

    @Test
    fun locked_window_blocks_ai_actions() {
        val w = open()
        assertNull(DesktopWindowStore.aiBlockReason(w.id))
        assertTrue(DesktopWindowStore.setLocked(w.id, true))
        assertNotNull(DesktopWindowStore.aiBlockReason(w.id))
        assertTrue(DesktopWindowStore.windows.value.single().locked)
        DesktopWindowStore.setLocked(w.id, false)
        assertNull(DesktopWindowStore.aiBlockReason(w.id))
    }

    @Test
    fun json_keeps_new_flags() {
        val w = open()
        DesktopWindowStore.setLocked(w.id, true)
        DesktopWindowStore.maximize(w.id, true)
        val json = DesktopWindowStore.toJson().toString()
        assertTrue(json.contains("\"locked\":true"))
        assertTrue(json.contains("\"maximized\":true"))
    }
}
