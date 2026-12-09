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

/** Per-provider wire tweaks; the defaults reproduce plain OpenAI Chat Completions. */
data class OpenAiTuning(
    val thinkingFormat: String = "openai",
    val effortMap: Map<String, String> = emptyMap(),
    val maxTokens: Int = 0,
    val maxTokensField: String = "",
    val systemRole: String = "system",
    val replayReasoning: Boolean = false,
    val retries: Int = 3,
)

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
    /** Thinking level to send (see [Reasoning]); dropped automatically if the provider rejects it. */
    private val reasoningEffort: String? = null,
    private val http: OkHttpClient = defaultHttpClient,
    private val tuning: OpenAiTuning = OpenAiTuning(),
) : LlmClient {

    @Volatile
    private var sendReasoning = reasoningEffort != null

    private fun authHeaders() = buildMap {
        if (apiKey.isNotBlank()) put("Authorization", "Bearer $apiKey")
        putAll(extraHeaders)
    }

    private val chatUrl get() = "${baseUrl.trimEnd('/')}/chat/completions"

    /**
     * Cleared once the provider refuses an image (text-only model on a provider marked "Enxerga imagens", e.g. NVIDIA
     * "multimodal processing is not enabled", Groq "content must be a string"): from then on screenshots stay out.
     */
    @Volatile
    private var imagesAccepted = true
    private val sendImages get() = supportsVision && imagesAccepted

    /** Called once when images are dropped, so the app can switch "Enxerga imagens" off for this provider. */
    @Volatile
    var onImagesRejected: (() -> Unit)? = null

    /** Set once a provider refuses the `tool` role: the history is then sent as plain user/assistant text. */
    @Volatile
    private var flatTools = false

    /**
     * Runs [block]; if the provider rejects the thinking fields, or a history that has tool results (strict chat templates
     * accept only alternating user/assistant turns), changes the request for good and runs [block] again.
     */
    private suspend fun <T> withCompatFallback(messages: List<ChatMessage>, block: suspend () -> T): T {
        var tries = 0
        while (true) {
            try {
                return compat(messages, block)
            } catch (e: LlmException) {
                // A malformed tool call (Groq: "Parsing failed", "tool call validation failed") is a one-off sampling error.
                if (isBadGeneration(e) && tries++ < 2) continue
                throw e
            }
        }
    }

    private suspend fun <T> compat(messages: List<ChatMessage>, block: suspend () -> T): T = try {
        block()
    } catch (e: LlmException) {
        val msg = e.message.orEmpty()
        val rejected = listOf("reasoning", "thinking", "effort").any { msg.contains(it, ignoreCase = true) }
        val badRequest = e.statusCode == 400 || e.statusCode == 422
        when {
            isBadGeneration(e) -> throw e
            badRequest && sendImages && hasImages(messages) && isImageRejection(msg) -> {
                imagesAccepted = false
                runCatching { onImagesRejected?.invoke() }
                block()
            }
            sendReasoning && e.statusCode == 400 && rejected -> { sendReasoning = false; block() }
            badRequest && !flatTools && messages.any { it is ChatMessage.ToolResult } -> { flatTools = true; block() }
            else -> throw e
        }
    }

    private fun hasImages(messages: List<ChatMessage>) = messages.any {
        (it is ChatMessage.ToolResult && it.image != null) || (it is ChatMessage.User && it.images.isNotEmpty())
    }

    private fun isImageRejection(msg: String) = OpenAiCompatibleClient.isImageRejection(msg)

    private fun isBadGeneration(e: LlmException): Boolean = e.statusCode == 400 &&
        listOf("failed_generation", "tool_use_failed", "parsing failed", "tool call validation failed", "could not be parsed")
            .any { e.message.orEmpty().contains(it, ignoreCase = true) }

    override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply =
        parseResponse(withCompatFallback(messages) { http.postJson(chatUrl, authHeaders(), buildRequest(system, messages, tools), tuning.retries) })

    override suspend fun completeStreaming(
        system: String,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): LlmReply {
        val stream = OpenAiStream(onText, tuning.replayReasoning)
        var plain: JsonObject? = null
        try {
            withCompatFallback(messages) {
                http.streamSse(
                    chatUrl, authHeaders(), JsonObject(buildRequest(system, messages, tools) + ("stream" to JsonPrimitive(true))),
                    onData = stream::feed,
                    onBody = { plain = runCatching { LlmJson.parseToJsonElement(it).jsonObject }.getOrNull() },
                    maxRetries = tuning.retries,
                )
            }
        } catch (e: LlmException) {
            // A provider that does not support streaming for this model: use the normal request.
            if (e.statusCode in NO_STREAM && !stream.started && !isBadGeneration(e)) return complete(system, messages, tools).also { r -> r.text?.let(onText) }
            throw e
        }
        plain?.let { return parseResponse(it).also { r -> r.text?.let(onText) } }
        return stream.result()
    }

    override suspend fun listModels(): List<String> {
        val base = baseUrl.trimEnd('/')
        // GitHub Models lists its catalog at a separate path.
        val url = if (base.contains("models.github.ai")) "https://models.github.ai/catalog/models" else "$base/models"
        return parseModelIds(http.getJson(url, authHeaders()))
    }

    companion object {
        private val NO_STREAM = setOf(400, 404, 405, 415, 422, 501)

        /** Phrases providers use when a model cannot take images at all; a bare "image" is not enough (size, format…). */
        private val IMAGE_UNSUPPORTED = listOf(
            "multimodal", "does not support image", "doesn't support image", "do not support image", "not support vision",
            "images are not supported", "image input is not supported", "image inputs are not supported", "not a vision model",
            "vision is not supported", "content must be a string", "media could not be", "image_url is not supported",
            "unsupported content type: image", "invalid content type. image_url", "unknown variant `image_url`", "unknown variant image_url",
        )

        /** Image problems that a text-only fallback would hide: the model does see images, this one is just bad. */
        private val IMAGE_FIXABLE = listOf("too large", "too big", "exceeds", "dimension", "resolution", "invalid base64", "could not decode", "corrupt")

        fun isImageRejection(msg: String): Boolean {
            val m = msg.lowercase()
            return IMAGE_UNSUPPORTED.any { it in m } && IMAGE_FIXABLE.none { it in m }
        }
    }

    fun buildRequest(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): JsonObject = buildJsonObject {
        put("model", model)
        if (sendReasoning) Reasoning.params(tuning.thinkingFormat, reasoningEffort, tuning.effortMap).forEach { (k, v) -> put(k, v) }
        if (tuning.maxTokens > 0 && tuning.maxTokensField.isNotBlank()) put(tuning.maxTokensField, tuning.maxTokens)
        put("messages", buildMessages(system, if (flatTools) flattenTools(messages) else messages))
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

    /** Turns tool calls and results into ordinary turns, merging neighbours so roles keep alternating. */
    private fun flattenTools(messages: List<ChatMessage>): List<ChatMessage> {
        val out = mutableListOf<ChatMessage>()
        val names = messages.filterIsInstance<ChatMessage.Assistant>().flatMap { it.toolCalls }.associate { it.id to it.name }
        for (m in messages) {
            val next: ChatMessage = when (m) {
                is ChatMessage.Assistant -> {
                    if (m.toolCalls.isEmpty()) m
                    else {
                        val calls = m.toolCalls.joinToString("\n") { "[ferramenta ${it.name} ${it.arguments}]" }
                        ChatMessage.Assistant(listOfNotNull(m.text?.takeIf { it.isNotBlank() }, calls).joinToString("\n"), emptyList())
                    }
                }
                is ChatMessage.ToolResult -> ChatMessage.User(
                    "[resultado de ${names[m.callId] ?: m.name}] ${m.content.ifBlank { "(sem saída)" }}",
                    if (m.image != null && sendImages) listOf(m.image) else emptyList(),
                )
                is ChatMessage.User -> m
            }
            val last = out.lastOrNull()
            if (last is ChatMessage.User && next is ChatMessage.User && last.images.isEmpty() && next.images.isEmpty()) {
                out[out.lastIndex] = ChatMessage.User(last.text + "\n" + next.text)
            } else out += next
        }
        return out
    }

    private fun buildMessages(system: String, messages: List<ChatMessage>): JsonArray = buildJsonArray {
        addJsonObject { put("role", tuning.systemRole); put("content", system) }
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
                    val images = if (sendImages) message.images else emptyList()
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
                    // Thinking models that demand their reasoning back reject a history without the field, so send "" when it is missing.
                    if (tuning.replayReasoning) put("reasoning_content", message.reasoning.orEmpty())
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
                    if (message.image != null && sendImages) pendingImages += message.image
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
        return LlmReply(
            text?.takeIf { it.isNotBlank() }, toolCalls,
            if (tuning.replayReasoning) Reasoning.textOf(message) else null,
            usageOf(response),
        )
    }
}
