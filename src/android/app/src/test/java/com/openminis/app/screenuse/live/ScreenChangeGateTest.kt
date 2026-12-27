package com.openminis.app.screenuse.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-live-intervention-v2] Değişim kapısı + yetenek politikası testleri. */
class ScreenChangeGateTest {

    private fun sig(v: Int): IntArray = IntArray(64) { v }

    @Test
    fun firstFrameAlwaysEmits() {
        val gate = ScreenChangeGate()
        assertTrue(gate.decide(1_000, sig(10)).emit)
    }

    @Test
    fun unchangedScreenIsSkipped() {
        val gate = ScreenChangeGate()
        gate.decide(1_000, sig(10))
        val d = gate.decide(9_000, sig(10))
        assertFalse(d.emit)
        assertEquals(0f, d.changedRatio, 0.001f)
    }

    @Test
    fun changedScreenEmitsAfterQuietGap() {
        val gate = ScreenChangeGate()
        gate.decide(1_000, sig(10))
        assertFalse("çok erken", gate.decide(2_000, sig(200)).emit)
        assertTrue("boşluk doldu", gate.decide(6_000, sig(200)).emit)
    }

    @Test
    fun userInteractionOpensHotWindow() {
        val gate = ScreenChangeGate()
        gate.decide(1_000, sig(10))
        gate.markUserInteraction(5_000)
        val d = gate.decide(5_900, sig(200))
        assertTrue("sıcak pencerede 0.8 sn yeter", d.emit)
    }

    @Test
    fun diffRatioCountsChangedCells() {
        val gate = ScreenChangeGate()
        val a = sig(10)
        val b = IntArray(64) { if (it < 16) 200 else 10 }
        assertEquals(0.25f, gate.diffRatio(a, b), 0.001f)
    }

    @Test
    fun signatureOfDownscalesToGrid() {
        val gate = ScreenChangeGate()
        val pixels = IntArray(32 * 32) { 0xFF808080.toInt() }
        val s = gate.signatureOf(pixels, 32, 32)
        assertEquals(64, s.size)
        assertTrue(s.all { it == 128 })
    }

    @Test
    fun capabilityPolicyPicksLaneByModality() {
        val live = LiveCapabilityPolicy.decide(
            LiveModelProfile("gemini-2.5-flash-native-audio-preview", true, true, true, "gemini"),
        )
        assertEquals(LiveLane.NATIVE_REALTIME, live.lane)

        val vision = LiveCapabilityPolicy.decide(
            LiveModelProfile("gpt-vision", true, false, false, "openAI"),
        )
        assertEquals(LiveLane.PIPELINE, vision.lane)
        assertTrue(vision.readsPixels)
        assertTrue(vision.canHear)

        val textOnly = LiveCapabilityPolicy.decide(
            LiveModelProfile("deepseek-chat", false, false, false, "openAI"),
        )
        assertEquals(LiveLane.TURN_BASED, textOnly.lane)
        assertFalse(textOnly.readsPixels)
        assertFalse(textOnly.canHear)
    }

    @Test
    fun liveModelOnNonRealtimeProviderFallsBackToPipeline() {
        val d = LiveCapabilityPolicy.decide(
            LiveModelProfile("some-live-model", true, false, false, "openRouter"),
        )
        assertEquals(LiveLane.PIPELINE, d.lane)
    }
}
