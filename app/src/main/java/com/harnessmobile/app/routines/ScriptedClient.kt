package com.harnessmobile.app.routines

import com.harnessmobile.app.agent.ShortcutStep
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.LlmReply
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.ToolSpec

/**
 * Plays a routine's steps through the normal agent loop without any model: each "reply" is the next step as a tool
 * call, so every step goes through the policy, approvals, trace and bubble like any agent action. The first failed
 * or denied step ends the routine with a message saying where it stopped.
 */
class ScriptedClient(private val name: String, private val steps: List<ShortcutStep>) : LlmClient {
    override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply {
        val results = messages.filterIsInstance<ChatMessage.ToolResult>()
        results.lastOrNull()?.takeIf { it.isError }?.let { last ->
            return LlmReply("A rotina “$name” parou no passo ${results.size} (${last.name}): ${last.content.removePrefix("ERRO: ").take(200)}", emptyList())
        }
        val next = steps.getOrNull(results.size)
            ?: return LlmReply("Rotina “$name” concluída: ${steps.size} passos.", emptyList())
        return LlmReply(null, listOf(ToolCall("r${results.size + 1}", next.tool, next.args)))
    }
}
