package com.harnessmobile.app.llm

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingTest {
    private fun sse(vararg events: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: $it\n\n" })

    private val ping = listOf(ChatMessage.User("oi"))

    @Test
    fun `openai text arrives in pieces and tool calls are reassembled`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                sse(
                    """{"choices":[{"delta":{"role":"assistant","content":"Vou "}}]}""",
                    """{"choices":[{"delta":{"content":"abrir."}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"open_app","arguments":""}}]}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"app\":"}}]}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"Maps\"}"}}]}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"index":1,"id":"c2","function":{"name":"wait","arguments":"{\"seconds\":1}"}}]}}]}""",
                    """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
                    "[DONE]",
                ),
            )
            val pieces = mutableListOf<String>()
            val client = OpenAiCompatibleClient(server.url("/v1").toString(), "k", "m", false)
            val reply = client.completeStreaming("s", ping, emptyList()) { pieces += it }

            assertEquals(listOf("Vou ", "abrir."), pieces)
            assertEquals("Vou abrir.", reply.text)
            assertEquals(listOf("open_app", "wait"), reply.toolCalls.map { it.name })
            assertEquals("Maps", reply.toolCalls[0].arguments["app"].toString().trim('"'))
            assertTrue(server.takeRequest().body.readUtf8().contains("\"stream\":true"))
        }
    }

    @Test
    fun `a model that rejects the tool role gets the history as plain turns`() = runTest {
        MockWebServer().use { server ->
            val bodies = mutableListOf<String>()
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val body = request.body.readUtf8().also { bodies += it }
                    return if ("\"role\":\"tool\"" in body || "\"tool_calls\"" in body)
                        MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Conversation roles must alternate user/assistant"}}""")
                    else MockResponse().setBody("""{"choices":[{"message":{"content":"lanterna apagada"}}]}""")
                }
            }
            val call = ToolCall("c1", "flashlight", kotlinx.serialization.json.JsonObject(mapOf("on" to kotlinx.serialization.json.JsonPrimitive(true))))
            val history = listOf(
                ChatMessage.User("ligue e desligue a lanterna"),
                ChatMessage.Assistant(null, listOf(call)),
                ChatMessage.ToolResult("c1", "flashlight", "Lanterna ligada"),
            )
            val client = OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false)

            assertEquals("lanterna apagada", client.complete("s", history, emptyList()).text)
            val retry = bodies.last()
            assertTrue(retry.contains("Lanterna ligada") && retry.contains("[ferramenta flashlight"))

            val before = server.requestCount
            client.complete("s", history, emptyList())
            assertEquals("remembered: no second rejected attempt", before + 1, server.requestCount)
        }
    }

    @Test
    fun `a 400 without tool results is not retried`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("bad"))
            val error = runCatching { OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false).complete("s", ping, emptyList()) }.exceptionOrNull()
            assertTrue(error is LlmException)
            assertEquals(1, server.requestCount)
        }
    }

    @Test
    fun `cancelling a request that is waiting for the server returns promptly`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
            val client = OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false)
            val started = System.currentTimeMillis()
            kotlinx.coroutines.runBlocking {
                val job = launch(kotlinx.coroutines.Dispatchers.Default) { client.completeStreaming("s", ping, emptyList()) {} }
                kotlinx.coroutines.delay(400)
                kotlinx.coroutines.withTimeout(5_000) { job.cancelAndJoin() }
            }
            assertTrue("cancel levou ${System.currentTimeMillis() - started} ms", System.currentTimeMillis() - started < 5_000)
        }
    }

    @Test
    fun `gemini style chunks without index become separate calls`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                sse(
                    """{"choices":[{"delta":{"tool_calls":[{"id":"a","function":{"name":"read_screen","arguments":"{}"}}]}}]}""",
                    """{"choices":[{"delta":{"tool_calls":[{"id":"b","function":{"name":"device_info","arguments":"{}"}}]}}]}""",
                    "[DONE]",
                ),
            )
            val reply = OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false).completeStreaming("s", ping, emptyList()) {}
            assertEquals(listOf("read_screen", "device_info"), reply.toolCalls.map { it.name })
        }
    }

    @Test
    fun `a server that ignores streaming still works`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"choices":[{"message":{"content":"inteiro"}}]}"""))
            val pieces = mutableListOf<String>()
            val reply = OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false).completeStreaming("s", ping, emptyList()) { pieces += it }
            assertEquals("inteiro", reply.text)
            assertEquals(listOf("inteiro"), pieces)
        }
    }

    @Test
    fun `rejected streaming falls back to a normal request`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"stream not supported"}}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"ok"}}]}"""))
            val reply = OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false).completeStreaming("s", ping, emptyList()) {}
            assertEquals("ok", reply.text)
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun `overload is retried before any text arrives`() = runTest {
        RETRY_DELAYS_MS = longArrayOf(1, 1, 1)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503).setBody("busy"))
            server.enqueue(sse("""{"choices":[{"delta":{"content":"voltei"}}]}""", "[DONE]"))
            val reply = OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false).completeStreaming("s", ping, emptyList()) {}
            assertEquals("voltei", reply.text)
        }
    }

    @Test
    fun `an error event in the middle of the stream is reported`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(sse("""{"choices":[{"delta":{"content":"a"}}]}""", """{"error":{"message":"quota exceeded"}}"""))
            val error = runCatching {
                OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false).completeStreaming("s", ping, emptyList()) {}
            }.exceptionOrNull()
            assertTrue(error is LlmException && error.message!!.contains("quota exceeded"))
        }
    }

    @Test
    fun `anthropic stream builds text and tool input from deltas`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                sse(
                    """{"type":"message_start","message":{}}""",
                    """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
                    """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Abrindo "}}""",
                    """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"agora"}}""",
                    """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"t1","name":"open_app","input":{}}}""",
                    """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"app\":"}}""",
                    """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"\"YouTube\"}"}}""",
                    """{"type":"message_stop"}""",
                ),
            )
            val pieces = mutableListOf<String>()
            val reply = AnthropicClient(server.url("/").toString(), "k", "claude").completeStreaming("s", ping, emptyList()) { pieces += it }
            assertEquals("Abrindo agora", reply.text)
            assertEquals("t1", reply.toolCalls.single().id)
            assertEquals("YouTube", reply.toolCalls.single().arguments["app"].toString().trim('"'))
            val request = server.takeRequest()
            assertEquals("/v1/messages", request.path)
            assertTrue(request.body.readUtf8().contains("\"stream\":true"))
        }
    }
}
