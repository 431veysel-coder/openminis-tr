package com.openminis.app.screenuse.live

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * [T-canli-ekran-08-faz3-native] OpenAI Realtime tel protokolü — saf JSON testleri.
 */
class OpenAiRealtimeProtocolTest {

    @Test
    fun `endpoint embeds the model and keeps the base`() {
        val ep = OpenAiRealtimeProtocol.endpoint("k", "gpt-4o-realtime-preview")
        assertTrue(ep.startsWith("wss://api.openai.com/v1/realtime?model="))
        val xai = OpenAiRealtimeProtocol.endpoint("k", "grok-2-audio-preview", OpenAiRealtimeProtocol.BASE_XAI)
        assertTrue(xai.startsWith("wss://api.x.ai/v1/realtime?model="))
    }

    @Test
    fun `session update carries instructions, voice and tools`() {
        val tools = listOf(
            JSONObject().put(
                "functionDeclarations",
                org.json.JSONArray().put(
                    JSONObject().put("name", "tap").put("description", "dokun")
                        .put("parameters", JSONObject().put("type", "OBJECT")
                            .put("properties", JSONObject().put("x", JSONObject().put("type", "NUMBER")))),
                ),
            ),
        )
        val msg = JSONObject(OpenAiRealtimeProtocol.sessionUpdate("Sen asistan", "alloy", tools))
        assertEquals("session.update", msg.getString("type"))
        val s = msg.getJSONObject("session")
        assertEquals("Sen asistan", s.getString("instructions"))
        assertEquals("alloy", s.getString("voice"))
        val t = s.getJSONArray("tools")
        assertEquals("function", t.getJSONObject(0).getString("type"))
        assertEquals("tap", t.getJSONObject(0).getString("name"))
        assertEquals("number", t.getJSONObject(0).getJSONObject("parameters")
            .getJSONObject("properties").getJSONObject("x").getString("type"))
    }

    @Test
    fun `audio and image frames are base64 encoded`() {
        val pcm = byteArrayOf(1, 2, 3, 4)
        val a = JSONObject(OpenAiRealtimeProtocol.audioAppend(pcm))
        assertEquals("input_audio_buffer.append", a.getString("type"))
        assertEquals("AQIDBA==", a.getString("audio"))

        val img = JSONObject(OpenAiRealtimeProtocol.imageAppend(byteArrayOf(9, 9)))
        assertEquals("conversation.item.create", img.getString("type"))
        val url = img.getJSONObject("item").getJSONArray("content").getJSONObject(0).getString("image_url")
        assertTrue(url.startsWith("data:image/jpeg;base64,"))
    }

    @Test
    fun `text turn and tool result are two valid frames each`() {
        val frames = OpenAiRealtimeProtocol.textTurnFrames("merhaba")
        assertEquals(2, frames.size)
        assertEquals("conversation.item.create", JSONObject(frames[0]).getString("type"))
        assertEquals("response.create", JSONObject(frames[1]).getString("type"))

        val res = OpenAiRealtimeProtocol.toolResultFrames("c1", """{"ok":true}""")
        assertEquals(2, res.size)
        val item = JSONObject(res[0]).getJSONObject("item")
        assertEquals("function_call_output", item.getString("type"))
        assertEquals("c1", item.getString("call_id"))
    }

    @Test
    fun `server events parse into live events`() {
        val pcm = byteArrayOf(5, 6, 7)
        val audio = JSONObject().put("type", "response.audio.delta")
            .put("delta", Base64.getEncoder().encodeToString(pcm)).toString()
        val ev = OpenAiRealtimeProtocol.parseServer(audio).single() as LiveServerEvent.ServerContent
        assertNotNull(ev.audioPcm)
        assertEquals(3, ev.audioPcm!!.size)

        val text = OpenAiRealtimeProtocol.parseServer(
            JSONObject().put("type", "response.audio_transcript.delta").put("delta", "merhaba").toString(),
        ).single() as LiveServerEvent.ServerContent
        assertEquals("merhaba", text.text)

        val call = OpenAiRealtimeProtocol.parseServer(
            JSONObject().put("type", "response.function_call_arguments.done")
                .put("call_id", "c9").put("name", "tap").put("arguments", """{"x":1}""").toString(),
        ).single() as LiveServerEvent.ToolCall
        assertEquals("c9", call.id)
        assertEquals("tap", call.name)

        val done = OpenAiRealtimeProtocol.parseServer(
            JSONObject().put("type", "response.done").toString(),
        ).single() as LiveServerEvent.ServerContent
        assertTrue(done.turnComplete)

        val err = OpenAiRealtimeProtocol.parseServer(
            JSONObject().put("type", "error").put("error", JSONObject().put("message", "rate limit")).toString(),
        ).single() as LiveServerEvent.Error
        assertEquals("rate limit", err.message)

        val setup = OpenAiRealtimeProtocol.parseServer(JSONObject().put("type", "session.created").toString()).single()
        assertTrue(setup is LiveServerEvent.SetupComplete)
    }
}
