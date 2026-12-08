package com.harnessmobile.app.agent

import com.harnessmobile.app.tools.Risk
import com.harnessmobile.app.tools.Tool
import kotlinx.serialization.json.JsonObject

/** What the [PolicyEngine] decided for one tool call. */
sealed interface Decision {
    data object Allow : Decision
    data class Ask(val risk: Risk, val reason: String) : Decision
    data class Block(val reason: String) : Decision
}

/**
 * Runs before every tool call and decides: allow, ask the user, or block. One engine lives for one run (task),
 * so "approved for this task" never leaks into the next one.
 *
 * - LOW (read the screen, scroll, open an app): allowed.
 * - MEDIUM (type, tap an ordinary button): asked the first time in the task; after one approval that tool runs on.
 * - HIGH (send, pay, delete, call, change settings, shell, API that changes data): asked every time.
 * - Optional confirmations (Agente › Pedir confirmação): asked when the setting is on.
 * - Blocked: unregistered tools (by the loop), tools that refuse their own arguments ([Tool.blockReason]),
 *   and screen actions while a blocked app is in front.
 *
 * HIGH can never be relaxed. Unattended runs (scheduled) never ask: MEDIUM is allowed, everything that asks is refused.
 */
class PolicyEngine(
    private val confirmOptional: Boolean = true,
    private val unattended: Boolean = false,
    /** Dry-run "step by step": every call, even LOW, waits for the user. */
    private val stepwise: Boolean = false,
    private val blockedApps: Set<String> = emptySet(),
    private val foregroundPackage: () -> String? = { null },
    private val packageFor: (String) -> String? = { null },
    /**
     * Apps where the user chose "Sempre neste app": ordinary typing and tapping (MEDIUM) run without asking there.
     * HIGH (send, pay, delete, call, terminal…) is never covered.
     */
    private val trustedApps: () -> Set<String> = { emptySet() },
) {
    private val mediumApproved = mutableSetOf<String>()

    fun decide(tool: Tool, args: JsonObject): Decision {
        tool.blockReason(args)?.let { return Decision.Block(it) }
        appBlock(tool, args)?.let { return Decision.Block(it) }
        val risk = runCatching { tool.risk(args) }.getOrDefault(Risk.HIGH)
        val ask: Decision.Ask? = when {
            stepwise -> Decision.Ask(risk, "Execução passo a passo: cada ação espera você")
            risk == Risk.HIGH -> Decision.Ask(risk, "Ação sensível: sempre pede aprovação")
            confirmOptional && tool.needsApproval(args) -> Decision.Ask(maxOf(risk, Risk.MEDIUM), "Confirmação ligada em Agente")
            risk == Risk.MEDIUM && trustedHere() -> null
            risk == Risk.MEDIUM && tool.name !in mediumApproved ->
                Decision.Ask(risk, "Primeira vez nesta tarefa; depois de permitir, ${tool.name} segue sozinho")
            else -> null
        }
        if (ask == null) return Decision.Allow
        if (unattended) {
            return if (ask.risk == Risk.MEDIUM && !stepwise && !(confirmOptional && tool.needsApproval(args))) Decision.Allow
            else Decision.Block("Tarefa agendada: ninguém para aprovar ${tool.name}")
        }
        return ask
    }

    /** Called after the user allowed a call, so a MEDIUM tool is not asked again in this task. */
    fun approved(tool: Tool, args: JsonObject) {
        if (runCatching { tool.risk(args) }.getOrDefault(Risk.HIGH) == Risk.MEDIUM) mediumApproved += tool.name
    }

    private fun appBlock(tool: Tool, args: JsonObject): String? {
        if (blockedApps.isEmpty()) return null
        if (tool.name == "open_app") {
            val asked = (args["app"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.trim().orEmpty()
            val pkg = packageFor(asked) ?: asked
            if (isBlocked(pkg) || isBlocked(asked)) return "App proibido para o agente (Agente › Apps proibidos): $asked"
            return null
        }
        val acts = tool.name in SCREEN_TOOLS ||
            (tool.name == "press_key" && (args["key"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "enter")
        if (!acts) return null
        val front = foregroundPackage() ?: return null
        return if (isBlocked(front)) "O app em primeiro plano ($front) é proibido para o agente. Saia dele com press_key home." else null
    }

    private fun trustedHere(): Boolean {
        val trusted = trustedApps()
        if (trusted.isEmpty()) return false
        val front = foregroundPackage() ?: return false
        return trusted.any { it.equals(front, ignoreCase = true) }
    }

    /** The app in front, for remembering "Sempre neste app". */
    fun currentApp(): String? = foregroundPackage()

    private fun isBlocked(value: String) = value.isNotBlank() && blockedApps.any { it.equals(value, ignoreCase = true) }

    companion object {
        /** Tools that read or act on whatever app is in front; navigation keys stay allowed so the agent can leave. */
        val SCREEN_TOOLS = setOf(
            "read_screen", "screenshot", "tap_element", "tap", "find_and_tap", "type_text", "swipe", "swipe_on", "scroll",
            "wait_for_text", "clipboard",
        )
    }
}
