package com.harnessmobile.app.mcp

import com.harnessmobile.app.tools.ToolException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class McpClientTest {
    /** Fake Streamable HTTP server: JSON for initialize/list, SSE for tools/call, session id required after init. */
    private fun server(sse: Boolean = true) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val method = body["method"]!!.jsonPrimitive.content
                val id = body["id"]?.jsonPrimitive?.content
                if (method != "initialize" && request.getHeader("Mcp-Session-Id") != "s-1") return MockResponse().setResponseCode(400)
                return when (method) {
                    "initialize" -> json(id, """{"protocolVersion":"2025-03-26","capabilities":{"tools":{}}}""").setHeader("Mcp-Session-Id", "s-1")
                    "notifications/initialized" -> MockResponse().setResponseCode(202)
                    "tools/list" -> json(id, """{"tools":[{"name":"get weather","description":"Clima","inputSchema":{"type":"object","properties":{"city":{"type":"string"}}}}]}""")
                    "tools/call" -> {
                        val city = body["params"]!!.jsonObject["arguments"]!!.jsonObject["city"]?.jsonPrimitive?.content
                        val result = if (city == null) """{"content":[{"type":"text","text":"city obrigatório"}],"isError":true}"""
                        else """{"content":[{"type":"text","text":"$city: 28°C"}]}"""
                        if (sse) MockResponse().setHeader("Content-Type", "text/event-stream")
                            .setBody("event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\ndata: {\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":$result}\n\n")
                        else json(id, result)
                    }
                    else -> json(id, null, """{"code":-32601,"message":"Method not found"}""")
                }
            }
        }
    }

    private fun json(id: String?, result: String?, error: String? = null) = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody("""{"jsonrpc":"2.0","id":$id,${if (error != null) "\"error\":$error" else "\"result\":$result"}}""")

    @Test
    fun `lists and calls tools over json and sse`() = runTest {
        server().use { s ->
            val client = McpClient(s.url("/mcp").toString(), mapOf("Authorization" to "Bearer t"))
            val tools = mcpTools(McpServer("Clima API", s.url("/mcp").toString()), client)
            assertEquals("mcp_Clima_API__get_weather", tools.single().name)
            val out = tools.single().execute(JsonObject(mapOf("city" to JsonPrimitive("SP"))))
            assertEquals("SP: 28°C", out.text)
            assertEquals("Bearer t", s.takeRequest().getHeader("Authorization"))

            val error = runCatching { tools.single().execute(JsonObject(emptyMap())) }.exceptionOrNull()
            assertTrue(error is ToolException && error.message == "city obrigatório")
        }
    }
}
