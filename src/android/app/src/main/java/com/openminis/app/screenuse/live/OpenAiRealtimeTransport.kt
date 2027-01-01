package com.openminis.app.screenuse.live

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

/**
 * [T-canli-ekran-08-faz3-native] OpenAI Realtime (ve uyumlu xAI) WebSocket istemcisi.
 *
 * Gemini taşımasıyla aynı [LiveNativeTransport] sözleşmesini uygular; tel
 * protokolü [OpenAiRealtimeProtocol] içinde (saf JSON, testli). Kimlik doğrulama
 * `Authorization: Bearer` başlığındadır (Gemini'deki gibi URL'de değil).
 */
class OpenAiRealtimeTransport(
    private val apiKey: String,
    private val model: String,
    private val systemInstruction: String?,
    private val voiceName: String? = null,
    private val tools: List<org.json.JSONObject> = emptyList(),
    private val baseUrl: String = OpenAiRealtimeProtocol.BASE_OPENAI,
    private val onEvent: (LiveServerEvent) -> Unit,
    private val onClosed: (reason: String?) -> Unit,
) : LiveNativeTransport {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var opened = false
    @Volatile private var closed = false
    @Volatile override var setupDone: Boolean = false
        private set

    override fun connect() {
        val request = Request.Builder()
            .url(OpenAiRealtimeProtocol.endpoint(apiKey, model, baseUrl))
            .header("Authorization", "Bearer $apiKey")
            .header("OpenAI-Beta", "realtime=v1")
            .build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened = true
                webSocket.send(
                    OpenAiRealtimeProtocol.sessionUpdate(
                        instructions = systemInstruction ?: "",
                        voice = voiceName ?: "alloy",
                        tools = tools,
                    ),
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleRaw(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleRaw(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                closed = true
                runCatching { webSocket.close(1000, null) }
                onClosed(reason.ifBlank { "closed:$code" })
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                closed = true
                onClosed(reason.ifBlank { "closed:$code" })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                closed = true
                onEvent(LiveServerEvent.Error("ws hata: ${t.message ?: t.javaClass.simpleName}"))
                onClosed(t.message ?: "ws failure")
            }
        })
    }

    private fun handleRaw(text: String) {
        for (ev in OpenAiRealtimeProtocol.parseServer(text)) {
            if (ev is LiveServerEvent.SetupComplete) setupDone = true
            onEvent(ev)
        }
    }

    private fun send(frame: String): Boolean {
        if (closed) return false
        val s = socket ?: return false
        return runCatching { s.send(frame) }.getOrDefault(false)
    }

    override fun sendAudio(pcm16: ByteArray): Boolean = send(OpenAiRealtimeProtocol.audioAppend(pcm16))

    /** OpenAI realtime sunucu VAD kullanır; akış sonu karesi yok. */
    override fun sendAudioStreamEnd(): Boolean = true

    override fun sendFrame(jpeg: ByteArray): Boolean = send(OpenAiRealtimeProtocol.imageAppend(jpeg))

    override fun sendText(text: String): Boolean =
        OpenAiRealtimeProtocol.textTurnFrames(text).all { send(it) }

    override fun sendToolResponse(id: String, name: String, responseJson: String): Boolean =
        OpenAiRealtimeProtocol.toolResultFrames(id, responseJson).all { send(it) }

    override fun close() {
        closed = true
        runCatching { socket?.close(1000, null) }
        socket = null
    }
}
