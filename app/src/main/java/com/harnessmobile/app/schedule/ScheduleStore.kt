package com.harnessmobile.app.schedule

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** Scheduled tasks, kept in a small JSON file like the memory store. */
class ScheduleStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(ScheduledTask.serializer())
    private val _tasks = MutableStateFlow(load())
    val tasks: StateFlow<List<ScheduledTask>> = _tasks.asStateFlow()

    private fun load(): List<ScheduledTask> =
        runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    fun get(id: String): ScheduledTask? = _tasks.value.firstOrNull { it.id == id }

    @Synchronized
    fun put(task: ScheduledTask) {
        val others = _tasks.value.filterNot { it.id == task.id }
        require(others.size < MAX_TASKS) { "No máximo $MAX_TASKS tarefas agendadas" }
        save(others + task)
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val next = _tasks.value.filterNot { it.id == id }
        if (next.size == _tasks.value.size) return false
        save(next)
        return true
    }

    private fun save(list: List<ScheduledTask>) {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(serializer, list))
        _tasks.value = list
    }

    companion object {
        const val MAX_TASKS = 30
    }
}
