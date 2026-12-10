package com.harnessmobile.app.agent

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** One subagent at work, as its card shows it. */
data class SubAgentCard(
    val id: Long,
    val kind: String,
    val task: String,
    val model: String,
    val startedAt: Long,
    val step: Int = 0,
    /** What it is doing right now, in words ("Lendo g1.globo.com"). */
    val doing: String = "Começando",
    /** Site or app it is on. */
    val place: String = "",
    /** running, paused, done, cancelled, error. */
    val status: String = "running",
    val endedAt: Long = 0,
)

/**
 * Time de agentes: the cards of the subagents of the current task, side by side, with Pausar/Parar each.
 * Stopping one cancels only that subagent; the main agent gets "parado pelo usuário" and carries on.
 */
object SubAgentBoard {
    private val ids = AtomicLong()
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val paused = MutableStateFlow<Set<Long>>(emptySet())
    private val _cards = MutableStateFlow<List<SubAgentCard>>(emptyList())
    val cards: StateFlow<List<SubAgentCard>> = _cards

    /** Subagents running at the same time take turns on the approval card. */
    val approvals = Mutex()

    fun start(kind: String, task: String, model: String): Long {
        val id = ids.incrementAndGet()
        _cards.update { it + SubAgentCard(id, kind, task.take(160), model, System.currentTimeMillis()) }
        return id
    }

    fun attach(id: Long, job: Job) { jobs[id] = job }

    fun onEvent(id: Long, e: AgentEvent) {
        when (e) {
            is AgentEvent.Thinking -> set(id) { it.copy(step = e.step, doing = if (it.status == "paused") it.doing else "Pensando") }
            is AgentEvent.ToolStarted -> {
                val (doing, place) = describe(e.call.name, e.call.arguments)
                set(id) { it.copy(doing = doing, place = place.ifBlank { it.place }) }
            }
            else -> Unit
        }
    }

    fun finish(id: Long, status: String) {
        jobs.remove(id)
        paused.update { it - id }
        set(id) { it.copy(status = if (status == "running") "done" else status, endedAt = System.currentTimeMillis(), doing = if (status == "cancelled") "Parado" else "Terminou") }
    }

    fun pause(id: Long, on: Boolean) {
        if (_cards.value.none { it.id == id && it.status in setOf("running", "paused") }) return
        paused.update { if (on) it + id else it - id }
        set(id) { it.copy(status = if (on) "paused" else "running") }
    }

    fun stop(id: Long) { paused.update { it - id }; jobs[id]?.cancel() }

    suspend fun waitWhilePaused(id: Long) { if (id in paused.value) paused.first { id !in it } }

    /** A new task starts with an empty board. */
    fun clear() { if (jobs.isEmpty()) _cards.value = emptyList() }

    private fun set(id: Long, f: (SubAgentCard) -> SubAgentCard) = _cards.update { l -> l.map { if (it.id == id) f(it) else it } }

    internal fun describe(tool: String, args: kotlinx.serialization.json.JsonObject): Pair<String, String> {
        fun s(k: String) = (args[k] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
        fun host(u: String) = runCatching { java.net.URI(if (u.startsWith("http")) u else "https://$u").host?.removePrefix("www.") }.getOrNull().orEmpty()
        return when (tool) {
            "web_search" -> "Buscando “${s("query").take(40)}”" to "busca na web"
            "fetch_url" -> "Lendo ${host(s("url"))}" to host(s("url"))
            "browser_open" -> "Abrindo ${host(s("url"))}" to host(s("url"))
            "browser_click", "browser_click_by" -> "Clicando na página" to ""
            "browser_read" -> "Lendo a página" to ""
            "browser_scroll" -> "Rolando a página" to ""
            else -> tool to ""
        }
    }
}
