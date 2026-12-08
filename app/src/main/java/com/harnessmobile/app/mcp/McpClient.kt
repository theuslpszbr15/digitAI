package com.harnessmobile.app.mcp

import com.harnessmobile.app.llm.ImageData
import com.harnessmobile.app.tools.Tool
import com.harnessmobile.app.tools.ToolException
import com.harnessmobile.app.tools.ToolGroups
import com.harnessmobile.app.tools.ToolOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@Serializable
data class McpServer(val name: String, val url: String, val secret: String? = null)

data class McpToolInfo(val name: String, val description: String, val inputSchema: JsonObject)

/** Minimal MCP client over Streamable HTTP (JSON or SSE responses), enough for tools/list and tools/call. */
class McpClient(
    private val url: String,
    private val headers: Map<String, String> = emptyMap(),
    private val http: OkHttpClient = defaultClient,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val ids = AtomicInteger()
    private val initLock = Mutex()
    private var sessionId: String? = null
    private var initialized = false

    suspend fun listTools(): List<McpToolInfo> {
        val tools = mutableListOf<McpToolInfo>()
        var cursor: String? = null
        do {
            val result = request("tools/list", cursor?.let { c -> buildJsonObject { put("cursor", c) } })
            (result["tools"] as? JsonArray)?.forEach { el ->
                val o = el.jsonObject
                tools += McpToolInfo(
                    name = (o["name"] as JsonPrimitive).content,
                    description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    inputSchema = o["inputSchema"] as? JsonObject ?: buildJsonObject { put("type", "object") },
                )
            }
            cursor = (result["nextCursor"] as? JsonPrimitive)?.contentOrNull
        } while (cursor != null && tools.size < 500)
        return tools
    }

    suspend fun callTool(name: String, arguments: JsonObject): ToolOutput {
        val result = request("tools/call", buildJsonObject { put("name", name); put("arguments", arguments) })
        val texts = mutableListOf<String>()
        var image: ImageData? = null
        (result["content"] as? JsonArray)?.forEach { el ->
            val o = el.jsonObject
            when ((o["type"] as? JsonPrimitive)?.contentOrNull) {
                "text" -> (o["text"] as? JsonPrimitive)?.contentOrNull?.let { texts += it }
                "image" -> if (image == null) image = ImageData(
                    (o["data"] as JsonPrimitive).content,
                    (o["mimeType"] as? JsonPrimitive)?.contentOrNull ?: "image/png",
                )
                "resource" -> texts += o["resource"].toString().take(4000)
                else -> texts += o.toString().take(2000)
            }
        }
        result["structuredContent"]?.takeIf { texts.isEmpty() }?.let { texts += it.toString() }
        val text = texts.joinToString("\n").ifEmpty { "(sem conteúdo)" }
        if ((result["isError"] as? JsonPrimitive)?.booleanOrNull == true) throw ToolException(text)
        return ToolOutput(text, image)
    }

    private suspend fun ensureInitialized() = initLock.withLock {
        if (initialized) return@withLock
        send(
            "initialize",
            buildJsonObject {
                put("protocolVersion", PROTOCOL)
                putJsonObject("capabilities") {}
                putJsonObject("clientInfo") { put("name", "digit"); put("version", "0.2.0") }
            },
            expectResponse = true,
        )
        send("notifications/initialized", null, expectResponse = false)
        initialized = true
    }

    private suspend fun request(method: String, params: JsonObject?): JsonObject {
        ensureInitialized()
        return try {
            send(method, params, expectResponse = true)!!
        } catch (e: SessionExpired) {
            initLock.withLock { initialized = false; sessionId = null }
            ensureInitialized()
            send(method, params, expectResponse = true)!!
        }
    }

    private class SessionExpired : Exception()

    private suspend fun send(method: String, params: JsonObject?, expectResponse: Boolean): JsonObject? = withContext(Dispatchers.IO) {
        val id = if (expectResponse) ids.incrementAndGet() else null
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            if (id != null) put("id", id)
            put("method", method)
            if (params != null) put("params", params)
        }
        val builder = Request.Builder().url(url)
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", PROTOCOL)
            .post(body.toString().toRequestBody(JSON))
        headers.forEach { (k, v) -> builder.header(k, v) }
        sessionId?.let { builder.header("Mcp-Session-Id", it) }
        val response = try {
            http.newCall(builder.build()).execute()
        } catch (e: Exception) {
            throw ToolException("MCP inacessível: ${e.message}")
        }
        response.use { res ->
            res.header("Mcp-Session-Id")?.let { sessionId = it }
            // A server that forgot our session answers 404; reconnect once.
            if (res.code == 404 && sessionId != null && method != "initialize") throw SessionExpired()
            if (!res.isSuccessful) throw ToolException("MCP HTTP ${res.code}: ${res.body?.string().orEmpty().take(300)}")
            if (id == null) return@withContext null
            val text = res.body?.string().orEmpty()
            val message = if (res.header("Content-Type").orEmpty().contains("text/event-stream")) {
                parseSse(text).firstOrNull { (it["id"] as? JsonPrimitive)?.contentOrNull == id.toString() }
            } else {
                runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            } ?: throw ToolException("MCP: resposta sem resultado para $method")
            (message["error"] as? JsonObject)?.let {
                throw ToolException("MCP: ${(it["message"] as? JsonPrimitive)?.contentOrNull ?: it}")
            }
            message["result"] as? JsonObject ?: JsonObject(emptyMap())
        }
    }

    private fun parseSse(text: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        val data = StringBuilder()
        fun flush() {
            if (data.isNotEmpty()) runCatching { out += json.parseToJsonElement(data.toString()).jsonObject }
            data.clear()
        }
        text.lineSequence().forEach { line ->
            when {
                line.startsWith("data:") -> {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.removePrefix("data:").trimStart())
                }
                line.isBlank() -> flush()
            }
        }
        flush()
        return out
    }

    companion object {
        const val PROTOCOL = "2025-03-26"
        private val JSON = "application/json".toMediaType()
        private val defaultClient by lazy {
            com.harnessmobile.app.net.CleartextGuard.install(OkHttpClient.Builder()).connectTimeout(15, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
        }
    }
}

/** Wraps a server's tools as Digit tools named mcp_<server>__<tool> (64 chars max, as providers require). */
suspend fun mcpTools(server: McpServer, client: McpClient): List<Tool> {
    val prefix = "mcp_" + safeName(server.name).take(20) + "__"
    return client.listTools().map { info ->
        object : Tool {
            override val name = (prefix + safeName(info.name)).take(64)
            override val description = "[MCP ${server.name}] ${info.description}".take(1000)
            override val parameters = normalizeSchema(info.inputSchema)
            override val group = ToolGroups.MCP
            // Remote tools can do anything; they follow the user's confirmation setting.
            override fun needsApproval(args: JsonObject) = true
            override suspend fun execute(args: JsonObject) = client.callTool(info.name, args)
        }
    }
}

internal fun safeName(s: String) = s.replace(Regex("[^A-Za-z0-9_-]"), "_")

private fun normalizeSchema(schema: JsonObject): JsonObject {
    if ((schema["type"] as? JsonPrimitive)?.contentOrNull == "object" && schema["properties"] != null) return schema
    return JsonObject(schema + mapOf("type" to JsonPrimitive("object"), "properties" to (schema["properties"] ?: JsonObject(emptyMap()))))
}
