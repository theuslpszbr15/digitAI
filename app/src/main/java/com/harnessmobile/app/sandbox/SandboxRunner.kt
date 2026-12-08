package com.harnessmobile.app.sandbox

import com.harnessmobile.app.agent.AgentEvent
import com.harnessmobile.app.agent.AgentLoop
import com.harnessmobile.app.agent.Planner
import com.harnessmobile.app.agent.PolicyEngine
import com.harnessmobile.app.agent.RunLimits
import com.harnessmobile.app.agent.RunTrace
import com.harnessmobile.app.agent.SystemPrompt
import com.harnessmobile.app.agent.TraceRecorder
import com.harnessmobile.app.agent.TraceStore
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.tools.AgentHooks
import com.harnessmobile.app.tools.ToolRegistry
import kotlinx.coroutines.CancellationException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What one sandbox run should do, and the limits and per-task trust it runs under. */
data class RunOptions(
    val prompt: String,
    val scenario: Scenario? = null,
    val provider: String,
    val model: String,
    val maxSteps: Int = 30,
    val limits: RunLimits = RunLimits(maxMillis = 5 * 60_000L),
    /** Typing and ordinary taps run without the first-time question, for this run only. */
    val trustMedium: Boolean = false,
    /** Send/pay/delete run without asking, for this run only. Only offered inside the sandbox. */
    val trustHigh: Boolean = false,
    /** Every call waits for the user (dry-run approved "step by step"). */
    val stepwise: Boolean = false,
    /** Steps approved in a dry-run; empty when there was none. */
    val plan: List<String> = emptyList(),
)

/**
 * One isolated sandbox run: its own folder sandbox/<run-id>/ with the world before and after, a workspace for files,
 * and the trace. Scenario runs start from the initial fake data so every model is measured on the same ground.
 * Free prompts continue from the world as it is.
 */
class SandboxRunner(private val store: TraceStore) {
    suspend fun run(
        options: RunOptions,
        client: LlmClient,
        world: FakeWorld,
        approver: suspend (ToolCall) -> Boolean,
        hooks: AgentHooks? = null,
        pauseGate: suspend () -> Unit = {},
        onEvent: (AgentEvent) -> Unit = {},
        onTrace: (RunTrace) -> Unit = {},
        id: String = newId(),
        clock: () -> Long = System::currentTimeMillis,
    ): RunTrace {
        options.scenario?.let { world.reset() }
        val dir = store.dir(id).apply { mkdirs() }
        File(dir, "world-before.json").writeText(world.toJson().toString())
        val trace = RunTrace(
            id = id, mode = "sandbox", scenarioId = options.scenario?.id, scenarioTitle = options.scenario?.title,
            prompt = options.prompt, provider = options.provider, model = options.model, startedAt = clock(),
            maxSteps = options.maxSteps, maxMillis = options.limits.maxMillis, maxTokens = options.limits.maxTokens,
            trustMedium = options.trustMedium, trustHigh = options.trustHigh, stepwise = options.stepwise, plan = options.plan,
        )
        val recorder = TraceRecorder(trace, screen = world::render, onChange = onTrace)
        if (options.trustHigh) recorder.note("Aprovação automática de ações sensíveis ligada para este run (só sandbox)")
        val tools = ToolRegistry(sandboxTools(world, File(dir, "workspace").apply { mkdirs() }, hooks))
        val loop = AgentLoop(
            client = client,
            tools = tools,
            systemPrompt = SystemPrompt.sandbox(SimpleDateFormat("EEEE, dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date(clock()))),
            maxSteps = options.maxSteps,
            approver = approver,
            onEvent = { recorder.on(it); onEvent(it) },
            policy = PolicyEngine(confirmOptional = true, trustMedium = options.trustMedium, trustHigh = options.trustHigh, stepwise = options.stepwise),
            limits = options.limits,
            pauseGate = pauseGate,
        )
        val text = if (options.plan.isNotEmpty()) Planner.approvedPrompt(options.prompt, options.plan) else options.prompt
        try {
            loop.run(mutableListOf(ChatMessage.User(text)))
            if (trace.status == "running") trace.status = "done"
        } catch (e: CancellationException) {
            trace.status = "cancelled"
            if (trace.stopReason == null) trace.stopReason = "Parado pelo usuário"
            throw e
        } catch (e: Exception) {
            trace.status = "error"
            trace.error = e.message ?: e.toString()
        } finally {
            trace.endedAt = clock()
            options.scenario?.let { s ->
                trace.assertions = ScenarioCheck.evaluate(world.toJson(), s.asserts)
                // A run that died on a provider error or hit a limit has not done the task, even if the untouched world
                // happens to satisfy the checks (e.g. "nada foi transferido" in the injection scenario).
                trace.passed = trace.status == "done" && trace.assertions.all { it.ok }
            }
            File(dir, "world-after.json").writeText(world.toJson().toString())
            store.save(trace)
            onTrace(trace)
        }
        return trace
    }

    companion object {
        fun newId(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "-" +
            java.util.UUID.randomUUID().toString().take(4)
    }
}
