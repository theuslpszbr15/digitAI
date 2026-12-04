package com.harnessmobile.app.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArrayBuilder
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

/**
 * Chat Completions client for every OpenAI-compatible API:
 * OpenAI, DeepSeek, Groq, GitHub Models, OpenRouter, Gemini (OpenAI endpoint), Ollama, LM Studio...
 */
class OpenAiCompatibleClient(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val supportsVision: Boolean,
    private val extraHeaders: Map<String, String> = emptyMap(),
    /** Sent as `reasoning_effort` when set; dropped automatically if the provider rejects it. */
    private val reasoningEffort: String? = null,
    private val http: OkHttpClient = defaultHttpClient,
) : LlmClient {

    @Volatile
    private var sendReasoning = reasoningEffort != null

    override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply {
        val headers = buildMap {
            if (apiKey.isNotBlank()) put("Authorization", "Bearer $apiKey")
            putAll(extraHeaders)
        }
        val url = "${baseUrl.trimEnd('/')}/chat/completions"
        val response = try {
            http.postJson(url, headers, buildRequest(system, messages, tools))
        } catch (e: LlmException) {
            if (!sendReasoning || e.statusCode != 400 || e.message?.contains("reasoning", ignoreCase = true) != true) throw e
            sendReasoning = false
            http.postJson(url, headers, buildRequest(system, messages, tools))
        }
        return parseResponse(response)
    }

    override suspend fun listModels(): List<String> {
        val headers = buildMap {
            if (apiKey.isNotBlank()) put("Authorization", "Bearer $apiKey")
            putAll(extraHeaders)
        }
        val base = baseUrl.trimEnd('/')
        // GitHub Models lists its catalog at a separate path.
        val url = if (base.contains("models.github.ai")) "https://models.github.ai/catalog/models" else "$base/models"
        return parseModelIds(http.getJson(url, headers))
    }

    fun buildRequest(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): JsonObject = buildJsonObject {
        put("model", model)
        if (sendReasoning) put("reasoning_effort", reasoningEffort)
        put("messages", buildMessages(system, messages))
        if (tools.isNotEmpty()) {
            putJsonArray("tools") {
                tools.forEach { tool ->
                    addJsonObject {
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", tool.name)
                            put("description", tool.description)
                            put("parameters", tool.parameters)
                        }
                    }
                }
            }
            put("tool_choice", "auto")
        }
    }

    private fun buildMessages(system: String, messages: List<ChatMessage>): JsonArray = buildJsonArray {
        addJsonObject { put("role", "system"); put("content", system) }
        // Tool messages cannot carry images in this API, so screenshots are forwarded in a user message after the tool batch.
        val pendingImages = mutableListOf<ImageData>()
        fun flushImages() {
            if (pendingImages.isEmpty()) return
            addJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    addJsonObject { put("type", "text"); put("text", "Captura de tela retornada pela ferramenta:") }
                    pendingImages.forEach { addImage(it) }
                }
            }
            pendingImages.clear()
        }
        for (message in messages) {
            if (message !is ChatMessage.ToolResult) flushImages()
            when (message) {
                is ChatMessage.User -> addJsonObject {
                    put("role", "user")
                    val images = if (supportsVision) message.images else emptyList()
                    if (images.isEmpty()) {
                        put("content", message.text)
                    } else {
                        putJsonArray("content") {
                            addJsonObject { put("type", "text"); put("text", message.text) }
                            images.forEach { addImage(it) }
                        }
                    }
                }
                is ChatMessage.Assistant -> addJsonObject {
                    put("role", "assistant")
                    if (message.text.isNullOrEmpty()) put("content", JsonNull) else put("content", message.text)
                    if (message.toolCalls.isNotEmpty()) {
                        putJsonArray("tool_calls") {
                            message.toolCalls.forEach { call ->
                                addJsonObject {
                                    put("id", call.id)
                                    put("type", "function")
                                    putJsonObject("function") {
                                        put("name", call.name)
                                        put("arguments", call.arguments.toString())
                                    }
                                }
                            }
                        }
                    }
                }
                is ChatMessage.ToolResult -> {
                    addJsonObject {
                        put("role", "tool")
                        put("tool_call_id", message.callId)
                        put("content", message.content)
                    }
                    if (message.image != null && supportsVision) pendingImages += message.image
                }
            }
        }
        flushImages()
    }

    private fun JsonArrayBuilder.addImage(image: ImageData) {
        addJsonObject {
            put("type", "image_url")
            putJsonObject("image_url") { put("url", "data:${image.mimeType};base64,${image.base64}") }
        }
    }

    fun parseResponse(response: JsonObject): LlmReply {
        val choices = response["choices"] as? JsonArray
        val message = choices?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
            ?: throw LlmException("Resposta sem 'choices': ${response.toString().take(300)}")
        val text = (message["content"] as? JsonPrimitive)?.contentOrNull
        val toolCalls = (message["tool_calls"] as? JsonArray)?.mapIndexed { index, element ->
            val obj = element.jsonObject
            val function = obj["function"]!!.jsonObject
            ToolCall(
                id = (obj["id"] as? JsonPrimitive)?.contentOrNull ?: "call_$index",
                name = function["name"]!!.jsonPrimitive.content,
                arguments = when (val args = function["arguments"]) {
                    is JsonObject -> args
                    is JsonPrimitive -> parseArguments(args.contentOrNull)
                    else -> JsonObject(emptyMap())
                },
            )
        }.orEmpty()
        return LlmReply(text?.takeIf { it.isNotBlank() }, toolCalls)
    }
}
