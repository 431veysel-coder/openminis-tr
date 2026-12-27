package com.openminis.app.screenuse.live

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * [T-live-intervention-v2] Gemini Live API (`BidiGenerateContent`) tel protokolü.
 *
 * Saf JSON dönüşümü — ağ/socket yok, JVM testinde doğrulanır.
 * İstemci → sunucu: setup, realtimeInput (audio/video/text), clientContent, toolResponse.
 * Sunucu → istemci: setupComplete, serverContent, toolCall, sessionResumptionUpdate, goAway.
 */
object GeminiLiveProtocol {

    const val DEFAULT_MODEL = "models/gemini-2.5-flash-native-audio-preview-09-2025"
    const val AUDIO_MIME_IN = "audio/pcm;rate=16000"
    const val AUDIO_MIME_OUT = "audio/pcm;rate=24000"

    fun endpoint(apiKey: String): String =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"

    /** İlk mesaj: oturum kurulumu. */
    fun setupMessage(
        model: String,
        systemInstruction: String?,
        voiceName: String? = null,
        responseModalities: List<String> = listOf("AUDIO"),
        tools: List<JSONObject> = emptyList(),
        resumption: Boolean = true,
    ): String {
        val setup = JSONObject()
        setup.put("model", if (model.startsWith("models/")) model else "models/$model")
        if (!systemInstruction.isNullOrBlank()) {
            setup.put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", systemInstruction)),
                ),
            )
        }
        setup.put(
            "generationConfig",
            JSONObject().put("responseModalities", JSONArray(responseModalities)).apply {
                if (!voiceName.isNullOrBlank()) {
                    put("speechConfig", JSONObject().put(
                        "voiceConfig",
                        JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName)),
                    ))
                }
            },
        )
        if (tools.isNotEmpty()) setup.put("tools", JSONArray(tools))
        if (resumption) setup.put("sessionResumption", JSONObject())
        return JSONObject().put("setup", setup).toString()
    }

    fun realtimeAudio(pcm16: ByteArray): String =
        JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("data", Base64.getEncoder().encodeToString(pcm16))
                    .put("mimeType", AUDIO_MIME_IN),
            ),
        ).toString()

    /** Mikrofon akışının bittiğini bildirir (yerel VAD tur sonu). */
    fun audioStreamEnd(): String =
        JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)).toString()

    fun realtimeVideoFrame(jpeg: ByteArray): String =
        JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "video",
                JSONObject()
                    .put("data", Base64.getEncoder().encodeToString(jpeg))
                    .put("mimeType", "image/jpeg"),
            ),
        ).toString()

    fun realtimeText(text: String): String =
        JSONObject().put("realtimeInput", JSONObject().put("text", text)).toString()

    fun clientTextTurn(text: String, turnComplete: Boolean = true): String =
        JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", text))),
                    ),
                )
                .put("turnComplete", turnComplete),
        ).toString()

    fun toolResponse(id: String, name: String, response: JSONObject): String =
        JSONObject().put(
            "toolResponse",
            JSONObject().put(
                "functionResponses",
                JSONArray().put(
                    JSONObject()
                        .put("id", id)
                        .put("name", name)
                        .put("response", response),
                ),
            ),
        ).toString()

    /** Sunucudan gelen tek mesajı sıfır veya daha çok olaya çevirir. */
    fun parseServerMessage(raw: String): List<LiveServerEvent> {
        val out = mutableListOf<LiveServerEvent>()
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: return listOf(LiveServerEvent.Unknown(raw.take(200)))
        if (root.has("setupComplete")) out += LiveServerEvent.SetupComplete
        root.optJSONObject("serverContent")?.let { sc ->
            val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
            var text: StringBuilder? = null
            var audio: java.io.ByteArrayOutputStream? = null
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val p = parts.optJSONObject(i) ?: continue
                    p.optString("text", "").takeIf { it.isNotEmpty() }?.let {
                        if (text == null) text = StringBuilder()
                        text!!.append(it)
                    }
                    val inline = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
                    val data = inline?.optString("data", "") ?: ""
                    val mime = inline?.optString("mimeType") ?: inline?.optString("mime_type") ?: ""
                    if (data.isNotEmpty() && (mime.startsWith("audio/") || mime.isEmpty())) {
                        runCatching { Base64.getDecoder().decode(data) }.getOrNull()?.let {
                            if (audio == null) audio = java.io.ByteArrayOutputStream()
                            audio!!.write(it)
                        }
                    }
                }
            }
            val turnComplete = sc.optBoolean("turnComplete", false) || sc.optBoolean("turn_complete", false)
            val interrupted = sc.optBoolean("interrupted", false)
            out += LiveServerEvent.ServerContent(
                text = text?.toString(),
                audioPcm = audio?.toByteArray(),
                turnComplete = turnComplete,
                interrupted = interrupted,
            )
        }
        root.optJSONObject("toolCall")?.let { tc ->
            val calls = tc.optJSONArray("functionCalls")
            if (calls != null) for (i in 0 until calls.length()) {
                val c = calls.optJSONObject(i) ?: continue
                out += LiveServerEvent.ToolCall(
                    id = c.optString("id", "call-$i"),
                    name = c.optString("name"),
                    argsJson = c.optJSONObject("args")?.toString() ?: "{}",
                )
            }
        }
        root.optJSONObject("sessionResumptionUpdate")?.let { sr ->
            out += LiveServerEvent.SessionResumption(
                handle = sr.optString("newHandle", "").ifEmpty { null },
                resumable = sr.optBoolean("resumable", false),
            )
        }
        root.optJSONObject("goAway")?.let { g ->
            out += LiveServerEvent.GoAway(g.optString("timeLeft", ""))
        }
        if (root.has("error")) {
            val err = root.optJSONObject("error")
            out += LiveServerEvent.Error(err?.optString("message") ?: root.optString("error"))
        }
        if (out.isEmpty()) out += LiveServerEvent.Unknown(raw.take(200))
        return out
    }
}

sealed class LiveServerEvent {
    object SetupComplete : LiveServerEvent()
    data class ServerContent(
        val text: String?,
        val audioPcm: ByteArray?,
        val turnComplete: Boolean,
        val interrupted: Boolean,
    ) : LiveServerEvent()
    data class ToolCall(val id: String, val name: String, val argsJson: String) : LiveServerEvent()
    data class SessionResumption(val handle: String?, val resumable: Boolean) : LiveServerEvent()
    data class GoAway(val timeLeft: String) : LiveServerEvent()
    data class Error(val message: String) : LiveServerEvent()
    data class Unknown(val rawPreview: String) : LiveServerEvent()
}
