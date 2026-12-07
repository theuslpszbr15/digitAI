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

data class LlmReply(val text: String?, val toolCalls: List<ToolCall>, val reasoning: String? = null)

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
