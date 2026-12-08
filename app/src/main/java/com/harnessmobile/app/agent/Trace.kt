package com.harnessmobile.app.agent

import com.harnessmobile.app.sandbox.AssertionResult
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
    /** The screen right before this step (the fake screen in the sandbox; not kept for real runs). */
    val screenBefore: String? = null,
)

/**
 * Everything about one execution, saved as JSON in the app's private storage and never uploaded.
 * Tokens are estimates (about 4 characters each); providers do not all report real usage.
 */
@Serializable
data class RunTrace(
    val id: String,
    /** sandbox or real. */
    val mode: String,
    val scenarioId: String? = null,
    val scenarioTitle: String? = null,
    val prompt: String,
    val provider: String,
    val model: String,
    val startedAt: Long,
    var endedAt: Long = 0,
    val maxSteps: Int = 0,
    val maxMillis: Long = 0,
    val maxTokens: Int = 0,
    val trustMedium: Boolean = false,
    val trustHigh: Boolean = false,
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
    var assertions: List<AssertionResult> = emptyList(),
    /** Scenario runs: all assertions held. Free prompts: null. */
    var passed: Boolean? = null,
    /** running, done, stopped, error, cancelled. */
    var status: String = "running",
) {
    val durationMillis get() = (if (endedAt > 0) endedAt else System.currentTimeMillis()) - startedAt
}

/** Turns loop events into a [RunTrace]. [screen] gives the screen text before each step (sandbox only). */
class TraceRecorder(val trace: RunTrace, private val screen: (() -> String)? = null, private val onChange: (RunTrace) -> Unit = {}) {
    private val byCall = mutableMapOf<String, TraceStep>()

    fun on(event: AgentEvent) {
        when (event) {
            is AgentEvent.ToolStarted -> {
                val step = TraceStep(
                    trace.steps.size + 1, event.call.name, com.harnessmobile.app.tools.SensitiveData.mask(event.call.arguments.toString()).take(1_000),
                    screenBefore = screen?.let { runCatching { it() }.getOrNull()?.take(4_000) },
                )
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
    val id: String, val mode: String, val scenarioId: String?, val scenarioTitle: String?, val prompt: String,
    val provider: String, val model: String, val startedAt: Long, val durationMillis: Long, val steps: Int,
    val tokens: Int, val passed: Boolean?, val status: String, val stopReason: String?, val failed: List<String>,
)

fun RunTrace.summary() = RunSummary(
    id, mode, scenarioId, scenarioTitle, prompt.take(160), provider, model, startedAt, durationMillis, steps.size,
    tokensIn + tokensOut, passed, status, stopReason ?: error, assertions.filterNot { it.ok }.map { it.label },
)

/** Traces under [root]/<run-id>/trace.json, with whatever else the run left there (world snapshots, workspace). */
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

/** Per-model results: what "which model is best at this" is answered with. */
@Serializable
data class ScoreRow(
    val provider: String, val model: String, val runs: Int, val scenarioRuns: Int, val passed: Int,
    val passRate: Double?, val avgSteps: Double, val avgSeconds: Double, val avgTokens: Double, val topFailures: List<String>,
)

object Scoreboard {
    fun compute(runs: List<RunSummary>, scenarioId: String? = null): List<ScoreRow> =
        runs.filter { it.status != "running" && (scenarioId == null || it.scenarioId == scenarioId) }
            .groupBy { it.provider to it.model }
            .map { (key, list) ->
                val scenario = list.filter { it.passed != null }
                val failures = list.flatMap { r -> r.failed.ifEmpty { listOfNotNull(r.stopReason?.take(60)) } }
                ScoreRow(
                    key.first, key.second, list.size, scenario.size, scenario.count { it.passed == true },
                    if (scenario.isEmpty()) null else scenario.count { it.passed == true }.toDouble() / scenario.size,
                    list.map { it.steps }.average(), list.map { it.durationMillis / 1000.0 }.average(), list.map { it.tokens }.average(),
                    failures.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3).map { "${it.key} (${it.value}×)" },
                )
            }
            .sortedWith(compareByDescending<ScoreRow> { it.passRate ?: -1.0 }.thenBy { it.avgSteps })
}
