package com.harnessmobile.app.agent

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * "Me ensina fazendo": turns what the user does by hand (apps opened, buttons tapped, text typed) into shortcut steps,
 * stored by visible label like the ones the agent records. Passwords are never kept: the step is dropped and flagged.
 */
class TeachRecorder(private val clock: () -> Long = System::currentTimeMillis) {
    val steps = mutableListOf<ShortcutStep>()
    var firstApp: String? = null; private set
    /** Taps on things with no text or description: they cannot be replayed by label, so they are counted, not kept. */
    var unlabeled = 0; private set
    var skippedSecret = false; private set
    val startedAt = clock()
    private var currentApp: String? = null

    fun appOpened(label: String) {
        val l = label.trim()
        if (l.isEmpty() || l == currentApp) return
        currentApp = l
        if (firstApp == null) firstApp = l
        // Two app switches in a row: only the last one matters.
        if (steps.lastOrNull()?.tool == "open_app") steps.removeAt(steps.lastIndex)
        steps += ShortcutStep("open_app", buildJsonObject { put("app", l) })
    }

    fun clicked(label: String?) {
        val l = label?.trim()?.replace(Regex("\\s+"), " ")?.take(80)
        if (l.isNullOrEmpty()) { unlabeled++; return }
        if (currentApp == null) return
        steps += ShortcutStep("find_and_tap", buildJsonObject { put("text", l) })
    }

    fun typed(field: String?, text: String, password: Boolean) {
        if (currentApp == null) return
        if (password) { skippedSecret = true; return }
        val f = field?.trim()?.take(80)?.takeIf { it.isNotEmpty() }
        val last = steps.lastOrNull()
        // Every keystroke fires an event: keep one step per field with the final text.
        if (last?.tool == "type_text" && fieldOf(last) == f) steps.removeAt(steps.lastIndex)
        // type_text with a field taps it first on replay; the tap that focused it is redundant.
        val prev = steps.lastOrNull()
        if (f != null && prev?.tool == "find_and_tap" && textOf(prev) == f) steps.removeAt(steps.lastIndex)
        if (text.isEmpty()) return
        steps += ShortcutStep("type_text", buildJsonObject { put("text", text.take(2_000)); f?.let { put("field", it) } })
    }

    fun shortcut(name: String): Shortcut? {
        if (steps.isEmpty() || (steps.size == 1 && steps[0].tool == "open_app")) return null
        return Shortcut(
            id = java.util.UUID.randomUUID().toString().take(8), name = name, app = firstApp.orEmpty(), steps = steps.toList(),
            learnedMillis = clock() - startedAt, source = "usuário",
        )
    }

    private fun fieldOf(s: ShortcutStep) = (s.args["field"] as? JsonPrimitive)?.contentOrNull
    private fun textOf(s: ShortcutStep) = (s.args["text"] as? JsonPrimitive)?.contentOrNull
}
