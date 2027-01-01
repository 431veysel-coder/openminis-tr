package com.openminis.app.screenuse.live

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

/**
 * [T-live-intervention-v2] Gemini Live (`BidiGenerateContent`) WebSocket istemcisi.
 *
 * Oturum tek sokak üstünden yürür: kurulum → ses/kare akışı → sunucu olayları
 * (metin, ses PCM, araç çağrısı, yeniden başlatma tutamağı, goAway).
 * Olaylar [onEvent] ile ana iş parçacığı dışında çağrılır; çağıran kendi
 * coroutine/flow'una aktarır.
 */
interface LiveNativeTransport {
    val setupDone: Boolean
    fun connect()
    fun sendAudio(pcm16: ByteArray): Boolean
    fun sendAudioStreamEnd(): Boolean
    fun sendFrame(jpeg: ByteArray): Boolean
    fun sendText(text: String): Boolean
    fun sendToolResponse(id: String, name: String, responseJson: String): Boolean
    fun close()
}

class GeminiLiveTransport(
    private val apiKey: String,
    private val model: String,
    private val systemInstruction: String?,
    private val voiceName: String? = null,
    private val tools: List<org.json.JSONObject> = emptyList(),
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
        val request = Request.Builder().url(GeminiLiveProtocol.endpoint(apiKey)).build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened = true
                webSocket.send(
                    GeminiLiveProtocol.setupMessage(
                        model = model,
                        systemInstruction = systemInstruction,
                        voiceName = voiceName,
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
                webSocket.close(1000, null)
                finish("closed: $code $reason")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                finish("closed: $code $reason")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val detail = buildString {
                    append(t.message ?: t.javaClass.simpleName)
                    if (response != null) append(" · HTTP ${response.code}")
                }
                finish(detail)
            }
        })
    }

    private fun handleRaw(raw: String) {
        for (ev in GeminiLiveProtocol.parseServerMessage(raw)) {
            if (ev is LiveServerEvent.SetupComplete) setupDone = true
            onEvent(ev)
        }
    }

    private fun finish(reason: String?) {
        if (closed) return
        closed = true
        onClosed(reason)
    }

    private fun send(payload: String): Boolean {
        if (closed) return false
        val ws = socket ?: return false
        if (!opened) return false
        return runCatching { ws.send(payload) }.getOrDefault(false)
    }

    override fun sendAudio(pcm16: ByteArray): Boolean = send(GeminiLiveProtocol.realtimeAudio(pcm16))
    override fun sendAudioStreamEnd(): Boolean = send(GeminiLiveProtocol.audioStreamEnd())
    override fun sendFrame(jpeg: ByteArray): Boolean = send(GeminiLiveProtocol.realtimeVideoFrame(jpeg))
    override fun sendText(text: String): Boolean = send(GeminiLiveProtocol.clientTextTurn(text))
    fun sendRealtimeText(text: String): Boolean = send(GeminiLiveProtocol.realtimeText(text))
    override fun sendToolResponse(id: String, name: String, responseJson: String): Boolean =
        send(GeminiLiveProtocol.toolResponse(id, name, org.json.JSONObject(responseJson)))

    override fun close() {
        val ws = socket
        if (ws != null) runCatching { ws.close(1000, "bye") }
        finish("kullanıcı kapattı")
        runCatching { client.dispatcher.executorService.shutdown() }
    }
}
