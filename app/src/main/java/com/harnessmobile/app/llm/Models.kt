package com.harnessmobile.app.llm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Provider-neutral conversation model; each [LlmClient] translates it to its own wire format. */
@Serializable
data class ToolCall(val id: String, val name: String, val arguments: JsonObject)

@Serializable
data class ImageData(val base64: String, val mimeType: String = "image/jpeg")

@Serializable
sealed interface ChatMessage {
    @Serializable
    @SerialName("user")
    data class User(val text: String, val images: List<ImageData> = emptyList()) : ChatMessage

    @Serializable
    @SerialName("assistant")
    data class Assistant(val text: String?, val toolCalls: List<ToolCall> = emptyList(), val reasoning: String? = null) : ChatMessage

    @Serializable
    @SerialName("tool")
    data class ToolResult(
        val callId: String,
        val name: String,
        val content: String,
        val image: ImageData? = null,
        val isError: Boolean = false,
    ) : ChatMessage
}

data class ToolSpec(val name: String, val description: String, val parameters: JsonObject)

/** Tokens the provider says it billed for one call; null fields when it did not report them. */
data class TokenUsage(val input: Int, val output: Int)

data class LlmReply(val text: String?, val toolCalls: List<ToolCall>, val reasoning: String? = null, val usage: TokenUsage? = null)

/** Reads OpenAI (`prompt_tokens`/`completion_tokens`) and Anthropic (`input_tokens`/`output_tokens`) usage objects. */
internal fun usageOf(obj: kotlinx.serialization.json.JsonObject?): TokenUsage? {
    val u = obj?.get("usage") as? kotlinx.serialization.json.JsonObject ?: return null
    fun n(vararg keys: String) = keys.firstNotNullOfOrNull { (u[it] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() }
    val input = n("prompt_tokens", "input_tokens")
    val output = n("completion_tokens", "output_tokens")
    if (input == null && output == null) return null
    return TokenUsage(input ?: 0, output ?: 0)
}

class LlmException(message: String, val statusCode: Int? = null) : Exception(message)

interface LlmClient {
    suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply

    /**
     * Same as [complete] but reports text as it arrives. Clients that cannot stream
     * (or fakes in tests) fall back to emitting the finished text once.
     */
    suspend fun completeStreaming(
        system: String,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): LlmReply = complete(system, messages, tools).also { reply -> reply.text?.let(onText) }

    /** Model ids the key can use, straight from the provider. */
    suspend fun listModels(): List<String> = emptyList()
}
