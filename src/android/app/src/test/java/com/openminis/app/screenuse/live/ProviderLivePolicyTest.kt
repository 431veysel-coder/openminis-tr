package com.openminis.app.screenuse.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [T-canli-ekran-03-model] Sağlayıcı politikası: JSON okuma, "*" varsayılanı,
 * native satırı olan/olmayan sağlayıcılar, hat kararının sağlayıcı adından bağımsız olması.
 */
class ProviderLivePolicyTest {

    @Before
    fun setUp() {
        ProviderLivePolicy.resetForTest()
    }

    private val sampleJson = """
        {
          "version": 1,
          "providers": {
            "gemini": { "native": { "models": ["gemini-2.5-flash-native-audio"], "voice": "Puck" },
                        "pipelineModel": "auto:image", "frame": { "intervalMs": 250, "scale": 0.45, "jpegQuality": 70 } },
            "openAI": { "native": null, "pipelineModel": "gpt-4o-mini" },
            "*": { "native": null, "pipelineModel": "auto:image", "frame": { "intervalMs": 400 } }
          }
        }
    """.trimIndent()

    @Test
    fun `parse reads providers, native row and frame`() {
        val t = ProviderLivePolicy.parse(sampleJson)
        assertEquals(setOf("gemini", "openAI", "*"), t.keys)
        assertNotNull(t["gemini"]?.native)
        assertEquals("Puck", t["gemini"]?.native?.voice)
        assertEquals(250L, t["gemini"]?.frame?.intervalMs)
        assertNull(t["openAI"]?.native)
        assertEquals("gpt-4o-mini", t["openAI"]?.pipelineModel)
    }

    @Test
    fun `only providers with a native row are native candidates`() {
        val t = ProviderLivePolicy.parse(sampleJson)
        assertTrue(t["gemini"]?.native != null)
        assertFalse(t["openAI"]?.native != null)
        assertFalse(t["*"]?.native != null)
        // bilinmeyen tür "*" satırına düşer (NVIDIA vb.)
        assertEquals("auto:image", t["*"]?.pipelineModel)
    }

    @Test
    fun `decide uses the policy not a hardcoded provider name`() {
        // Sağlayıcı adı "gemini" olmayan ama native satırı olan varsayımsal tür:
        val policy = ProviderLivePolicy.parse(
            """{"version":1,"providers":{"xAI":{"native":{"models":["grok-live"]},"pipelineModel":"auto:image"}}}""",
        )
        ProviderLivePolicy.installForTest(policy)
        assertTrue(ProviderLivePolicy.hasNative("xAI"))
        val prof = LiveModelProfile(
            modelId = "grok-live", hasImageInput = true, hasAudioInput = true,
            hasAudioOutput = true, providerType = "xAI",
        )
        assertEquals(LiveLane.NATIVE_REALTIME, LiveCapabilityPolicy.decide(prof).lane)

        // satırı olmayan sağlayıcı görüntü girdisiyle pipeline'a düşer
        val other = LiveModelProfile(
            modelId = "claude-4", hasImageInput = true, hasAudioInput = false,
            hasAudioOutput = false, providerType = "anthropic",
        )
        assertEquals(LiveLane.PIPELINE, LiveCapabilityPolicy.decide(other).lane)
    }

    @Test
    fun `unknown provider falls back to star row`() {
        ProviderLivePolicy.installForTest(ProviderLivePolicy.parse(sampleJson))
        assertFalse(ProviderLivePolicy.hasNative("nvidia"))
        assertEquals("auto:image", ProviderLivePolicy.pipelineModel("nvidia"))
        assertEquals(400L, ProviderLivePolicy.frame("nvidia").intervalMs)
    }
}
