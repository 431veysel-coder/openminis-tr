package com.openminis.app.screenuse.live

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * [T-canli-ekran-08-faz3-native] OpenAI Realtime (ve uyumlu xAI) WebSocket tel protokolü.
 *
 * Saf JSON dönüşümü — ağ yok, JVM testinde doğrulanır.
 * İstemci → sunucu: session.update, input_audio_buffer.append, conversation.item.create,
 * response.create, conversation.item.create(function_call_output).
 * Sunucu → istemci: response.audio.delta, response.audio_transcript.delta /
 * response.output_text.delta, response.function_call_arguments.done, response.done, error.
 */
object OpenAiRealtimeProtocol {

    const val DEFAULT_MODEL = "gpt-4o-realtime-preview"
    const val BASE_OPENAI = "wss://api.openai.com/v1/realtime"
    const val BASE_XAI = "wss://api.x.ai/v1/realtime"
    const val AUDIO_MIME_IN = "audio/pcm;rate=24000"
    const val AUDIO_MIME_OUT = "audio/pcm;rate=24000"

    /** `baseUrl` verilmezse OpenAI. Model query parametresi olarak gider. */
    fun endpoint(apiKey: String, model: String, baseUrl: String = BASE_OPENAI): String {
        val sep = if (baseUrl.contains('?')) '&' else '?'
        return "$baseUrl$sep" + "model=${urlEnc(model)}"
    }

    private fun urlEnc(s: String): String =
        s.replace(" ", "%20").replace("/", "%2F").replace(":", "%3A")

    /** Oturum kurulumu: ses, talimat, araçlar, VAD. */
    fun sessionUpdate(
        instructions: String,
        voice: String = "alloy",
        tools: List<JSONObject> = emptyList(),
        modalities: List<String> = listOf("audio", "text"),
    ): String {
        val session = JSONObject()
            .put("instructions", instructions)
            .put("voice", voice)
            .put("modalities", JSONArray(modalities))
            .put("input_audio_format", "pcm16")
            .put("output_audio_format", "pcm16")
            .put("turn_detection", JSONObject().put("type", "server_vad"))
        if (tools.isNotEmpty()) session.put("tools", toolsToOpenAi(tools))
        return JSONObject().put("type", "session.update").put("session", session).toString()
    }

    /** Gemini `functionDeclarations` biçimindeki araçları OpenAI `function` biçimine çevir. */
    fun toolsToOpenAi(tools: List<JSONObject>): JSONArray {
        val out = JSONArray()
        for (root in tools) {
            val decls = root.optJSONArray("functionDeclarations") ?: continue
            for (i in 0 until decls.length()) {
                val d = decls.optJSONObject(i) ?: continue
                val params = d.optJSONObject("parameters") ?: JSONObject()
                val props = params.optJSONObject("properties") ?: JSONObject()
                val flat = JSONObject()
                props.keys().forEach { k ->
                    val v = props.optJSONObject(k) ?: return@forEach
                    flat.put(k, JSONObject().put("type", (v.optString("type", "string")).lowercase()))
                }
                out.put(
                    JSONObject()
                        .put("type", "function")
                        .put("name", d.optString("name"))
                        .put("description", d.optString("description"))
                        .put(
                            "parameters",
                            JSONObject().put("type", "object").put("properties", flat),
                        ),
                )
            }
        }
        return out
    }

    /** Mikrofon PCM16 parçası (24 kHz). */
    fun audioAppend(pcm16: ByteArray): String =
        JSONObject()
            .put("type", "input_audio_buffer.append")
            .put("audio", Base64.getEncoder().encodeToString(pcm16))
            .toString()

    /** Ekran karesi (JPEG) → kullanıcı mesajına input_image + response.create. */
    fun imageAppend(jpeg: ByteArray): String {
        val dataUrl = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(jpeg)
        return JSONObject()
            .put("type", "conversation.item.create")
            .put(
                "item",
                JSONObject().put("type", "message").put("role", "user").put(
                    "content",
                    JSONArray().put(JSONObject().put("type", "input_image").put("image_url", dataUrl)),
                ),
            ).toString()
    }

    /** Metin talimatı → iki ayrı kare: mesaj + yanıt isteği. */
    fun textTurnFrames(text: String): List<String> {
        val create = JSONObject()
            .put("type", "conversation.item.create")
            .put(
                "item",
                JSONObject().put("type", "message").put("role", "user").put(
                    "content",
                    JSONArray().put(JSONObject().put("type", "input_text").put("text", text)),
                ),
            ).toString()
        return listOf(create, JSONObject().put("type", "response.create").toString())
    }

    /** Araç sonucu → iki ayrı kare: function_call_output + yanıt isteği. */
    fun toolResultFrames(callId: String, outputJson: String): List<String> {
        val out = JSONObject()
            .put("type", "conversation.item.create")
            .put(
                "item",
                JSONObject().put("type", "function_call_output")
                    .put("call_id", callId).put("output", outputJson),
            ).toString()
        return listOf(out, JSONObject().put("type", "response.create").toString())
    }

    /** Sunucu olayı → [LiveServerEvent] (saf ayrıştırma). */
    fun parseServer(json: String): List<LiveServerEvent> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return listOf(LiveServerEvent.Unknown(json.take(120)))
        val out = ArrayList<LiveServerEvent>()
        val type = root.optString("type")
        when (type) {
            "response.audio.delta" -> {
                val b64 = root.optString("delta")
                val pcm = runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
                out += LiveServerEvent.ServerContent(
                    text = null, audioPcm = pcm, turnComplete = false, interrupted = false,
                )
            }
            "response.audio_transcript.delta", "response.output_text.delta" -> {
                out += LiveServerEvent.ServerContent(
                    text = root.optString("delta"), audioPcm = null, turnComplete = false, interrupted = false,
                )
            }
            "response.function_call_arguments.done" -> {
                out += LiveServerEvent.ToolCall(
                    id = root.optString("call_id"),
                    name = root.optString("name"),
                    argsJson = root.optString("arguments", "{}"),
                )
            }
            "response.done" -> {
                out += LiveServerEvent.ServerContent(
                    text = null, audioPcm = null, turnComplete = true, interrupted = false,
                )
            }
            "input_audio_buffer.speech_started" -> {
                out += LiveServerEvent.ServerContent(
                    text = null, audioPcm = null, turnComplete = false, interrupted = true,
                )
            }
            "error" -> {
                val msg = root.optJSONObject("error")?.optString("message") ?: root.optString("message", "hata")
                out += LiveServerEvent.Error(msg)
            }
            "session.created", "session.updated" -> out += LiveServerEvent.SetupComplete
            else -> out += LiveServerEvent.Unknown(type.take(80))
        }
        return out
    }
}
