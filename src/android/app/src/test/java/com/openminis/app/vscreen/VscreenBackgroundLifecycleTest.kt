package com.openminis.app.vscreen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-canli-ekran-06-vscreen] Arka plan sanal ekran yaşam döngüsü kuralları (saf karar).
 */
class VscreenBackgroundLifecycleTest {

    @Test
    fun `disabled pref blocks creation with an honest reason`() {
        val (ok, reason) = VscreenBackgroundLifecycle.canCreate(prefEnabled = false, batteryPercent = 80)
        assertFalse(ok)
        assertNotNull(reason)
        assertTrue(reason!!.contains("kapalı"))
    }

    @Test
    fun `low battery blocks creation, sufficient battery allows it`() {
        val low = VscreenBackgroundLifecycle.canCreate(prefEnabled = true, batteryPercent = 10)
        assertFalse(low.first)
        assertTrue(low.second!!.contains("pil"))

        val edge = VscreenBackgroundLifecycle.canCreate(prefEnabled = true, batteryPercent = 15)
        assertTrue(edge.first)
        assertEquals(null, edge.second)

        val high = VscreenBackgroundLifecycle.canCreate(prefEnabled = true, batteryPercent = 90)
        assertTrue(high.first)
    }

    @Test
    fun `unknown battery does not block`() {
        val (ok, _) = VscreenBackgroundLifecycle.canCreate(prefEnabled = true, batteryPercent = null)
        assertTrue(ok)
    }

    @Test
    fun `frames are not produced while the screen is off`() {
        assertTrue(VscreenBackgroundLifecycle.framesAllowed(screenOn = true))
        assertFalse(VscreenBackgroundLifecycle.framesAllowed(screenOn = false))
    }
}
