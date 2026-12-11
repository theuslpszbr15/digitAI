package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.tools.Todo
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
sealed interface UiItem {
    val id: Long

    @Serializable @SerialName("user")
    data class User(override val id: Long, val text: String, val thumbs: List<String> = emptyList()) : UiItem

    @Serializable @SerialName("assistant")
    data class Assistant(override val id: Long, val text: String) : UiItem

    @Serializable @SerialName("tool")
    data class Tool(
        override val id: Long,
        val callId: String,
        val name: String,
        val args: String,
        val output: String? = null,
        val hasImage: Boolean = false,
        val isError: Boolean = false,
    ) : UiItem

    @Serializable @SerialName("info")
    data class Info(override val id: Long, val text: String, val isError: Boolean = false) : UiItem

    /** What the model reasoned before a step (only when the provider sends it). */
    @Serializable @SerialName("thought")
    data class Thought(override val id: Long, val text: String) : UiItem
}

@Serializable
data class ConversationMeta(val id: String, val title: String, val createdAt: Long, val updatedAt: Long, val projectId: String? = null, val auto: String? = null)

@Serializable
data class Conversation(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val history: List<ChatMessage> = emptyList(),
    val items: List<UiItem> = emptyList(),
    val todos: List<Todo> = emptyList(),
    /** Projeto the conversation belongs to (its instructions go into the prompt). */
    val projectId: String? = null,
    /** Set for runs nobody started from the chat (rotina, agendada, gatilho, notificação): listed under Automações. */
    val auto: String? = null,
) {
    val meta get() = ConversationMeta(id, title, createdAt, updatedAt, projectId, auto)

    /** Screenshots are only useful to the model during a run; never write them to disk or the cloud. */
    fun withoutImages(): Conversation = copy(
        history = history.map {
            when (it) {
                is ChatMessage.ToolResult -> if (it.image != null) it.copy(image = null) else it
                is ChatMessage.User -> if (it.images.isNotEmpty()) it.copy(images = emptyList()) else it
                else -> it
            }
        },
    )

    companion object {
        fun titleFrom(text: String): String {
            val line = text.trim().lineSequence().first().trim()
            return if (line.length <= 48) line else line.take(47).trimEnd() + "…"
        }
    }
}

val ConversationJson = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

/** One JSON file per conversation under [dir]; small enough to load fully. */
class ConversationStore(private val dir: File) {
    init { dir.mkdirs() }

    private fun file(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) { "id inválido" }
        return File(dir, "$id.json")
    }

    fun list(): List<ConversationMeta> = dir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { runCatching { load(it.nameWithoutExtension)?.meta }.getOrNull() }
        .sortedByDescending { it.updatedAt }

    /** Conversations whose title or messages contain every word of [query] (accents ignored), with a snippet around the hit. */
    fun search(query: String, limit: Int = 30): List<Pair<ConversationMeta, String>> {
        val words = ShortcutRules.words(query).ifEmpty { return emptyList() }
        fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return list().mapNotNull { meta ->
            val c = load(meta.id) ?: return@mapNotNull null
            val texts = listOf(c.title) + c.items.mapNotNull { when (it) { is UiItem.User -> it.text; is UiItem.Assistant -> it.text; else -> null } }
            val all = norm(texts.joinToString("\n"))
            if (!words.all { it in all }) return@mapNotNull null
            val hit = texts.firstOrNull { t -> words.any { it in norm(t) } }.orEmpty()
            val at = norm(hit).indexOf(words.first()).coerceAtLeast(0)
            meta to hit.substring(maxOf(0, at - 40), minOf(hit.length, at + 80)).replace('\n', ' ')
        }.take(limit)
    }

    fun load(id: String): Conversation? {
        val f = file(id)
        if (!f.isFile) return null
        return runCatching { ConversationJson.decodeFromString(Conversation.serializer(), f.readText()) }.getOrNull()
    }

    fun save(conversation: Conversation) {
        val f = file(conversation.id)
        val tmp = File(dir, "${conversation.id}.tmp")
        tmp.writeText(ConversationJson.encodeToString(Conversation.serializer(), conversation.withoutImages()))
        if (!tmp.renameTo(f)) {
            f.delete()
            tmp.renameTo(f)
        }
    }

    fun delete(id: String) {
        file(id).delete()
    }

    /**
     * Every conversation as one JSON file to move to another phone. No API key or integration token lives in a
     * conversation, and anything shaped like one that a tool printed is blanked out before it leaves.
     */
    fun exportAll(): String {
        val all = list().mapNotNull { load(it.id) }
        val body = kotlinx.serialization.json.buildJsonObject {
            put("format", kotlinx.serialization.json.JsonPrimitive(EXPORT_FORMAT))
            put("version", kotlinx.serialization.json.JsonPrimitive(1))
            put("exportedAt", kotlinx.serialization.json.JsonPrimitive(System.currentTimeMillis()))
            put("conversations", ConversationJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(Conversation.serializer()), all))
        }
        return scrub(body.toString())
    }

    /** Adds the conversations of an exported file; one that already exists here keeps the local copy. Returns how many were added. */
    fun importAll(text: String): Int {
        // A file from elsewhere may carry keys, passwords or CPFs that this phone never had: clean it on the way in too.
        val root = ConversationJson.parseToJsonElement(scrub(text)) as? kotlinx.serialization.json.JsonObject
            ?: throw IllegalArgumentException("Arquivo inválido")
        require((root["format"] as? kotlinx.serialization.json.JsonPrimitive)?.content == EXPORT_FORMAT) { "Este arquivo não é uma exportação de conversas do Digit" }
        val list = ConversationJson.decodeFromJsonElement(
            kotlinx.serialization.builtins.ListSerializer(Conversation.serializer()), root["conversations"] ?: throw IllegalArgumentException("Arquivo sem conversas"),
        )
        var added = 0
        for (c in list) {
            if (!c.id.matches(Regex("[A-Za-z0-9_-]{1,64}")) || file(c.id).isFile) continue
            save(c); added++
        }
        return added
    }

    companion object {
        const val EXPORT_FORMAT = "digit-conversations"
        private val SECRET = Regex(
            """(sk-[A-Za-z0-9_-]{16,}|gsk_[A-Za-z0-9]{16,}|nvapi-[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|""" +
                """AIza[0-9A-Za-z_-]{30,}|xox[abpr]-[A-Za-z0-9-]{10,}|(?i:bearer)\s+[A-Za-z0-9._~+/=-]{16,})""",
        )
        fun scrubSecrets(text: String): String = SECRET.replace(text, "[chave removida]")

        /** `senha: x`, `"password":"x"`, `api_key=x`, also inside JSON-escaped strings; the name stays, the value goes. */
        private val LABELED = Regex(
            """(?i)\b(api[_-]?key|apikey|access[_-]?token|refresh[_-]?token|auth[_-]?token|token|secret|client[_-]?secret|senha|password|passwd|pwd|pin)\b(\\?["']?\s*[:=]\s*\\?["']?)([^\s"'\\,;}\]]{4,})""",
        )

        /** Keys (known shapes and labeled ones), passwords, CPFs and card numbers. */
        fun scrub(text: String): String {
            val cleaned = LABELED.replace(scrubSecrets(text)) { m -> "${m.groupValues[1]}${m.groupValues[2]}[removido]" }
            // CPF/card masking only inside JSON strings: a 13-digit timestamp can pass the card check.
            return JSON_STRING.replace(cleaned) { m -> com.harnessmobile.app.tools.SensitiveData.mask(m.value) }
        }

        private val JSON_STRING = Regex(""""(?:[^"\\]|\\.)*"""")
    }
}
