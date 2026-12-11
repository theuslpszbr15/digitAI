package com.harnessmobile.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.text.Normalizer
import java.util.UUID

/** Something the agent got wrong once and the user corrected: "No Alight Motion, o botão de camada é o + embaixo". */
@Serializable
data class Lesson(val id: String, val app: String, val text: String, val createdAt: Long = System.currentTimeMillis(), val uses: Int = 0)

object LessonRules {
    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").trim()

    private val CORRECTION = Regex(
        """^(nao[,.! ]|n[,.! ]|errado|errou|ta errado|esta errado|voce errou|na verdade|nao e (isso|esse|essa|ai)|de novo|tenta de novo|faltou|ainda nao|nao foi|nao funcionou|nao deu)""",
    )

    /** A request that corrects the previous attempt ("não, é o outro botão", "tá errado", "faltou o céu"). */
    fun isCorrection(prompt: String): Boolean = CORRECTION.containsMatchIn(norm(prompt))

    /** "Alight Motion: o + embaixo cria camada" → (app, lesson). Lines without an app go under "geral". */
    fun parse(reply: String): Pair<String, String>? {
        val line = reply.lineSequence().map { it.trim().removePrefix("-").trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        if (norm(line).startsWith("nada")) return null
        val app = line.substringBefore(':', "").trim().takeIf { it.isNotEmpty() && it.length <= 40 } ?: "geral"
        val text = (if (app == "geral") line else line.substringAfter(':')).trim().trimEnd('.')
        if (text.length !in 8..220 || com.harnessmobile.app.tools.SensitiveData.looksSensitive(text) || com.harnessmobile.app.ime.ImeAssist.containsSensitive(text)) return null
        return app to text
    }

    private fun words(s: String) = norm(s).split(Regex("[^a-z0-9]+")).filter { it.length > 2 }.toSet()

    /** Lessons for apps the request names or the app in front, plus the general ones; newest first. */
    fun relevant(all: List<Lesson>, prompt: String, foregroundLabel: String?, limit: Int = 8): List<Lesson> {
        val w = words(prompt) + words(foregroundLabel.orEmpty())
        return all.filter { it.app == "geral" || (words(it.app) intersect w).isNotEmpty() }
            .sortedByDescending { it.createdAt }.take(limit)
    }
}

/** Lições in files/lessons.json; at most [MAX], the oldest go first. */
class LessonStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(Lesson.serializer())
    private val _all = MutableStateFlow(runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList()))
    val all: StateFlow<List<Lesson>> = _all.asStateFlow()

    @Synchronized fun add(app: String, text: String): Lesson? {
        val same = _all.value.firstOrNull { it.app.equals(app, true) && it.text.equals(text, true) }
        if (same != null) return null
        val l = Lesson(UUID.randomUUID().toString().take(8), app.take(40), text.take(220))
        write((_all.value + l).takeLast(MAX))
        return l
    }

    fun remove(id: String) = write(_all.value.filterNot { it.id == id })
    fun clear() = write(emptyList())
    fun replaceAll(list: List<Lesson>) = write(list.takeLast(MAX))

    /** Last change, for cloud sync (0 = never saved). */
    val updatedAt: Long get() = file.lastModified()

    @Synchronized fun replaceFromCloud(list: List<Lesson>, at: Long) {
        write(list.filter { LessonRules.parse("${it.app}: ${it.text}") != null }.takeLast(MAX))
        file.setLastModified(at)
    }

    @Synchronized private fun write(list: List<Lesson>) {
        _all.value = list
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp"); tmp.writeText(json.encodeToString(serializer, list)); tmp.renameTo(file)
    }

    companion object { const val MAX = 120 }
}
