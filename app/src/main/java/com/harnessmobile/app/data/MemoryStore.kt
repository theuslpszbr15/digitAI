package com.harnessmobile.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class MemoryFact(val id: String, val text: String, val createdAt: Long)

/** Long-term facts the agent keeps across conversations; injected into every system prompt. */
class MemoryStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(MemoryFact.serializer())
    private val _facts = MutableStateFlow(load())
    val facts: StateFlow<List<MemoryFact>> = _facts.asStateFlow()

    private fun load(): List<MemoryFact> =
        runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    @Synchronized
    fun add(text: String): MemoryFact {
        val clean = text.trim().take(MAX_CHARS)
        require(clean.isNotEmpty()) { "Texto vazio" }
        _facts.value.firstOrNull { it.text.equals(clean, ignoreCase = true) }?.let { return it }
        val fact = MemoryFact(UUID.randomUUID().toString().take(8), clean, System.currentTimeMillis())
        save((_facts.value + fact).takeLast(MAX_FACTS))
        return fact
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val next = _facts.value.filterNot { it.id == id }
        if (next.size == _facts.value.size) return false
        save(next)
        return true
    }

    private fun save(list: List<MemoryFact>) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(serializer, list))
        _facts.value = list
    }

    companion object {
        const val MAX_FACTS = 60
        const val MAX_CHARS = 300
    }
}
