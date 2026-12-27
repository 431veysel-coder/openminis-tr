package com.openminis.app.screenuse.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tur 4: canlı müdahale hat kararı (saf mantık). Hangi modelin hangi hatla
 * (gerçek zamanlı / görgülü hat / sıralı döngü) koşacağını ve sesli giriş /
 * sesli çıkış / piksel okuma bayraklarını bu politika belirler — yanlış karar
 * yanlış sağlayıcı soketi açar.
 */
class LiveCapabilityPolicyTest {

    private fun profile(
        modelId: String = "gemini-2.5-flash",
        providerType: String = "gemini",
        image: Boolean = true,
        audioIn: Boolean = true,
        audioOut: Boolean = true,
    ) = LiveModelProfile(modelId, image, audioIn, audioOut, providerType)

    @Test
    fun `only gemini live-looking models get the native realtime lane`() {
        assertTrue(LiveCapabilityPolicy.looksLikeLiveModel("gemini-2.5-flash-live"))
        assertTrue(LiveCapabilityPolicy.looksLikeLiveModel("Native-Audio-Preview"))
        assertFalse(LiveCapabilityPolicy.looksLikeLiveModel("qwen3-vl-30b"))

        assertTrue(LiveCapabilityPolicy.isNativeRealtimeProvider("gemini"))
        assertFalse(LiveCapabilityPolicy.isNativeRealtimeProvider("openai"))
        assertFalse(LiveCapabilityPolicy.isNativeRealtimeProvider("openrouter"))
    }

    @Test
    fun `gemini live model selects native realtime with full voice`() {
        val d = LiveCapabilityPolicy.decide(profile(modelId = "gemini-live-2.5", providerType = "gemini"))
        assertEquals(LiveLane.NATIVE_REALTIME, d.lane)
        assertTrue(d.canHear)
        assertTrue(d.modelSpeaks)
        assertTrue(d.readsPixels)
    }

    @Test
    fun `openai native-looking model never takes the gemini socket path`() {
        val d = LiveCapabilityPolicy.decide(profile(modelId = "gpt-4o-realtime", providerType = "openai"))
        assertEquals(LiveLane.PIPELINE, d.lane)
        assertTrue(d.readsPixels) // görsel girdi var → piksel okunur
    }

    @Test
    fun `vision model without audio output still reads pixels but cannot speak`() {
        val d = LiveCapabilityPolicy.decide(profile(modelId = "qwen3-vl-30b", providerType = "openrouter", audioOut = false))
        assertEquals(LiveLane.PIPELINE, d.lane)
        assertTrue(d.readsPixels)
        assertTrue(d.canHear)
        assertFalse(d.modelSpeaks)
    }

    @Test
    fun `audio-only model reads the tree text instead of pixels`() {
        val d = LiveCapabilityPolicy.decide(profile(modelId = "text-model", image = false))
        assertEquals(LiveLane.PIPELINE, d.lane)
        assertFalse(d.readsPixels)
        assertTrue(d.canHear)
        assertTrue(d.modelSpeaks)
    }

    @Test
    fun `text-only model falls back to the turn-based loop`() {
        val d = LiveCapabilityPolicy.decide(
            profile(modelId = "deepseek-chat", providerType = "deepseek", image = false, audioIn = false, audioOut = false),
        )
        assertEquals(LiveLane.TURN_BASED, d.lane)
        assertFalse(d.canHear)
        assertFalse(d.modelSpeaks)
        assertFalse(d.readsPixels)
    }

    @Test
    fun `describe mentions the model and the reading mode`() {
        val p = profile(modelId = "gemini-2.5-flash", providerType = "gemini")
        val text = LiveCapabilityPolicy.describe(LiveCapabilityPolicy.decide(p), p)
        assertTrue(text.contains("gemini-2.5-flash"))
        assertTrue(text.contains("görüntüyle"))
    }
}
