package com.harnessmobile.app.llm

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientsTest {
    private val args = JsonObject(mapOf("app" to JsonPrimitive("YouTube")))
    private val tool = ToolSpec("open_app", "abre", JsonObject(mapOf("type" to JsonPrimitive("object"))))
    private val image = ImageData("QUJD")
    private val conversation = listOf(
        ChatMessage.User("abra o youtube"),
        ChatMessage.Assistant(null, listOf(ToolCall("c1", "open_app", args), ToolCall("c2", "screenshot", JsonObject(emptyMap())))),
        ChatMessage.ToolResult("c1", "open_app", "aberto"),
        ChatMessage.ToolResult("c2", "screenshot", "img", image),
    )

    @Test
    fun `openai-compatible round trip over HTTP`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(
                    """{"choices":[{"message":{"role":"assistant","content":null,
                       "tool_calls":[{"id":"x1","type":"function","function":{"name":"open_app","arguments":"{\"app\":\"Maps\"}"}}]}}]}""",
                ),
            )
            val client = OpenAiCompatibleClient(server.url("/v1").toString(), "sk-test", "m", supportsVision = true)
            val reply = client.complete("sys", conversation, listOf(tool))

            val request = server.takeRequest()
            assertEquals("/v1/chat/completions", request.path)
            assertEquals("Bearer sk-test", request.getHeader("Authorization"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            val messages = body["messages"]!!.jsonArray
            // system, user, assistant, tool, tool, then the screenshot forwarded as a user image message
            assertEquals(listOf("system", "user", "assistant", "tool", "tool", "user"), messages.map { it.jsonObject["role"]!!.jsonPrimitive.content })
            assertTrue(messages.last().toString().contains("data:image/jpeg;base64,QUJD"))
            assertEquals("open_app", reply.toolCalls.single().name)
            assertEquals("Maps", reply.toolCalls.single().arguments["app"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun `openai-compatible drops images when the model has no vision`() {
        val body = OpenAiCompatibleClient("http://x", "", "m", supportsVision = false).buildRequest("s", conversation, emptyList())
        assertTrue(!body.toString().contains("QUJD"))
        assertTrue(body["tools"] == null)
    }

    @Test
    fun `anthropic groups consecutive tool results in one user turn`() {
        val client = AnthropicClient("http://x", "k", "claude")
        val messages = client.buildRequest("sys", conversation, listOf(tool))["messages"] as JsonArray
        assertEquals(3, messages.size)
        val results = messages[2].jsonObject["content"]!!.jsonArray
        assertEquals(listOf("c1", "c2"), results.map { it.jsonObject["tool_use_id"]!!.jsonPrimitive.content })
        assertTrue(results[1].toString().contains("\"type\":\"image\""))

        val reply = client.parseResponse(
            Json.parseToJsonElement(
                """{"content":[{"type":"text","text":"vou abrir"},{"type":"tool_use","id":"t1","name":"open_app","input":{"app":"X"}}]}""",
            ).jsonObject,
        )
        assertEquals("vou abrir", reply.text)
        assertEquals("t1", reply.toolCalls.single().id)
    }

    @Test
    fun `model lists are read from gemini, openai and github formats`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setBody(
                    """{"object":"list","data":[{"id":"models/gemini-3.8-flash"},{"id":"models/text-embedding-004"},{"id":"models/gemini-3.8-pro"}]}""",
                ),
            )
            val gemini = OpenAiCompatibleClient(server.url("/v1beta/openai").toString(), "AQ.Ab-test", "x", false)
            assertEquals(listOf("gemini-3.8-flash", "gemini-3.8-pro"), gemini.listModels())
            val request = server.takeRequest()
            assertEquals("/v1beta/openai/models", request.path)
            assertEquals("Bearer AQ.Ab-test", request.getHeader("Authorization"))
        }
        assertEquals(
            listOf("openai/gpt-4.1", "xai/grok-3"),
            parseModelIds(Json.parseToJsonElement("""{"data":[{"id":"xai/grok-3"},{"id":"openai/gpt-4.1"}]}""").jsonObject),
        )
    }

    @Test
    fun `reasoning effort is sent and dropped when the provider rejects it`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Unknown name \"reasoning_effort\""}}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            val client = OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false, reasoningEffort = "low")
            assertEquals("OK", client.complete("s", listOf(ChatMessage.User("ping")), emptyList()).text)
            assertTrue(server.takeRequest().body.readUtf8().contains("\"reasoning_effort\":\"low\""))
            assertTrue(!server.takeRequest().body.readUtf8().contains("reasoning_effort"))
        }
    }

    @Test
    fun `temporary overload errors are retried`() = runTest {
        RETRY_DELAYS_MS = longArrayOf(1, 1, 1)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503).setBody("high demand"))
            server.enqueue(MockResponse().setResponseCode(429).setBody("rate"))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            val client = OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false)
            assertEquals("OK", client.complete("s", listOf(ChatMessage.User("ping")), emptyList()).text)
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun `a malformed tool call is retried as is, without flattening the history`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"Tool call validation failed: attempted to call tool 'tap<|channel|>commentary'","code":"tool_use_failed"}}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            val client = OpenAiCompatibleClient(server.url("/").toString(), "k", "m", false)
            assertEquals("OK", client.complete("s", conversation, listOf(tool)).text)
            server.takeRequest()
            assertTrue(server.takeRequest().body.readUtf8().contains("\"role\":\"tool\""))
        }
    }

    @Test
    fun `a text-only model that refuses the screenshot gets the request again without images, and the app is told`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"message":"Received multimodal data but multimodal processing is not enabled."}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK"}}]}"""))
            server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"OK2"}}]}"""))
            val client = OpenAiCompatibleClient(server.url("/").toString(), "k", "m", supportsVision = true)
            var told = 0
            client.onImagesRejected = { told++ }
            assertEquals("OK", client.complete("s", conversation, listOf(tool)).text)
            assertTrue(server.takeRequest().body.readUtf8().contains("image_url"))
            assertTrue(!server.takeRequest().body.readUtf8().contains("image_url"))
            assertEquals("OK2", client.complete("s", conversation, listOf(tool)).text)
            assertTrue("remembered for the rest of the conversation", !server.takeRequest().body.readUtf8().contains("image_url"))
            assertEquals(1, told)
        }
    }

    @Test
    fun `http errors surface status code and body`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"invalid key"}"""))
            val client = OpenAiCompatibleClient(server.url("/").toString(), "bad", "m", false)
            val error = runCatching { client.complete("s", listOf(ChatMessage.User("oi")), emptyList()) }.exceptionOrNull() as LlmException
            assertEquals(401, error.statusCode)
            assertTrue(error.message!!.contains("invalid key"))
        }
    }
}
