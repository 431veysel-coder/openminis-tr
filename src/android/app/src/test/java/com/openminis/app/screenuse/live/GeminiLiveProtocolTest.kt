package com.openminis.app.screenuse.live

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** [T-live-intervention-v2] Gemini Live tel protokolü kodlama/çözme testleri. */
class GeminiLiveProtocolTest {

    @Test
    fun setupMessageCarriesModelInstructionAndVoice() {
        val raw = GeminiLiveProtocol.setupMessage(
            model = "gemini-2.5-flash-native-audio-preview-09-2025",
            systemInstruction = "kısa konuş",
            voiceName = "Puck",
        )
        val setup = JSONObject(raw).getJSONObject("setup")
        assertEquals("models/gemini-2.5-flash-native-audio-preview-09-2025", setup.getString("model"))
        val text = setup.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        assertEquals("kısa konuş", text)
        val mods = setup.getJSONObject("generationConfig").getJSONArray("responseModalities")
        assertEquals("AUDIO", mods.getString(0))
        assertTrue(raw.contains("Puck"))
        assertTrue(setup.has("sessionResumption"))
    }

    @Test
    fun realtimeAudioIsBase64Pcm16k() {
        val pcm = byteArrayOf(1, 2, 3, 4)
        val msg = JSONObject(GeminiLiveProtocol.realtimeAudio(pcm))
        val audio = msg.getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
        assertTrue(Base64.getDecoder().decode(audio.getString("data")).contentEquals(pcm))
    }

    @Test
    fun realtimeVideoFrameIsJpeg() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2)
        val msg = JSONObject(GeminiLiveProtocol.realtimeVideoFrame(jpeg))
        val video = msg.getJSONObject("realtimeInput").getJSONObject("video")
        assertEquals("image/jpeg", video.getString("mimeType"))
    }

    @Test
    fun parseServerContentTextAndAudio() {
        val audio = byteArrayOf(9, 8, 7)
        val raw = """
            {"serverContent":{"modelTurn":{"parts":[
              {"text":"Merhaba"},
              {"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"${Base64.getEncoder().encodeToString(audio)}"}}
            ]},"turnComplete":true}}
        """.trimIndent()
        val events = GeminiLiveProtocol.parseServerMessage(raw)
        val content = events.filterIsInstance<LiveServerEvent.ServerContent>().single()
        assertEquals("Merhaba", content.text)
        assertNotNull(content.audioPcm)
        assertTrue(content.audioPcm!!.contentEquals(audio))
        assertTrue(content.turnComplete)
        assertFalse(content.interrupted)
    }

    @Test
    fun parseToolCallAndGoAway() {
        val raw = """
            {"toolCall":{"functionCalls":[{"id":"c1","name":"screen_read","args":{}}]}}
        """.trimIndent()
        val call = GeminiLiveProtocol.parseServerMessage(raw)
            .filterIsInstance<LiveServerEvent.ToolCall>().single()
        assertEquals("screen_read", call.name)
        assertEquals("c1", call.id)

        val goAway = GeminiLiveProtocol.parseServerMessage("""{"goAway":{"timeLeft":"30s"}}""")
            .filterIsInstance<LiveServerEvent.GoAway>().single()
        assertEquals("30s", goAway.timeLeft)
    }

    @Test
    fun parseSetupCompleteAndUnknown() {
        assertTrue(GeminiLiveProtocol.parseServerMessage("""{"setupComplete":{}}""")
            .any { it is LiveServerEvent.SetupComplete })
        assertTrue(GeminiLiveProtocol.parseServerMessage("""{"wat":"x"}""")
            .any { it is LiveServerEvent.Unknown })
    }
}
