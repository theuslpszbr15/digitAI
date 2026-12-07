package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.tools.ToolException
import com.harnessmobile.app.tools.ToolRegistry
import kotlinx.coroutines.CancellationException

sealed interface AgentEvent {
    data class Thinking(val step: Int) : AgentEvent
    /** A chunk of the answer as it streams in; the finished text still arrives as [AssistantText]. */
    data class AssistantDelta(val text: String) : AgentEvent
    data class AssistantText(val text: String) : AgentEvent
    data class ToolStarted(val call: ToolCall) : AgentEvent
    data class ToolFinished(val call: ToolCall, val output: String, val hasImage: Boolean, val isError: Boolean) : AgentEvent
    data class Finished(val reason: String? = null) : AgentEvent
    data class Compacted(val what: String) : AgentEvent
}

/**
 * The harness core: ask the model, run the tools it requests, feed results back, repeat
 * until the model answers without tool calls or the step budget runs out.
 */
class AgentLoop(
    private val client: LlmClient,
    private val tools: ToolRegistry,
    private val systemPrompt: String,
    private val maxSteps: Int = 30,
    private val maxToolOutputChars: Int = 12_000,
    private val keepImages: Int = 1,
    private val approver: suspend (ToolCall) -> Boolean = { true },
    private val requireApproval: Boolean = true,
    private val contextBudgetTokens: Int = 0,
    private val onEvent: (AgentEvent) -> Unit = {},
) {

    /** Mutates [history] in place so the conversation continues across user turns. */
    suspend fun run(history: MutableList<ChatMessage>) {
        val specs = tools.specs()
        for (step in 1..maxSteps) {
            onEvent(AgentEvent.Thinking(step))
            val trimmed = pruneImages(history, keepImages)
            history.clear()
            history.addAll(trimmed)
            Compaction.compact(client, systemPrompt, history, contextBudgetTokens)?.let { onEvent(AgentEvent.Compacted(it)) }

            val reply = client.completeStreaming(systemPrompt, history, specs) { onEvent(AgentEvent.AssistantDelta(it)) }
            history += ChatMessage.Assistant(reply.text, reply.toolCalls, reply.reasoning)
            reply.text?.let { onEvent(AgentEvent.AssistantText(it)) }

            if (reply.toolCalls.isEmpty()) {
                onEvent(AgentEvent.Finished())
                return
            }
            for (call in reply.toolCalls) {
                history += executeCall(call)
            }
        }
        onEvent(AgentEvent.Finished("Limite de $maxSteps passos atingido."))
    }

    private suspend fun executeCall(call: ToolCall): ChatMessage.ToolResult {
        onEvent(AgentEvent.ToolStarted(call))
        val tool = tools[call.name]
        val result = when {
            tool == null -> error(call, "Ferramenta desconhecida: ${call.name}")
            requireApproval && tool.needsApproval(call.arguments) && !approver(call) ->
                error(call, "O usuário NEGOU esta ação. Não tente novamente; pergunte o que fazer.")
            else -> try {
                val output = tool.execute(call.arguments)
                ChatMessage.ToolResult(call.id, call.name, output.text.truncate(maxToolOutputChars), output.image)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ToolException) {
                error(call, e.message ?: "Erro")
            } catch (e: Exception) {
                error(call, "${e::class.simpleName}: ${e.message}")
            }
        }
        onEvent(AgentEvent.ToolFinished(call, result.content, result.image != null, result.isError))
        return result
    }

    private fun error(call: ToolCall, message: String) =
        ChatMessage.ToolResult(call.id, call.name, "ERRO: $message", isError = true)

    companion object {
        /**
         * Adds placeholder results for tool calls left unanswered by an interrupted run;
         * providers reject a history where a tool call has no matching result.
         */
        fun repairHistory(history: List<ChatMessage>): List<ChatMessage> {
            val out = mutableListOf<ChatMessage>()
            var i = 0
            while (i < history.size) {
                val message = history[i++]
                out += message
                if (message !is ChatMessage.Assistant || message.toolCalls.isEmpty()) continue
                val seen = mutableSetOf<String>()
                while (i < history.size && history[i] is ChatMessage.ToolResult) {
                    val result = history[i++] as ChatMessage.ToolResult
                    seen += result.callId
                    out += result
                }
                message.toolCalls.filter { it.id !in seen }.forEach {
                    out += ChatMessage.ToolResult(it.id, it.name, "ERRO: interrompido pelo usuário.", isError = true)
                }
            }
            return out
        }

        /** Drops screenshots except the newest [keep] ones; images are the main token cost. */
        fun pruneImages(history: List<ChatMessage>, keep: Int): List<ChatMessage> {
            var remaining = keep
            return history.asReversed().map { message ->
                when {
                    message is ChatMessage.ToolResult && message.image != null ->
                        if (remaining-- > 0) message
                        else message.copy(image = null, content = message.content + "\n[captura antiga removida]")
                    message is ChatMessage.User && message.images.isNotEmpty() ->
                        if (remaining-- > 0) message else message.copy(images = emptyList())
                    else -> message
                }
            }.asReversed()
        }

        private fun String.truncate(max: Int) =
            if (length <= max) this else take(max) + "\n…[saída truncada: ${length - max} caracteres omitidos]"
    }
}
