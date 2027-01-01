package com.openminis.app.screenuse.live

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [T-canli-ekran-01-akis] Kaynak düşüş zinciri ve tercih alanları.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LiveFrameSourcesTest {

    @Test
    fun `without media projection the pick falls back to accessibility`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(false, MediaProjectionHold.isActive())
        assertEquals("accessibility", LiveFrameSources.pickName(ctx))
        assertEquals("accessibility", LiveFrameSources.pick(ctx)?.name)
    }

    @Test
    fun `media projection source reports not active with a reason`() {
        val src = MediaProjectionFrameSource()
        val snap = src.capture(scale = 1f, includeJpeg = true, includeTree = false, jpegQuality = 70)
        assertEquals(null, snap)
        assertEquals("mediaprojection", src.name)
    }

    @Test
    fun `frame interval and jpeg quality preferences clamp and round-trip`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.getSharedPreferences("live_intervention_prefs", Context.MODE_PRIVATE).edit().clear().commit()

        assertEquals(250L, LiveInterventionPrefs.frameIntervalMs(ctx))
        assertEquals(70, LiveInterventionPrefs.jpegQuality(ctx))

        LiveInterventionPrefs.setFrameIntervalMs(ctx, 100)
        assertEquals(100L, LiveInterventionPrefs.frameIntervalMs(ctx))
        LiveInterventionPrefs.setFrameIntervalMs(ctx, 99999)
        assertEquals(1000L, LiveInterventionPrefs.frameIntervalMs(ctx))

        LiveInterventionPrefs.setJpegQuality(ctx, 5)
        assertEquals(40, LiveInterventionPrefs.jpegQuality(ctx))
        LiveInterventionPrefs.setJpegQuality(ctx, 500)
        assertEquals(90, LiveInterventionPrefs.jpegQuality(ctx))

        val contract = LiveInterventionPrefs.frameContract(ctx)
        assertEquals(1000L, contract.intervalMs)
        assertEquals(90, contract.jpegQuality)
    }
}
