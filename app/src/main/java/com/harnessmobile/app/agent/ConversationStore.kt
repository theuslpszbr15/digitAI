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
}

@Serializable
data class ConversationMeta(val id: String, val title: String, val createdAt: Long, val updatedAt: Long)

@Serializable
data class Conversation(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val history: List<ChatMessage> = emptyList(),
    val items: List<UiItem> = emptyList(),
    val todos: List<Todo> = emptyList(),
) {
    val meta get() = ConversationMeta(id, title, createdAt, updatedAt)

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
}
