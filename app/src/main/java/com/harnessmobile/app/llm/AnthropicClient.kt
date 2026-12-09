package com.harnessmobile.app.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient

/** Native Anthropic Messages API client (Claude). */
class AnthropicClient(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val supportsVision: Boolean = true,
    private val maxTokens: Int = 4096,
    private val extraHeaders: Map<String, String> = emptyMap(),
    private val retries: Int = 3,
    private val http: OkHttpClient = defaultHttpClient,
) : LlmClient {

    private val headers get() = mapOf("x-api-key" to apiKey, "anthropic-version" to "2023-06-01") + extraHeaders

    override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply {
        val response = http.postJson("${baseUrl.trimEnd('/')}/v1/messages", headers, buildRequest(system, messages, tools), retries)
        return parseResponse(response)
    }

    override suspend fun listModels(): List<String> =
        parseModelIds(http.getJson("${baseUrl.trimEnd('/')}/v1/models?limit=100", headers))

    override suspend fun completeStreaming(
        system: String,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): LlmReply {
        val stream = AnthropicStream(onText)
        var plain: JsonObject? = null
        try {
            http.streamSse(
                "${baseUrl.trimEnd('/')}/v1/messages", headers,
                JsonObject(buildRequest(system, messages, tools) + ("stream" to JsonPrimitive(true))),
                onData = stream::feed,
                onBody = { plain = runCatching { LlmJson.parseToJsonElement(it).jsonObject }.getOrNull() },
                maxRetries = retries,
            )
        } catch (e: LlmException) {
            if (e.statusCode in setOf(400, 404, 405, 415, 422, 501) && !stream.started) {
                return complete(system, messages, tools).also { r -> r.text?.let(onText) }
            }
            throw e
        }
        plain?.let { return parseResponse(it).also { r -> r.text?.let(onText) } }
        return stream.result()
    }

    fun buildRequest(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", maxTokens)
        put("system", system)
        put("messages", buildMessages(messages))
        if (tools.isNotEmpty()) {
            putJsonArray("tools") {
                tools.forEach { tool ->
                    addJsonObject {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("input_schema", tool.parameters)
                    }
                }
            }
        }
    }

    private fun buildMessages(messages: List<ChatMessage>): JsonArray = buildJsonArray {
        // Consecutive tool results must be grouped in a single user turn.
        var toolBatch = mutableListOf<ChatMessage.ToolResult>()
        fun flushTools() {
            if (toolBatch.isEmpty()) return
            val batch = toolBatch
            addJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    batch.forEach { result ->
                        addJsonObject {
                            put("type", "tool_result")
                            put("tool_use_id", result.callId)
                            if (result.isError) put("is_error", true)
                            putJsonArray("content") {
                                addJsonObject { put("type", "text"); put("text", result.content.ifEmpty { "(vazio)" }) }
                                if (result.image != null && supportsVision) addImage(result.image)
                            }
                        }
                    }
                }
            }
            toolBatch = mutableListOf()
        }
        for (message in messages) {
            if (message is ChatMessage.ToolResult) {
                toolBatch += message
                continue
            }
            flushTools()
            when (message) {
                is ChatMessage.User -> addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject { put("type", "text"); put("text", message.text) }
                        if (supportsVision) message.images.forEach { addImage(it) }
                    }
                }
                is ChatMessage.Assistant -> addJsonObject {
                    put("role", "assistant")
                    putJsonArray("content") {
                        if (!message.text.isNullOrBlank()) addJsonObject { put("type", "text"); put("text", message.text) }
                        message.toolCalls.forEach { call ->
                            addJsonObject {
                                put("type", "tool_use")
                                put("id", call.id)
                                put("name", call.name)
                                put("input", call.arguments)
                            }
                        }
                    }
                }
                is ChatMessage.ToolResult -> Unit
            }
        }
        flushTools()
    }

    private fun JsonArrayBuilder.addImage(image: ImageData) {
        addJsonObject {
            put("type", "image")
            putJsonObject("source") {
                put("type", "base64")
                put("media_type", image.mimeType)
                put("data", image.base64)
            }
        }
    }

    fun parseResponse(response: JsonObject): LlmReply {
        val content = response["content"] as? JsonArray
            ?: throw LlmException("Resposta sem 'content': ${response.toString().take(300)}")
        val texts = mutableListOf<String>()
        val calls = mutableListOf<ToolCall>()
        content.forEach { element ->
            val block = element.jsonObject
            when ((block["type"] as? JsonPrimitive)?.contentOrNull) {
                "text" -> block["text"]?.jsonPrimitive?.contentOrNull?.let { texts += it }
                "tool_use" -> calls += ToolCall(
                    id = block["id"]!!.jsonPrimitive.content,
                    name = block["name"]!!.jsonPrimitive.content,
                    arguments = block["input"] as? JsonObject ?: JsonObject(emptyMap()),
                )
            }
        }
        return LlmReply(texts.joinToString("\n").takeIf { it.isNotBlank() }, calls, usage = usageOf(response))
    }
}
