package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.tools.ToolException
import com.harnessmobile.app.tools.ToolRegistry
import com.harnessmobile.app.tools.InjectionGuard
import com.harnessmobile.app.tools.Risk
import com.harnessmobile.app.tools.SensitiveData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

sealed interface AgentEvent {
    data class Thinking(val step: Int) : AgentEvent
    /** A chunk of the answer as it streams in; the finished text still arrives as [AssistantText]. */
    data class AssistantDelta(val text: String) : AgentEvent
    data class AssistantText(val text: String) : AgentEvent
    data class ToolStarted(val call: ToolCall) : AgentEvent
    data class ToolFinished(val call: ToolCall, val output: String, val hasImage: Boolean, val isError: Boolean, val millis: Long = 0) : AgentEvent
    /** [stopped] marks an end forced by a limit or a stuck step, not a normal answer. */
    data class Finished(val reason: String? = null, val stopped: Boolean = false) : AgentEvent
    data class Compacted(val what: String) : AgentEvent
    /** The policy is about to ask the user about [call]; the UI shows [risk] and [reason] on the approval card. */
    data class ApprovalAsked(val call: ToolCall, val risk: Risk, val reason: String) : AgentEvent
    /** Outcome of the policy for one call: auto, aprovado, negado or bloqueado. */
    data class Decided(val call: ToolCall, val outcome: String, val risk: Risk?, val reason: String?) : AgentEvent
    /** Tokens sent and received by one model call: the provider's count when [real], else an estimate (~4 characters each). */
    data class Usage(val tokensIn: Int, val tokensOut: Int, val real: Boolean = false) : AgentEvent
    /** What the model reasoned before this step, when the provider sends its thinking. */
    data class Thought(val text: String) : AgentEvent
    /** A shortcut is being replayed: step [step] of [total]. */
    data class ShortcutProgress(val name: String, val step: Int, val total: Int) : AgentEvent
    /** A tool result that looks like it is giving orders to the agent (prompt injection). */
    data class Suspicious(val call: ToolCall, val excerpt: String) : AgentEvent
}

/** Hard limits for one run. Zero means no limit. */
data class RunLimits(val maxMillis: Long = 0, val maxTokens: Int = 0)

/**
 * The harness core: ask the model, run the tools it requests, feed results back, repeat
 * until the model answers without tool calls or a limit (steps, time, tokens) is reached.
 * Every call passes through the [PolicyEngine] first; only tools in [tools] (the run's registry) can run.
 */
class AgentLoop(
    private val client: LlmClient,
    private val tools: ToolRegistry,
    private val systemPrompt: String,
    private val maxSteps: Int = 30,
    private val maxToolOutputChars: Int = 12_000,
    private val keepImages: Int = 1,
    private val approver: suspend (ToolCall) -> Boolean = { true },
    requireApproval: Boolean = true,
    private val contextBudgetTokens: Int = 0,
    private val onEvent: (AgentEvent) -> Unit = {},
    policy: PolicyEngine? = null,
    private val limits: RunLimits = RunLimits(),
    /** Suspends while the user has paused the run; called before every model call and every tool. */
    private val pauseGate: suspend () -> Unit = {},
    /** Corrections the user gave while the run was going (typed or by voice), read before each model call. */
    private val steering: () -> List<String> = { emptyList() },
    /** Saved paths the model can replay with run_shortcut, and the recorder that turns this run into a new one. */
    private val shortcuts: ShortcutStore? = null,
    private val recorder: ShortcutRecorder? = null,
    /** Modo econômico: short tool descriptions and only the newest screen kept whole. */
    private val economy: Boolean = false,
) {
    private val policy = policy ?: PolicyEngine(confirmOptional = requireApproval)
    private var tokens = 0
    private var actedSinceLook = false
    private var verifyNudged = false
    private val failures = mutableMapOf<String, Int>()

    /** Mutates [history] in place so the conversation continues across user turns. */
    suspend fun run(history: MutableList<ChatMessage>) {
        val finished = if (limits.maxMillis > 0) withTimeoutOrNull(limits.maxMillis) { steps(history); true } else { steps(history); true }
        if (finished == null) {
            onEvent(AgentEvent.Finished("Tempo máximo do run (${limits.maxMillis / 1000} s) atingido; parei.", stopped = true))
        }
    }

    private suspend fun steps(history: MutableList<ChatMessage>) {
        val specs = tools.specs(compact = economy)
        for (step in 1..maxSteps) {
            pauseGate()
            steering().forEach { history += ChatMessage.User("[Correção do usuário enquanto você trabalhava] $it") }
            onEvent(AgentEvent.Thinking(step))
            val trimmed = Compaction.dropStaleScreens(pruneImages(history, keepImages), keep = if (economy) 1 else 2)
            history.clear()
            history.addAll(trimmed)
            Compaction.compact(client, systemPrompt, history, contextBudgetTokens)?.let { onEvent(AgentEvent.Compacted(it)) }

            val estimatedIn = estimateTokens(systemPrompt.length + history.sumOf(::chars))
            val reply = client.completeStreaming(systemPrompt, history, specs) { onEvent(AgentEvent.AssistantDelta(it)) }
            val estimatedOut = estimateTokens((reply.text?.length ?: 0) + reply.toolCalls.sumOf { it.name.length + it.arguments.toString().length })
            // The provider's own count when it sends one (that is what it bills); the estimate otherwise.
            val real = reply.usage?.takeIf { it.input > 0 }
            val sent = real?.input ?: estimatedIn
            val received = real?.output ?: estimatedOut
            tokens += sent + received
            onEvent(AgentEvent.Usage(sent, received, real != null))
            history += ChatMessage.Assistant(reply.text, reply.toolCalls, reply.reasoning)
            reply.reasoning?.trim()?.takeIf { it.isNotEmpty() }?.let { onEvent(AgentEvent.Thought(it.take(4_000))) }
            reply.text?.let { onEvent(AgentEvent.AssistantText(it)) }

            if (reply.toolCalls.isEmpty()) {
                // Goal check: it acted on the screen and then declared victory without looking. Ask once to verify.
                if (actedSinceLook && !verifyNudged && tools["read_screen"] != null) {
                    verifyNudged = true
                    history += ChatMessage.User(VERIFY_NUDGE)
                    continue
                }
                onEvent(AgentEvent.Finished())
                return
            }
            var stuck: String? = null
            // Subagents asked for in the same reply work side by side; everything else runs in order.
            val parallel = reply.toolCalls.size > 1 && reply.toolCalls.all { it.name in PARALLEL } && tools["delegate"] != null
            val results: List<ChatMessage.ToolResult>? = if (parallel) kotlinx.coroutines.withContext(SERIAL) {
                reply.toolCalls.map { call -> async { executeCall(call) } }.awaitAll()
            } else null
            for ((i, call) in reply.toolCalls.withIndex()) {
                if (call.name in LOOKS) actedSinceLook = false
                else if (call.name in ACTS) actedSinceLook = true
                val result = results?.get(i) ?: if (call.name == "run_shortcut" && shortcuts != null) runShortcut(call) else executeCall(call)
                history += result
                if (result.isError && !result.content.startsWith(DENIED) && !result.content.startsWith(BLOCKED)) {
                    val key = call.name + "|" + call.arguments.toString()
                    val count = (failures[key] ?: 0) + 1
                    failures[key] = count
                    if (count >= 2 && stuck == null) stuck = "${call.name}: ${result.content.removePrefix("ERRO: ").take(160)}"
                }
            }
            if (stuck != null) {
                onEvent(AgentEvent.Finished("Travei duas vezes no mesmo passo ($stuck). Diga como seguir ou faça esse passo você mesmo.", stopped = true))
                return
            }
            if (limits.maxTokens > 0 && tokens >= limits.maxTokens) {
                onEvent(AgentEvent.Finished("Limite de ${limits.maxTokens} tokens do run atingido (≈$tokens estimados); parei.", stopped = true))
                return
            }
        }
        onEvent(AgentEvent.Finished("Limite de $maxSteps passos atingido.", stopped = true))
    }

    private suspend fun executeCall(call: ToolCall): ChatMessage.ToolResult {
        pauseGate()
        onEvent(AgentEvent.ToolStarted(call))
        val started = System.currentTimeMillis()
        val tool = tools[call.name]
        // Labels are read before the action: list indices stop meaning anything once the screen changes.
        recorder?.started(call, tool?.let { t -> runCatching { t.targetLabel(call.arguments) }.getOrNull() },
            call.name == "type_text" && tool != null && runCatching { tool.mustApprove(call.arguments) }.getOrDefault(true))
        val result = if (tool == null) {
            val reason = "Ferramenta desconhecida (fora do registro deste run): ${call.name}"
            onEvent(AgentEvent.Decided(call, "bloqueado", null, reason))
            ChatMessage.ToolResult(call.id, call.name, "$BLOCKED $reason", isError = true)
        } else {
            when (val decision = policy.decide(tool, call.arguments)) {
                is Decision.Block -> {
                    onEvent(AgentEvent.Decided(call, "bloqueado", null, decision.reason))
                    ChatMessage.ToolResult(call.id, call.name, "$BLOCKED ${decision.reason}. Não tente contornar; explique ao usuário.", isError = true)
                }
                is Decision.Ask -> {
                    onEvent(AgentEvent.ApprovalAsked(call, decision.risk, decision.reason))
                    if (approver(call)) {
                        policy.approved(tool, call.arguments)
                        onEvent(AgentEvent.Decided(call, "aprovado", decision.risk, decision.reason))
                        invoke(tool, call)
                    } else {
                        onEvent(AgentEvent.Decided(call, "negado", decision.risk, decision.reason))
                        ChatMessage.ToolResult(call.id, call.name, "$DENIED Não tente novamente nem por outro caminho; pergunte o que fazer.", isError = true)
                    }
                }
                Decision.Allow -> {
                    onEvent(AgentEvent.Decided(call, "auto", runCatching { tool.risk(call.arguments) }.getOrNull(), null))
                    invoke(tool, call)
                }
            }
        }
        onEvent(AgentEvent.ToolFinished(call, result.content, result.image != null, result.isError, System.currentTimeMillis() - started))
        recorder?.finished(call, !result.isError)
        return result
    }

    /**
     * Replays a saved path step by step, each through the policy like any action (send/pay still ask). A tap whose
     * label is not on screen yet gets one more try after a short wait; a step that still fails ends the replay and
     * hands the current screen back to the model, which carries on from there.
     */
    private suspend fun runShortcut(call: ToolCall): ChatMessage.ToolResult {
        val store = shortcuts!!
        onEvent(AgentEvent.ToolStarted(call))
        val t0 = System.currentTimeMillis()
        val name = (call.arguments["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        val sc = store.find(name)
        fun done(text: String, err: Boolean) = ChatMessage.ToolResult(call.id, call.name, text, isError = err).also {
            onEvent(AgentEvent.ToolFinished(call, text, false, err, System.currentTimeMillis() - t0))
        }
        if (sc == null) return done("ERRO: não há atalho \"$name\". Atalhos: ${store.all.value.take(15).joinToString { it.name }.ifEmpty { "nenhum" }}", true)
        // A shortcut from the Loja never runs its first time without the user's OK, whatever the confirmation setting.
        if (!sc.trusted) {
            val reason = "Atalho da Loja, primeira vez: ${sc.steps.size} passos${ShortcutRules.appsOf(sc.steps).takeIf { it.isNotEmpty() }?.let { " em " + it.joinToString() } ?: ""}"
            onEvent(AgentEvent.ApprovalAsked(call, Risk.HIGH, reason))
            if (!approver(call)) {
                onEvent(AgentEvent.Decided(call, "negado", Risk.HIGH, reason))
                return done("$DENIED Não tente novamente nem por outro caminho; pergunte o que fazer.", true)
            }
            onEvent(AgentEvent.Decided(call, "aprovado", Risk.HIGH, reason))
            store.markTrusted(sc.id)
        }
        if (ShortcutRules.sanitize(sc) == null) return done("ERRO: o atalho \"${sc.name}\" tem um passo que digitaria dado sensível (CPF, cartão, senha ou PIN); não rodei.", true)
        var n = 0
        for ((i, step) in sc.steps.withIndex()) {
            onEvent(AgentEvent.ShortcutProgress(sc.name, i + 1, sc.steps.size))
            val field = (step.args["field"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            val parts = buildList {
                if (step.tool == "type_text" && !field.isNullOrBlank()) add(ShortcutStep("find_and_tap", kotlinx.serialization.json.JsonObject(mapOf("text" to kotlinx.serialization.json.JsonPrimitive(field)))))
                add(if (step.tool == "type_text") step.copy(args = kotlinx.serialization.json.JsonObject(step.args - "field")) else step)
            }
            for (p in parts) {
                var r = executeCall(ToolCall("${call.id}-s${n++}", p.tool, p.args))
                val hard = r.content.startsWith(DENIED) || r.content.startsWith(BLOCKED)
                if (r.isError && !hard && p.tool in setOf("find_and_tap", "wait_for_text", "type_text")) {
                    delay(900)
                    r = executeCall(ToolCall("${call.id}-s${n++}", p.tool, p.args))
                }
                if (r.isError) {
                    store.used(sc.id, false)
                    val screen = tools["read_screen"]?.let { runCatching { it.execute(kotlinx.serialization.json.JsonObject(emptyMap())).text }.getOrNull() }.orEmpty()
                    return done("ERRO: o atalho \"${sc.name}\" parou no passo ${i + 1} de ${sc.steps.size} (${p.tool}): ${r.content.removePrefix("ERRO: ").take(200)}\n" +
                        "Continue sozinho a partir da tela atual:\n${screen.take(maxToolOutputChars)}", true)
                }
            }
        }
        store.used(sc.id, true)
        val took = System.currentTimeMillis() - t0
        val screen = tools["read_screen"]?.let { runCatching { it.execute(kotlinx.serialization.json.JsonObject(emptyMap())).text }.getOrNull() }.orEmpty()
        val saved = if (sc.learnedMillis > took) " (da primeira vez levou ${sc.learnedMillis / 1000} s)" else ""
        return done("Atalho \"${sc.name}\" concluído: ${sc.steps.size} passos em ${took / 1000} s$saved. Tela atual:\n${screen.take(maxToolOutputChars)}", false)
    }

    /** Runs the tool; a read-only (LOW) tool gets one retry, since a screen that was still changing often reads fine a moment later. */
    private suspend fun invoke(tool: com.harnessmobile.app.tools.Tool, call: ToolCall): ChatMessage.ToolResult {
        val retries = if (runCatching { tool.risk(call.arguments) }.getOrNull() == Risk.LOW) 1 else 0
        var attempt = 0
        while (true) {
            try {
                val output = tool.execute(call.arguments)
                var text = SensitiveData.mask(output.text).truncate(maxToolOutputChars)
                InjectionGuard.scan(output.text)?.let { excerpt ->
                    onEvent(AgentEvent.Suspicious(call, excerpt))
                    text += InjectionGuard.NOTE
                }
                return ChatMessage.ToolResult(call.id, call.name, text, output.image)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ToolException && attempt < retries) {
                    attempt++
                    delay(400)
                    continue
                }
                return error(call, if (e is ToolException) e.message ?: "Erro" else "${e::class.simpleName}: ${e.message}")
            }
        }
    }

    private fun error(call: ToolCall, message: String) =
        ChatMessage.ToolResult(call.id, call.name, "ERRO: $message", isError = true)

    companion object {
        const val VERIFY_NUDGE = "[Verificação do Digit] Antes de dizer que terminou, confira o resultado: leia a tela (read_screen) ou a página (browser_expect) " +
            "e diga em uma frase como confirmou que o objetivo foi atingido. Se não foi, continue."
        private val LOOKS = setOf("read_screen", "screenshot", "wait_for_text", "browser_read", "browser_expect", "browser_screenshot", "run_shortcut")
        private val PARALLEL = setOf("delegate", "deep_research")
        /** Parallel subagents interleave while waiting on the network, but their events never run at the same instant. */
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private val SERIAL = kotlinx.coroutines.Dispatchers.Default.limitedParallelism(1)
        private val ACTS = setOf("tap", "tap_element", "find_and_tap", "type_text", "swipe", "swipe_on", "press_key", "browser_click", "browser_click_by", "browser_fill", "browser_type")
        const val DENIED = "ERRO: O usuário NEGOU esta ação."
        const val BLOCKED = "ERRO: BLOQUEADO:"

        /** Rough token count (about 4 characters per token); used for limits and traces, labelled as an estimate. */
        fun estimateTokens(chars: Int) = (chars + 3) / 4

        private fun chars(m: ChatMessage): Int = when (m) {
            is ChatMessage.User -> m.text.length + m.images.size * IMAGE_CHARS
            is ChatMessage.Assistant -> (m.text?.length ?: 0) + m.toolCalls.sumOf { it.name.length + it.arguments.toString().length }
            is ChatMessage.ToolResult -> m.content.length + (if (m.image != null) IMAGE_CHARS else 0)
        }

        /** An image counts as roughly 1000 tokens. */
        private const val IMAGE_CHARS = 4_000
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
