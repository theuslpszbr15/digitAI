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

/** One thing remembered by its screen: a masked print, what the user wanted kept, where it was. */
@Serializable
data class VisualMemory(val id: String, val note: String, val app: String, val screen: String, val createdAt: Long)

/**
 * Memória visual: prints kept only when the user asks ("lembra desse preço"), in the app's private storage
 * (files/visual), never in the gallery and never uploaded. One tap deletes one; nothing from banks or with secrets.
 */
class VisualMemoryStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(VisualMemory.serializer())
    private val index = File(dir, "index.json")
    private val _all = MutableStateFlow(load())
    val all: StateFlow<List<VisualMemory>> = _all.asStateFlow()

    private fun load(): List<VisualMemory> = runCatching { json.decodeFromString(serializer, index.readText()) }.getOrDefault(emptyList())

    @Synchronized fun add(note: String, app: String, screen: String, jpeg: ByteArray, thumb: ByteArray? = null): VisualMemory {
        dir.mkdirs()
        val m = VisualMemory(UUID.randomUUID().toString().take(8), note.trim().take(200), app.take(80), screen.take(120), System.currentTimeMillis())
        File(dir, "${m.id}.jpg").writeBytes(jpeg)
        thumb?.let { File(dir, "${m.id}-t.jpg").writeBytes(it) }
        val next = (_all.value + m).takeLast(MAX)
        (_all.value - next.toSet()).forEach { remove(it.id) }
        save(next)
        return m
    }

    private fun remove(id: String) { File(dir, "$id.jpg").delete(); File(dir, "$id-t.jpg").delete() }

    @Synchronized fun delete(id: String) { remove(id.filter { it.isLetterOrDigit() }); save(_all.value.filterNot { it.id == id }) }

    @Synchronized fun clear() { _all.value.forEach { remove(it.id) }; save(emptyList()) }

    fun image(id: String): ByteArray? = File(dir, "${id.filter { it.isLetterOrDigit() }}.jpg").takeIf { it.isFile }?.readBytes()
    fun thumb(id: String): ByteArray? = File(dir, "${id.filter { it.isLetterOrDigit() }}-t.jpg").takeIf { it.isFile }?.readBytes() ?: image(id)

    /** Best matches for [query] by note, app and screen words; newest first when nothing matches better. */
    fun search(query: String, limit: Int = 5): List<VisualMemory> = rank(_all.value, query).take(limit)

    private fun save(list: List<VisualMemory>) { dir.mkdirs(); index.writeText(json.encodeToString(serializer, list)); _all.value = list }

    companion object {
        const val MAX = 200
        private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        private fun words(s: String) = norm(s).split(Regex("[^a-z0-9]+")).filter { it.length > 2 }.toSet()

        fun rank(all: List<VisualMemory>, query: String): List<VisualMemory> {
            val q = words(query)
            return all.sortedWith(compareByDescending<VisualMemory> { (words(it.note + " " + it.app + " " + it.screen) intersect q).size }.thenByDescending { it.createdAt })
        }

        /** The request must ask to keep something: memories are never made on the agent's own initiative. */
        private val ASK = Regex("""(?i)\b(lembr\w*|guard\w*|salv\w*|anot\w*|memoriz\w*|marc\w* onde)\b""")
        fun userAsked(lastUserText: String) = ASK.containsMatchIn(lastUserText)
    }
}
