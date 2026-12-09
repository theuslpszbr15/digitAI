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
 * Tokens are what the provider reported when it did ([realTokens]), otherwise estimates (about 4 characters each).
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
    /** Calls whose tokens came from the provider's own usage report rather than an estimate. */
    var realTokenCalls: Int = 0,
    var answer: String? = null,
    var stopReason: String? = null,
    var error: String? = null,
    /** running, done, stopped, error, cancelled. */
    var status: String = "running",
    /**
     * Whether the goal was actually reached, as checked by the user after the run: "ok", "wrong" or null (not checked).
     * Finishing without an error is not success: the model may have answered wrong or given up.
     */
    var verdict: String? = null,
    /** Estimated cost in US dollars from the provider's prices (0 when no price is set). */
    var costUsd: Double = 0.0,
    /** Why this model was chosen: "ativo", "roteador: simples" or "reserva". */
    var route: String? = null,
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
                // Browser trace: where the step ended (URL and title) and the locator it used.
                if (event.call.name.startsWith("browser_")) {
                    val url = Regex("""(?m)^URL: (\S+)""").find(event.output)?.groupValues?.get(1)
                    val title = Regex("""(?m)^Título: (.+)$""").find(event.output)?.groupValues?.get(1)
                    val by = event.call.arguments["by"]?.toString()?.trim('"')
                    val value = event.call.arguments["value"]?.toString()?.trim('"')
                    if (url != null || by != null) trace.notes += "Navegador: ${event.call.name}" +
                        (by?.let { " [$it=\"$value\"]" } ?: "") + (url?.let { " → $it" } ?: "") + (title?.let { " ($it)" } ?: "")
                }
            }
            is AgentEvent.AssistantText -> { trace.messages += event.text; trace.answer = event.text }
            is AgentEvent.Usage -> { trace.modelCalls++; trace.tokensIn += event.tokensIn; trace.tokensOut += event.tokensOut; if (event.real) trace.realTokenCalls++ }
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
    val verdict: String? = null,
    val costUsd: Double = 0.0,
    val route: String? = null,
    val realTokens: Boolean = false,
)

fun RunTrace.summary() = RunSummary(
    id, prompt.take(160), provider, model, startedAt, durationMillis, steps.size, tokensIn + tokensOut, status, stopReason ?: error, verdict, costUsd, route, modelCalls > 0 && realTokenCalls == modelCalls,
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

    /** Records whether the run reached its goal ("ok", "wrong" or null to clear). */
    fun setVerdict(id: String, verdict: String?) {
        require(verdict == null || verdict == "ok" || verdict == "wrong") { "veredito inválido" }
        val trace = load(id) ?: throw IllegalArgumentException("Execução não encontrada")
        trace.verdict = verdict
        save(trace)
    }
}

/**
 * Per-model results on this phone. Success counts only runs the user checked as right ("Fez certo"); runs that ended
 * without an error but were never checked are "sem verificação", never success.
 */
@Serializable
data class ScoreRow(
    val provider: String, val model: String, val runs: Int, val verified: Int, val correct: Int, val unverified: Int,
    /** correct / verified; null while nothing was checked. */
    val successRate: Double?,
    val avgSteps: Double, val avgSeconds: Double, val avgTokens: Double, val topFailures: List<String>,
    val avgCostUsd: Double = 0.0,
)

object Scoreboard {
    fun compute(runs: List<RunSummary>): List<ScoreRow> =
        runs.filter { it.status != "running" }
            .groupBy { it.provider to it.model }
            .map { (key, list) ->
                val checked = list.filter { it.verdict != null }
                val correct = checked.count { it.verdict == "ok" }
                val failures = list.filter { it.verdict == "wrong" || it.status !in setOf("done") }
                    .map { r -> if (r.verdict == "wrong") "fez errado" else r.stopReason?.take(60) ?: r.status }
                ScoreRow(
                    key.first, key.second, list.size, checked.size, correct, list.size - checked.size,
                    if (checked.isEmpty()) null else correct.toDouble() / checked.size,
                    list.map { it.steps }.average(), list.map { it.durationMillis / 1000.0 }.average(), list.map { it.tokens }.average(),
                    failures.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(3).map { "${it.key} (${it.value}×)" },
                    list.map { it.costUsd }.average(),
                )
            }
            .sortedWith(compareByDescending<ScoreRow> { it.successRate ?: -1.0 }.thenBy { it.avgSteps })
}
