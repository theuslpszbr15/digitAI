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
    /** "auto" (saved at the end of a successful task) or "agente"/"usuário"/"loja". */
    val source: String = "auto",
    /** False for shortcuts installed from the Loja: the first replay asks the user before any step runs. */
    val trusted: Boolean = true,
    /** Times the agent walked exactly this path (automatic saves merge into one shortcut). */
    val seen: Int = 1,
    /** The "Salvar como atalho?" offer was already shown for this path (accepted or dismissed). */
    val offered: Boolean = false,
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

    /** The route of a path, ignoring waits and what was typed: "abrir Alight Motion, tocar Paisagem" twice is the same route. */
    fun pathKey(s: Shortcut): List<String> = s.steps.filter { it.tool !in setOf("wait", "wait_for_text") }.map { step ->
        if (step.tool == "type_text") "type_text:" + ((step.args["field"] as? JsonPrimitive)?.contentOrNull ?: "") else step.tool + ":" + step.args.toString()
    }

    const val OFFER_AFTER = 3

    /**
     * After [saved] was stored automatically: the number of times its route was walked, when it reached [OFFER_AFTER]
     * and the user has not named it nor answered the offer yet; null otherwise.
     */
    fun offer(all: List<Shortcut>, saved: Shortcut): Int? {
        if (saved.source != "auto" || saved.offered) return null
        val key = pathKey(saved)
        val same = all.filter { pathKey(it) == key }
        if (same.any { it.source != "auto" || it.offered }) return null
        return same.sumOf { it.seen }.takeIf { it >= OFFER_AFTER }
    }

    /** Removes "Fiz certo"-style noise from a prompt to name an automatic shortcut. */
    fun nameFrom(prompt: String) = prompt.trim().lineSequence().first().replace(Regex("\\s+"), " ").take(60).trimEnd('.', '!', '?')

    private val SECRET_FIELD = Regex("""(?i)\b(senha|password|pin|cvv|cvc|token|cart[aã]o|cpf)\b""")

    /**
     * The same rule as a recorded shortcut, for one that comes from outside (Loja, a file): only replayable phone
     * steps, and nothing that types a CPF, card, password or PIN, or types into a field named like one. Null when the
     * shortcut cannot be kept.
     */
    fun sanitize(s: Shortcut): Shortcut? {
        if (s.steps.isEmpty() || s.steps.size > 60) return null
        for (step in s.steps) {
            if (step.tool !in REPLAYABLE) return null
            val text = (step.args["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val field = (step.args["field"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (step.tool == "type_text" && (com.harnessmobile.app.ime.ImeAssist.containsSensitive(text) || SECRET_FIELD.containsMatchIn(field) ||
                    com.harnessmobile.app.tools.SensitiveData.looksSensitive(text) || Regex("""^\d{4,8}$""").matches(text.trim()))) return null
        }
        return s
    }

    /** Apps a shortcut opens, for the preview before installing. */
    fun appsOf(steps: List<ShortcutStep>) = steps.filter { it.tool == "open_app" }.mapNotNull { (it.args["app"] as? JsonPrimitive)?.contentOrNull }.distinct()

    /** What a shortcut does on the phone, in words, for the preview before installing. */
    fun asksOf(steps: List<ShortcutStep>): List<String> = steps.map { it.tool }.distinct().map {
        when (it) {
            "open_app" -> "abrir apps"; "find_and_tap", "tap" -> "tocar na tela"; "type_text" -> "digitar"; "open_url" -> "abrir links"
            "swipe", "swipe_on", "scroll" -> "rolar e deslizar"; "press_key" -> "botões do sistema"; else -> "esperar"
        }
    }.distinct()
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
        val stored = same?.copy(name = if (s.source == "auto" && same.source != "auto") same.name else s.name, failures = 0, seen = same.seen + 1) ?: s
        write(listOf(stored) + list.filterNot { it.id == same?.id }.take(199))
        return stored
    }

    /** "Salvar como atalho": the route becomes a named shortcut of the user's (it goes to the widget and is never offered again). */
    @Synchronized fun promote(id: String, name: String): Shortcut? {
        val s = _all.value.firstOrNull { it.id == id } ?: return null
        val key = ShortcutRules.pathKey(s)
        val named = s.copy(name = name.trim().take(80).ifBlank { s.name }, source = "usuário", offered = true, uses = maxOf(s.uses, 1), lastUsed = System.currentTimeMillis())
        // Near copies of the same route (other typed text) go away: one named shortcut stands for them.
        write(listOf(named) + _all.value.filterNot { it.id == id || (it.source == "auto" && ShortcutRules.pathKey(it) == key) })
        return named
    }

    /** "Agora não": this route is not offered again. */
    fun dismissOffer(id: String) {
        val key = _all.value.firstOrNull { it.id == id }?.let(ShortcutRules::pathKey) ?: return
        write(_all.value.map { if (ShortcutRules.pathKey(it) == key) it.copy(offered = true) else it })
    }

    fun delete(id: String) = write(_all.value.filterNot { it.id == id })
    fun rename(id: String, name: String) = write(_all.value.map { if (it.id == id) it.copy(name = name.trim().take(80).ifBlank { it.name }) else it })
    fun used(id: String, ok: Boolean) = write(_all.value.map {
        if (it.id != id) it else it.copy(uses = it.uses + if (ok) 1 else 0, lastUsed = System.currentTimeMillis(), failures = if (ok) 0 else it.failures + 1)
    })

    fun exportJson(): String = json.encodeToString(ListSerializer(Shortcut.serializer()), _all.value)

    /** Last change, for cloud sync (0 = never saved). */
    val updatedAt: Long get() = file.lastModified()

    /** The cloud copy is newer: take it as is (it passed the same filter on the phone that sent it, and again here). */
    @Synchronized fun replaceFromCloud(list: List<Shortcut>, at: Long) {
        write(list.mapNotNull(ShortcutRules::sanitize).take(200))
        file.setLastModified(at)
    }
    fun importJson(text: String): Int {
        val incoming = runCatching { json.decodeFromString(ListSerializer(Shortcut.serializer()), text) }.getOrDefault(emptyList())
        // Imported paths pass the same sensitive-data filter as recorded ones; anything that fails is left out.
        val kept = incoming.mapNotNull(ShortcutRules::sanitize)
        kept.forEach { save(it) }
        return kept.size
    }

    /** After the user allowed the first replay of a Loja shortcut. */
    fun markTrusted(id: String) = write(_all.value.map { if (it.id == id) it.copy(trusted = true) else it })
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
