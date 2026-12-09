package com.harnessmobile.app.llm

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * "Testar modelos": two real calls per model.
 * - Tools: the model is asked to call a `ping` tool; it passes only if it does.
 * - Images: a red square is sent and the model must say its color; a model that answers without seeing it
 *   (some gateways drop images silently) or that refuses images fails.
 */
object CapabilityProbe {
    private val PING = ToolSpec(
        "ping", "Responde pong. Chame quando pedirem para testar.",
        buildJsonObject { put("type", "object"); putJsonObject("properties") {}; putJsonArray("required") {} },
    )

    /** 64×64 solid red PNG. */
    val RED_SQUARE = ImageData(
        "iVBORw0KGgoAAAANSUhEUgAAAEAAAABACAYAAACqaXHeAAAAAXNSR0IArs4c6QAAAARnQU1BAACxjwv8YQUAAAAJcEhZcwAADsMAAA7DAcdvqGQAAACLSURBVHhe7dAhAQBADIDAJVn/UN9l76kA4gySebtnNgw2DWCwaQCDTQMYbBrAYNMABpsGMNg0gMGmAQw2DWCwaQCDTQMYbBrAYNMABpsGMNg0gMGmAQw2DWCwaQCDTQMYbBrAYNMABpsGMNg0gMGmAQw2DWCwaQCDTQMYbBrAYNMABpsGMNg0gMHmA+xncfBUukEyAAAAAElFTkSuQmCC",
        "image/png",
    )

    private val RED = Regex("""vermelh|red|rojo|rouge|carmes|escarlat""", RegexOption.IGNORE_CASE)

    /**
     * [client] must be built with vision on; [imagesDropped] tells whether it fell back to text-only on its own
     * (OpenAI-compatible clients do that when the provider refuses images).
     */
    suspend fun probe(client: LlmClient, imagesDropped: () -> Boolean = { false }, timeoutMs: Long = 45_000, now: () -> Long = System::currentTimeMillis): ModelCaps {
        val started = now()
        var error: String? = null
        val tools: Boolean? = try {
            val reply = withTimeout(timeoutMs) {
                client.complete("Você está num teste automático. Chame a ferramenta ping, sem texto.", listOf(ChatMessage.User("Teste: chame ping agora.")), listOf(PING))
            }
            reply.toolCalls.any { it.name == "ping" }
        } catch (e: TimeoutCancellationException) {
            error = "Sem resposta em ${timeoutMs / 1000} s"; null
        } catch (e: LlmException) {
            val hint = ErrorHints.hintFor(e.statusCode, e.message.orEmpty())
            if (hint?.contains("ferramentas") == true) false else { error = shortError(e); null }
        }
        // A model that already failed for a reason other than tools (bad key, no balance, gone) will fail again: skip.
        val vision: Boolean? = if (error != null) null else try {
            val reply = withTimeout(timeoutMs) {
                client.complete(
                    "Responda com uma palavra.",
                    listOf(ChatMessage.User("De que cor é o quadrado na imagem? Responda só a cor.", listOf(RED_SQUARE))),
                    emptyList(),
                )
            }
            !imagesDropped() && RED.containsMatchIn(reply.text.orEmpty())
        } catch (e: TimeoutCancellationException) {
            error = "Imagem: sem resposta em ${timeoutMs / 1000} s"; null
        } catch (e: LlmException) {
            if (OpenAiCompatibleClient.isImageRejection(e.message.orEmpty())) false else { error = "Imagem: ${shortError(e)}"; null }
        }
        return ModelCaps(tools, vision, error, now() - started, now())
    }

    private fun shortError(e: LlmException) = (ErrorHints.hintFor(e.statusCode, e.message.orEmpty()) ?: e.message.orEmpty()).take(160)
}
