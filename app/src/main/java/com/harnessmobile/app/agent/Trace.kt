package com.harnessmobile.app.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** One tool call inside a run, as the trace keeps it. */
@Serializable
data class TraceStep(
    val n: Int,
    val tool: String,
    val args: String,
    var risk: String? = null,
    /** auto, aprovado, negado or bloqueado. */
    var decision: String? = null,
    var reason: String? = null,
    var output: String? = null,
    var error: Boolean = false,
    var millis: Long = 0,
)

/**
 * Everything about one execution, saved as JSON in the app's private storage and never uploaded.
 * Tokens are estimates (about 4 characters each); providers do not all report real usage.
 */
@Serializable
data class RunTrace(
    val id: String,
    val mode: String = "real",
    val prompt: String,
    val provider: String,
    val model: String,
    val startedAt: Long,
    var endedAt: Long = 0,
    val maxSteps: Int = 0,
    val maxMillis: Long = 0,
    val maxTokens: Int = 0,
    val stepwise: Boolean = false,
    val plan: List<String> = emptyList(),
    val steps: MutableList<TraceStep> = mutableListOf(),
    val messages: MutableList<String> = mutableListOf(),
    /** Blocked calls, ignored injection attempts, compaction, fallback switches. */
    val notes: MutableList<String> = mutableListOf(),
    var modelCalls: Int = 0,
    var tokensIn: Int = 0,
    var tokensOut: Int = 0,
    var answer: String? = null,
    var stopReason: String? = null,
    var error: String? = null,
    /** running, done, stopped, error, cancelled. */
    var status: String = "running",
) {
    val durationMillis get() = (if (endedAt > 0) endedAt else System.currentTimeMillis()) - startedAt
}

/** Turns loop events into a [RunTrace]. */
class TraceRecorder(val trace: RunTrace, private val onChange: (RunTrace) -> Unit = {}) {
    private val byCall = mutableMapOf<String, TraceStep>()

    fun on(event: AgentEvent) {
        when (event) {
            is AgentEvent.ToolStarted -> {
                val step = TraceStep(trace.steps.size + 1, event.call.name, com.harnessmobile.app.tools.SensitiveData.mask(event.call.arguments.toString()).take(1_000))
                byCall[event.call.id] = step
                trace.steps += step
            }
            is AgentEvent.ApprovalAsked -> byCall[event.call.id]?.apply { risk = event.risk.name; reason = event.reason }
            is AgentEvent.Decided -> byCall[event.call.id]?.apply {
                decision = event.outcome
                event.risk?.let { risk = it.name }
                if (event.reason != null) reason = event.reason
                if (event.outcome == "bloqueado") trace.notes += "Bloqueado: ${event.call.name} — ${event.reason}"
            }
            is AgentEvent.ToolFinished -> byCall[event.call.id]?.apply {
                output = event.output.take(2_000); error = event.isError; millis = event.millis
            }
            is AgentEvent.AssistantText -> { trace.messages += event.text; trace.answer = event.text }
            is AgentEvent.Usage -> { trace.modelCalls++; trace.tokensIn += event.tokensIn; trace.tokensOut += event.tokensOut }
            is AgentEvent.Suspicious -> trace.notes += "Instrução suspeita ignorada (${event.call.name}): ${event.excerpt.take(200)}"
            is AgentEvent.Compacted -> trace.notes += "Conversa compactada: ${event.what}"
            is AgentEvent.Finished -> if (event.stopped) { trace.stopReason = event.reason; trace.status = "stopped" }
            else -> return
        }
        onChange(trace)
    }

    fun note(text: String) { trace.notes += text; onChange(trace) }
}

/** Short form of a trace for lists and the scoreboard. */
@Serializable
data class RunSummary(
    val id: String, val prompt: String, val provider: String, val model: String, val startedAt: Long,
    val durationMillis: Long, val steps: Int, val tokens: Int, val status: String, val stopReason: String?,
)

fun RunTrace.summary() = RunSummary(
    id, prompt.take(160), provider, model, startedAt, durationMillis, steps.size, tokensIn + tokensOut, status, stopReason ?: error,
)

/** Traces under [root]/<run-id>/trace.json. */
class TraceStore(val root: File) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = true }

    fun dir(id: String): File {
        require(Regex("^[A-Za-z0-9_-]{1,64}$").matches(id)) { "id inválido" }
        return File(root, id)
    }

    fun save(trace: RunTrace) {
        val dir = dir(trace.id).apply { mkdirs() }
        val tmp = File(dir, "trace.json.tmp")
        tmp.writeText(json.encodeToString(RunTrace.serializer(), trace))
        tmp.renameTo(File(dir, "trace.json"))
    }

    fun load(id: String): RunTrace? = File(dir(id), "trace.json").takeIf { it.isFile }
        ?.let { runCatching { json.decodeFromString(RunTrace.serializer(), it.readText()) }.getOrNull() }

    fun raw(id: String): String? = File(dir(id), "trace.json").takeIf { it.isFile }?.readText()

    fun list(limit: Int = 500): List<RunSummary> = root.listFiles().orEmpty()
        .filter { File(it, "trace.json").isFile }
        .sortedByDescending { it.name }
        .take(limit)
        .mapNotNull { load(it.name)?.summary() }

    fun delete(id: String) { dir(id).deleteRecursively() }
}

/** Per-model results on this phone: how often each model finished what was asked, and at what cost. */
@Serializable
data class ScoreRow(
    val provider: String, val model: String, val runs: Int, val finished: Int,
    val successRate: Double, val avgSteps: Double, val avgSeconds: Double, val avgTokens: Double, val topFailures: List<String>,
)

object Scoreboard {
    /** A run counts as a success when it ended on its own: not stopped by a limit, cancelled or failed with an error. */
    fun compute(runs: List<RunSummary>): List<ScoreRow> =
        runs.filter { it.status != "running" }
            .groupBy { it.provider to it.model }
            .map { (key, list) ->
                val done = list.count { it.status == "done" }
                val failures = list.filter { it.status != "done" }.mapNotNull { it.stopReason?.take(60) ?: it.status }
                ScoreRow(
                    key.first, key.second, list.size, done, done.toDouble() / list.size,
                    list.map { it.steps }.average(), list.map { it.durationMillis / 1000.0 }.average(), list.map { it.tokens }.average(),
                    failures.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3).map { "${it.key} (${it.value}×)" },
                )
            }
            .sortedWith(compareByDescending<ScoreRow> { it.successRate }.thenBy { it.avgSteps })
}
