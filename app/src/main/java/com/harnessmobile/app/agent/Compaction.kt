package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient

/**
 * Keeps the prompt inside the model's context window. First it shrinks old tool output (cheap, loses little),
 * then, if still too big, replaces the oldest part of the conversation with a model-written summary.
 */
object Compaction {
    private const val CHARS_PER_TOKEN = 3.0
    private const val IMAGE_TOKENS = 1_200
    private const val STUB_CHARS = 240
    private const val TRANSCRIPT_LIMIT = 36_000

    fun estimateTokens(system: String, history: List<ChatMessage>): Int =
        ((system.length + history.sumOf { chars(it) }) / CHARS_PER_TOKEN).toInt() + imageCount(history) * IMAGE_TOKENS

    private fun chars(m: ChatMessage): Int = when (m) {
        is ChatMessage.User -> m.text.length
        is ChatMessage.Assistant -> (m.text?.length ?: 0) + (m.reasoning?.length ?: 0) + m.toolCalls.sumOf { it.name.length + it.arguments.toString().length }
        is ChatMessage.ToolResult -> m.content.length + m.name.length
    }

    private fun imageCount(history: List<ChatMessage>) = history.sumOf {
        when (it) {
            is ChatMessage.User -> it.images.size
            is ChatMessage.ToolResult -> if (it.image != null) 1 else 0
            else -> 0
        }
    }

    /** Tools whose output is a picture of a screen or page: once a newer one exists, the old ones describe a screen that is gone. */
    val SCREEN_READS = setOf(
        "read_screen", "wait_for_text", "browser_open", "browser_read", "browser_click", "browser_type", "browser_scroll", "browser_back",
        "browser_forward", "browser_reload", "browser_click_by", "browser_fill", "browser_wait",
    )

    /**
     * Every step resends the whole history, so stale screen dumps are the main token cost of a long task (a 30-step
     * run in a busy app easily reaches 250k prompt tokens). Keeps the newest [keep] screen reads whole and cuts the
     * older ones to a stub, whatever the budget. Returns the same list instance when nothing changed.
     */
    fun dropStaleScreens(history: List<ChatMessage>, keep: Int = 2, stubChars: Int = 160): List<ChatMessage> {
        val reads = history.indices.filter { (history[it] as? ChatMessage.ToolResult)?.name in SCREEN_READS }
        if (reads.size <= keep) return history
        val stale = reads.dropLast(keep).toSet()
        var changed = false
        val out = history.mapIndexed { i, m ->
            if (i in stale && m is ChatMessage.ToolResult && m.content.length > stubChars + 60) {
                changed = true
                m.copy(content = m.content.take(stubChars) + "\n…[tela antiga omitida; a tela atual está numa leitura mais recente]")
            } else m
        }
        return if (changed) out else history
    }

    /** Shortens tool results outside the last [keepRecent] messages. Returns the same list instance when nothing changed. */
    fun pruneToolOutputs(history: List<ChatMessage>, keepRecent: Int, stubChars: Int = STUB_CHARS): List<ChatMessage> {
        val cutoff = history.size - keepRecent
        var changed = false
        val out = history.mapIndexed { i, m ->
            if (i < cutoff && m is ChatMessage.ToolResult && m.content.length > stubChars + 40) {
                changed = true
                m.copy(content = m.content.take(stubChars) + "\n…[saída antiga encurtada: ${m.content.length - stubChars} caracteres]")
            } else m
        }
        return if (changed) out else history
    }

    /**
     * Index where the preserved tail starts: the earliest user message from which the rest fits in [tailBudget] tokens.
     * Splitting only at user messages keeps every tool call next to its result. Null when there is no such point.
     */
    fun tailStart(history: List<ChatMessage>, tailBudget: Int): Int? {
        val userIdx = history.indices.filter { history[it] is ChatMessage.User }
        for (i in userIdx) {
            if (i == 0) continue
            if (estimateTokens("", history.subList(i, history.size)) <= tailBudget) return i
        }
        return null
    }

    fun transcript(messages: List<ChatMessage>): String {
        val text = messages.joinToString("\n") { m ->
            when (m) {
                is ChatMessage.User -> "Usuário: ${m.text}" + if (m.images.isNotEmpty()) " [${m.images.size} imagem(ns)]" else ""
                is ChatMessage.Assistant -> buildString {
                    append("Agente: ").append(m.text.orEmpty())
                    m.toolCalls.forEach { append("\n  → ${it.name}(${it.arguments.toString().take(160)})") }
                }
                is ChatMessage.ToolResult -> "  ← ${m.name}: ${m.content.take(STUB_CHARS).replace('\n', ' ')}"
            }
        }
        if (text.length <= TRANSCRIPT_LIMIT) return text
        val half = TRANSCRIPT_LIMIT / 2
        return text.take(half) + "\n…[trecho do meio omitido]…\n" + text.takeLast(half)
    }

    const val SUMMARY_PREFIX = "[Resumo da conversa até aqui]"

    private const val SUMMARY_SYSTEM =
        "Você resume conversas entre um usuário e um agente que controla um celular Android. " +
            "Escreva em português um resumo curto e factual: o que o usuário pediu, o que já foi feito e o que falta, " +
            "estado atual do celular (app aberto, tela), nomes, números e preferências que precisam ser lembrados. " +
            "Não invente nada, não use saudações."

    /**
     * Applies both steps to [history] until it fits [budget]. Returns a description of what was done, or null if nothing was needed.
     * A failing summary is not fatal: the pruned history is kept.
     */
    suspend fun compact(client: LlmClient, system: String, history: MutableList<ChatMessage>, budget: Int): String? {
        if (budget <= 0 || estimateTokens(system, history) <= budget) return null
        val actions = mutableListOf<String>()

        val pruned = pruneToolOutputs(history, keepRecent = 6)
        if (pruned !== history) {
            history.clear(); history.addAll(pruned)
            actions += "saídas antigas encurtadas"
        }
        if (estimateTokens(system, history) <= budget) return actions.joinToString()

        val start = tailStart(history, budget / 2)
        if (start != null) {
            val head = history.subList(0, start).toList()
            val summary = try {
                client.complete(SUMMARY_SYSTEM, listOf(ChatMessage.User("Resuma esta conversa:\n\n${transcript(head)}")), emptyList()).text?.trim()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (!summary.isNullOrBlank()) {
                val tail = history.subList(start, history.size).toList()
                history.clear()
                history += ChatMessage.User("$SUMMARY_PREFIX\n$summary")
                history += ChatMessage.Assistant("Entendido, sigo a partir desse resumo.")
                history += tail
                actions += "início da conversa resumido"
            }
        }
        if (estimateTokens(system, history) > budget) {
            // One huge turn (many steps for a single request) cannot be split: shorten every old result harder.
            val harsh = pruneToolOutputs(history, keepRecent = 3, stubChars = 80)
            if (harsh !== history) { history.clear(); history.addAll(harsh); actions += "saídas antigas reduzidas ao mínimo" }
        }
        return actions.joinToString().ifEmpty { null }
    }
}
