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
    /** Identifies the screen in front (app + window title); "Sempre neste app" lapses when it changes. */
    private val screenKey: () -> String? = { null },
    /** Read-only run ("O que é isso?"): only LOW tools (read, look, scroll) run; anything that acts is refused. */
    private val readOnly: Boolean = false,
) {
    private val mediumApproved = mutableSetOf<String>()
    /** Screen where "Sempre neste app" was last confirmed, and how many calls it let through since. */
    private var trustScreen: String? = null
    private var trustAuto = 0
    /** Why the last MEDIUM call in a trusted app still asked; shown on the card. */
    private var trustLapse: String? = null

    fun decide(tool: Tool, args: JsonObject): Decision {
        tool.blockReason(args)?.let { return Decision.Block(it) }
        appBlock(tool, args)?.let { return Decision.Block(it) }
        val risk = runCatching { tool.risk(args) }.getOrDefault(Risk.HIGH)
        if (readOnly && (risk != Risk.LOW || tool.name in setOf("open_app", "open_url", "press_key", "run_shortcut"))) {
            return Decision.Block("Modo só leitura: posso ler e explicar a tela, não agir nela")
        }
        val ask: Decision.Ask? = when {
            stepwise -> Decision.Ask(risk, "Execução passo a passo: cada ação espera você")
            risk == Risk.HIGH -> Decision.Ask(risk, "Ação sensível: sempre pede aprovação")
            confirmOptional && tool.needsApproval(args) -> Decision.Ask(maxOf(risk, Risk.MEDIUM), "Confirmação ligada em Agente")
            risk == Risk.MEDIUM && tool.name in mediumApproved -> null
            risk == Risk.MEDIUM && trustedHere(tool, args) -> null
            risk == Risk.MEDIUM ->
                Decision.Ask(risk, trustLapse ?: "Primeira vez nesta tarefa; depois de permitir, ${tool.name} segue sozinho")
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
        // A confirmation in a trusted app re-arms the trust for the screen in front.
        trustScreen = screenKey()
        trustAuto = 0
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

    /**
     * "Sempre neste app" lets a MEDIUM call through only when: the app in front is trusted and is not a bank, shop or
     * e-mail app; the call targets a control with a visible label (no blind coordinates); the screen is the one where
     * trust was last confirmed (the first screen counts as confirmed); and fewer than [TRUST_BURST] calls ran on their
     * own since then.
     */
    private fun trustedHere(tool: Tool, args: JsonObject): Boolean {
        trustLapse = null
        val trusted = trustedApps()
        if (trusted.isEmpty()) return false
        val front = foregroundPackage() ?: return false
        if (trusted.none { it.equals(front, ignoreCase = true) }) return false
        if (SensitiveApps.isSensitive(front)) {
            trustLapse = "App de banco, loja ou e-mail: \"Sempre neste app\" não vale aqui"; return false
        }
        if (runCatching { tool.targetLabel(args) }.getOrNull().isNullOrBlank()) {
            trustLapse = "Ação sem rótulo visível (toque às cegas): confirme"; return false
        }
        val screen = screenKey()
        if (trustScreen == null) trustScreen = screen
        if (screen != trustScreen) {
            trustLapse = "A tela mudou desde a última confirmação"; return false
        }
        if (trustAuto >= TRUST_BURST) {
            trustLapse = "$TRUST_BURST ações seguidas sem você: confirme para continuar"; return false
        }
        trustAuto++
        return true
    }

    /** The app in front, for remembering "Sempre neste app". */
    fun currentApp(): String? = foregroundPackage()

    private fun isBlocked(value: String) = value.isNotBlank() && blockedApps.any { it.equals(value, ignoreCase = true) }

    companion object {
        /** Calls "Sempre neste app" lets through before asking again. */
        const val TRUST_BURST = 5
        /** Tools that read or act on whatever app is in front; navigation keys stay allowed so the agent can leave. */
        val SCREEN_TOOLS = setOf(
            "read_screen", "screenshot", "tap_element", "tap", "find_and_tap", "type_text", "swipe", "swipe_on", "scroll",
            "wait_for_text", "clipboard",
        )
    }
}
