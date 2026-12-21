package com.openminis.app.agent

import com.openminis.app.data.model.AgentContentPart
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.LLMModel
import com.openminis.app.data.model.LLMStreamChunk
import com.openminis.app.provider.openai.OpenAIProvider
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [T-fake-provider-tool-loop] Sahte sağlayıcıyla 5 adımlık araç döngüsü
 * entegrasyon testi (gerçek HTTP + gerçek SSE ayrıştırma, sahte LLM).
 *
 * MockWebServer sırayla 4 araç çağrısı (tool_call) ve tek bir son metin
 * döndürür. Döngü, uygulamanın ajan turunda yaptığının aynısını yapar:
 * streamMessage → ToolCallComplete yakala → tool sonucunu geçmişe ekle →
 * tekrar iste. Her turda istek gövdesinde önceki araç sonucunun gittiğini
 * doğrular. Ağ/cihaz gerektirmez; CI'da JVM'de koşar.
 */
class FakeProviderToolLoopTest {

    private lateinit var server: MockWebServer
    private lateinit var provider: OpenAIProvider

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        provider = OpenAIProvider(
            apiKey = "test-key",
            model = LLMModel.gpt4oMini,
            basePath = server.url("/").toString().trimEnd('/'),
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun toolCallSse(index: Int): String = buildString {
        appendLine("data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"tool_calls\":[{\"index\":0,\"id\":\"call_$index\",\"type\":\"function\",\"function\":{\"name\":\"shell_execute\",\"arguments\":\"\"}}]}}]}")
        appendLine()
        appendLine("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"{\\\"command\\\":\\\"echo step $index\\\"}\"}}]}}]}")
        appendLine()
        appendLine("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}")
        appendLine()
        appendLine("data: [DONE]")
        appendLine()
    }

    private fun finalTextSse(text: String): String = buildString {
        appendLine("data: {\"choices\":[{\"delta\":{\"content\":\"$text\"}}]}")
        appendLine()
        appendLine("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}")
        appendLine()
        appendLine("data: [DONE]")
        appendLine()
    }

    @Test
    fun `five step tool loop with a fake provider`() = runBlocking {
        for (i in 1..4) {
            server.enqueue(
                MockResponse().setBody(toolCallSse(i)).setHeader("Content-Type", "text/event-stream")
            )
        }
        server.enqueue(
            MockResponse().setBody(finalTextSse("done after 5 steps")).setHeader("Content-Type", "text/event-stream")
        )

        val history = ArrayList<LLMMessage>()
        history += LLMMessage(LLMMessage.Role.USER, "run the steps")
        var toolCalls = 0
        var finalText = ""
        var requests = 0

        while (requests < 6) {
            val chunks = provider.streamMessage(history, null, 1024).toList()
            requests++
            val call = chunks.filterIsInstance<LLMStreamChunk.ToolCallComplete>().firstOrNull()
            if (call == null) {
                finalText = chunks.filterIsInstance<LLMStreamChunk.Text>().joinToString("") { it.text }
                break
            }
            toolCalls++
            assertEquals("call_$toolCalls", call.id)
            assertEquals("shell_execute", call.name)
            assertEquals("echo step $toolCalls", call.args.getString("command"))
            history += LLMMessage(
                LLMMessage.Role.ASSISTANT,
                "",
                contentParts = listOf(
                    AgentContentPart.ToolUse.fromInputJson(call.id, call.name, call.args.toString())
                ),
            )
            history += LLMMessage(
                LLMMessage.Role.USER,
                "",
                contentParts = listOf(AgentContentPart.ToolResult(call.id, call.name, "step-$toolCalls-ok")),
            )
        }

        assertEquals(4, toolCalls)
        assertEquals(5, requests)
        assertEquals("done after 5 steps", finalText)

        // the last request must carry the previous tool results (loop actually fed back)
        val bodies = (0 until server.requestCount).map { server.takeRequest().body.readUtf8() }
        assertEquals(5, bodies.size)
        val last = JSONObject(bodies.last())
        val messages = last.getJSONArray("messages")
        val toolMessages = (0 until messages.length()).map { messages.getJSONObject(it) }
            .filter { it.optString("role") == "tool" }
        assertEquals(4, toolMessages.size)
        assertTrue(toolMessages.any { it.toString().contains("step-1-ok") })
    }
}
