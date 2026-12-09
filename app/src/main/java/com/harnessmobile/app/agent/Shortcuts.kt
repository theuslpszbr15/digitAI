package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ToolCall
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.Normalizer

/** One replayable action: a phone tool and its arguments, with taps stored by visible label (never by list index). */
@Serializable
data class ShortcutStep(val tool: String, val args: JsonObject)

/**
 * A path the agent already walked and can walk again without thinking: "Abrir Alight Motion no projeto Paisagem".
 * Steps never hold passwords, CPF or card numbers; replay goes through the same policy as any other action.
 */
@Serializable
data class Shortcut(
    val id: String,
    val name: String,
    /** App the path starts in (label as the user sees it), for matching requests like "continua a paisagem". */
    val app: String = "",
    val steps: List<ShortcutStep>,
    val createdAt: Long = System.currentTimeMillis(),
    var uses: Int = 0,
    var lastUsed: Long = 0,
    /** Failed replays in a row; 3 marks it for review in Configurações › Atalhos. */
    var failures: Int = 0,
    /** Time the model took to walk this path the first time, to show what a replay saved. */
    val learnedMillis: Long = 0,
    /** "auto" (saved at the end of a successful task) or "agente"/"usuário". */
    val source: String = "auto",
) {
    val needsReview get() = failures >= 3
}

object ShortcutRules {
    /** Tools worth replaying; reads and screenshots are observation, not path. */
    private val REPLAYABLE = setOf("open_app", "find_and_tap", "tap", "type_text", "swipe", "swipe_on", "scroll", "press_key", "wait", "wait_for_text", "open_url")

    /**
     * The replayable form of a call that succeeded, or null to leave it out. [label] is the visible label of what a
     * tap_element/type_text pointed at (indices die with the screen, labels don't). Returns [UNSAFE] for steps that
     * typed sensitive data, so the whole path is not kept.
     */
    fun toStep(call: ToolCall, label: String?, sensitive: Boolean): ShortcutStep? {
        if (sensitive) return UNSAFE
        val a = call.arguments
        fun s(k: String) = (a[k] as? JsonPrimitive)?.contentOrNull
        return when (call.name) {
            "tap_element" -> label?.takeIf { it.isNotBlank() }?.let { ShortcutStep("find_and_tap", buildJsonObject { put("text", it.take(80)) }) }
            "type_text" -> ShortcutStep("type_text", buildJsonObject {
                put("text", s("text").orEmpty()); label?.takeIf { it.isNotBlank() }?.let { put("field", it.take(80)) }
                if ((a["append"] as? JsonPrimitive)?.contentOrNull == "true") put("append", true)
            })
            "press_key" -> if (s("key") in setOf("lock_screen", "power_dialog", "screenshot_to_gallery")) null else ShortcutStep(call.name, a)
            in REPLAYABLE -> ShortcutStep(call.name, a)
            else -> null
        }
    }

    val UNSAFE = ShortcutStep("__unsafe__", JsonObject(emptyMap()))

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    private val STOP = setOf("o", "a", "os", "as", "de", "do", "da", "no", "na", "em", "e", "um", "uma", "pra", "para", "com", "que", "me", "meu", "minha")
    fun words(s: String) = norm(s).split(Regex("[^a-z0-9]+")).filter { it.length > 2 && it !in STOP }.toSet()

    /** Shortcuts that look related to [prompt] (shared words with name or app), best first, then the most used. */
    fun relevant(all: List<Shortcut>, prompt: String, limit: Int = 8): List<Shortcut> {
        val w = words(prompt)
        return all.sortedWith(
            compareByDescending<Shortcut> { (words(it.name + " " + it.app) intersect w).size }.thenByDescending { it.lastUsed }.thenByDescending { it.uses },
        ).take(limit)
    }

    /** Two paths are the same when their steps match; then the newer name wins and the counts add up. */
    fun sameSteps(a: Shortcut, b: Shortcut) = a.steps == b.steps

    /** Removes "Fiz certo"-style noise from a prompt to name an automatic shortcut. */
    fun nameFrom(prompt: String) = prompt.trim().lineSequence().first().replace(Regex("\\s+"), " ").take(60).trimEnd('.', '!', '?')
}

/** Shortcuts in files/shortcuts.json. */
class ShortcutStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val _all = MutableStateFlow(load())
    val all: StateFlow<List<Shortcut>> = _all.asStateFlow()

    private fun load(): List<Shortcut> = runCatching { json.decodeFromString(ListSerializer(Shortcut.serializer()), file.readText()) }.getOrDefault(emptyList())

    @Synchronized private fun write(list: List<Shortcut>) {
        _all.value = list
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp"); tmp.writeText(json.encodeToString(ListSerializer(Shortcut.serializer()), list)); tmp.renameTo(file)
        runCatching { onChange?.invoke() }
    }

    /** Called after every change (the home screen widget redraws its shortcut buttons). */
    @Volatile var onChange: (() -> Unit)? = null

    fun find(nameOrId: String): Shortcut? {
        val q = nameOrId.trim()
        return _all.value.firstOrNull { it.id == q } ?: _all.value.firstOrNull { it.name.equals(q, true) }
            ?: _all.value.firstOrNull { it.name.contains(q, true) || q.contains(it.name, true) }
    }

    /** Adds [s], merging into an existing shortcut with the same steps. Returns the stored one. */
    @Synchronized fun save(s: Shortcut): Shortcut {
        val list = _all.value
        val same = list.firstOrNull { ShortcutRules.sameSteps(it, s) }
        val stored = same?.copy(name = if (s.source == "auto" && same.source != "auto") same.name else s.name, failures = 0) ?: s
        write(listOf(stored) + list.filterNot { it.id == same?.id }.take(199))
        return stored
    }

    fun delete(id: String) = write(_all.value.filterNot { it.id == id })
    fun rename(id: String, name: String) = write(_all.value.map { if (it.id == id) it.copy(name = name.trim().take(80).ifBlank { it.name }) else it })
    fun used(id: String, ok: Boolean) = write(_all.value.map {
        if (it.id != id) it else it.copy(uses = it.uses + if (ok) 1 else 0, lastUsed = System.currentTimeMillis(), failures = if (ok) 0 else it.failures + 1)
    })

    fun exportJson(): String = json.encodeToString(ListSerializer(Shortcut.serializer()), _all.value)
    fun importJson(text: String): Int {
        val incoming = runCatching { json.decodeFromString(ListSerializer(Shortcut.serializer()), text) }.getOrDefault(emptyList())
        incoming.forEach { save(it) }
        return incoming.size
    }
}

/** Collects the replayable steps of one run as it goes. */
class ShortcutRecorder {
    private val pending = mutableMapOf<String, ShortcutStep?>()
    val steps = mutableListOf<ShortcutStep>()
    var unsafe = false; private set
    var firstApp: String? = null; private set
    val started = System.currentTimeMillis()

    fun started(call: ToolCall, label: String?, sensitive: Boolean) {
        pending[call.id] = ShortcutRules.toStep(call, label, sensitive)
    }

    fun finished(call: ToolCall, ok: Boolean) {
        val step = pending.remove(call.id) ?: return
        if (step == ShortcutRules.UNSAFE) { if (ok) unsafe = true; return }
        if (!ok) return
        if (step.tool == "open_app" && firstApp == null) firstApp = (step.args["app"] as? JsonPrimitive)?.contentOrNull
        steps += step
    }

    fun shortcut(name: String, source: String, upTo: Int = steps.size) = if (unsafe || upTo < 2) null else Shortcut(
        id = java.util.UUID.randomUUID().toString().take(8), name = name, app = firstApp.orEmpty(), steps = steps.take(upTo).toList(),
        learnedMillis = System.currentTimeMillis() - started, source = source,
    )
}
