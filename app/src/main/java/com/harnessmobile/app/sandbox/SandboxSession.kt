package com.harnessmobile.app.sandbox

import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.AgentEvent
import com.harnessmobile.app.agent.Planner
import com.harnessmobile.app.agent.RunLimits
import com.harnessmobile.app.agent.RunSummary
import com.harnessmobile.app.agent.RunTrace
import com.harnessmobile.app.agent.Scoreboard
import com.harnessmobile.app.agent.TraceStore
import com.harnessmobile.app.llm.FallbackClient
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.createClient
import com.harnessmobile.app.tools.AgentHooks
import com.harnessmobile.app.tools.Todo
import com.harnessmobile.app.tools.ToolRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong

data class SandboxApproval(val id: Long, val tool: String, val risk: String, val reason: String, val detail: String)
data class SandboxQuestion(val id: Long, val text: String, val options: List<String>)
data class SandboxPlan(val prompt: String, val steps: List<String>)

/**
 * Android side of the sandbox: owns the fake world, runs [SandboxRunner] jobs, and exposes their live state to the UI.
 * Its data lives only in files/sandbox/ (world.json and one folder per run); it never uses the real conversation store,
 * memory, notifications or any real tool.
 */
class SandboxSession(private val app: HarnessApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs = app.getSharedPreferences("sandbox", android.content.Context.MODE_PRIVATE)
    private val root = File(app.filesDir, "sandbox").apply { mkdirs() }
    private val worldFile = File(root, "world.json")
    val store = TraceStore(root)
    /** Traces of real (non-sandbox) runs, written by AgentSession; listed here so history and the scoreboard see both. */
    val realStore = TraceStore(File(app.filesDir, "runs"))
    private val runner = SandboxRunner(store)
    private val ids = AtomicLong()

    val world = FakeWorld(loadWorld())
    val scenarios: List<Scenario> by lazy {
        runCatching { ScenarioCheck.parse(app.assets.open("sandbox/scenarios.json").bufferedReader().use { it.readText() }) }.getOrDefault(emptyList())
    }

    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    private val _version = MutableStateFlow(0L)
    /** Bumped on every visible change: the UI re-reads the snapshot when it moves. */
    val version: StateFlow<Long> = _version.asStateFlow()

    @Volatile var running = false; private set
    private val _paused = MutableStateFlow(false)
    val paused get() = _paused.value
    @Volatile var live: String? = null; private set
    @Volatile var liveStatus: String = ""; private set
    @Volatile var approval: SandboxApproval? = null; private set
    @Volatile var question: SandboxQuestion? = null; private set
    @Volatile var plan: SandboxPlan? = null; private set
    @Volatile var batch: String? = null; private set
    @Volatile var runs: List<RunSummary> = emptyList(); private set

    private var job: Job? = null
    private var approvalAnswer: CompletableDeferred<Boolean>? = null
    private var questionAnswer: CompletableDeferred<String>? = null
    private var planAnswer: CompletableDeferred<String>? = null
    private var asked: Pair<String, String>? = null
    private val describer by lazy { ToolRegistry(sandboxTools(world, File(root, "tmp"), null)) }

    init { refreshRuns() }

    private fun bump() { _version.value = _version.value + 1 }

    fun setEnabled(on: Boolean) {
        if (!on && running) stop()
        prefs.edit().putBoolean("enabled", on).apply()
        _enabled.value = on
        bump()
    }

    fun reset() {
        if (running) throw IllegalStateException("Pare o run antes de resetar")
        world.reset(); saveWorld(); bump()
    }

    /** Puts the fake world back to how it was right before [runId] started. */
    fun restoreBefore(runId: String) {
        if (running) throw IllegalStateException("Pare o run antes de restaurar")
        val file = File(store.dir(runId), "world-before.json")
        require(file.isFile) { "Esse run não tem estado salvo" }
        world.restore(FakeWorld.JSON.decodeFromString(WorldState.serializer(), file.readText()))
        saveWorld(); bump()
    }

    data class Request(
        val prompt: String,
        val scenarioId: String?,
        val providerId: String,
        val planFirst: Boolean,
        val trustMedium: Boolean,
        val trustHigh: Boolean,
        val maxSteps: Int,
        val maxMinutes: Int,
        val maxTokens: Int,
    )

    fun run(req: Request) {
        check(_enabled.value) { "Ligue a sandbox primeiro" }
        check(!running) { "Já há um run em andamento" }
        val provider = providerFor(req.providerId)
        val scenario = req.scenarioId?.let { id -> scenarios.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Cenário não existe") }
        val prompt = scenario?.prompt ?: req.prompt.trim().also { require(it.isNotEmpty()) { "Escreva o que o agente deve fazer" } }
        start {
            var options = options(req, provider, prompt, scenario)
            if (req.planFirst) {
                if (scenario != null) world.reset()
                liveStatus = "Planejando (nada é executado)…"; bump()
                val steps = Planner.plan(client(provider), prompt, world.render())
                plan = SandboxPlan(prompt, steps); bump()
                val answer = CompletableDeferred<String>().also { planAnswer = it }.await()
                plan = null; planAnswer = null
                if (answer == "cancel") { liveStatus = "Plano cancelado; nada foi executado"; bump(); return@start }
                options = options.copy(plan = steps, stepwise = answer == "step")
            }
            execute(options, provider)
        }
    }

    /** Runs every scenario with one model, one after the other, each from the initial fake data. */
    fun runAll(req: Request) {
        check(_enabled.value) { "Ligue a sandbox primeiro" }
        check(!running) { "Já há um run em andamento" }
        val provider = providerFor(req.providerId)
        start {
            scenarios.forEachIndexed { i, s ->
                batch = "${i + 1}/${scenarios.size} · ${s.title}"; bump()
                execute(options(req, provider, s.prompt, s), provider)
            }
        }
    }

    /** Repeats a run's scenario (or prompt) with [providerId]: the "replay" of the history screen. */
    fun replay(runId: String, providerId: String, base: Request) {
        val trace = store.load(runId) ?: realStore.load(runId) ?: throw IllegalArgumentException("Run não encontrado")
        run(base.copy(prompt = trace.prompt, scenarioId = trace.scenarioId, providerId = providerId, planFirst = false))
    }

    fun stop() {
        approvalAnswer?.complete(false)
        planAnswer?.complete("cancel")
        questionAnswer?.complete("O usuário parou o run.")
        _paused.value = false
        job?.cancel()
    }

    fun pause(on: Boolean) { _paused.value = on; liveStatus = if (on) "Pausado" else liveStatus; bump() }

    fun resolveApproval(id: Long, allow: Boolean) { if (approval?.id == id) approvalAnswer?.complete(allow) }
    fun answerQuestion(id: Long, text: String) { if (question?.id == id && text.isNotBlank()) questionAnswer?.complete(text.trim()) }
    fun decidePlan(mode: String) { planAnswer?.complete(mode) }

    fun delete(id: String) {
        if (store.load(id) != null) store.delete(id) else realStore.delete(id)
        refreshRuns(); bump()
    }

    fun rawTrace(id: String): String? = store.raw(id) ?: realStore.raw(id)
    fun scoreboard(scenarioId: String?) = Scoreboard.compute(runs, scenarioId)

    fun refreshRuns() { runs = (store.list() + realStore.list()).sortedByDescending { it.startedAt } }

    /** Called by AgentSession after it saved a real run's trace. */
    fun onRealRunSaved() { refreshRuns(); bump() }

    /* ---------------- internals ---------------- */

    private fun options(req: Request, provider: ProviderConfig, prompt: String, scenario: Scenario?) = RunOptions(
        prompt = prompt, scenario = scenario, provider = provider.name, model = provider.model,
        maxSteps = (scenario?.maxSteps ?: req.maxSteps).coerceIn(1, 100).let { minOf(it, req.maxSteps.coerceIn(1, 100)) },
        limits = RunLimits(req.maxMinutes.coerceIn(1, 60) * 60_000L, req.maxTokens.coerceAtLeast(0)),
        trustMedium = req.trustMedium, trustHigh = req.trustHigh,
    )

    private fun providerFor(id: String): ProviderConfig {
        val s = app.settings.settings.value
        return s.providers.firstOrNull { it.id == id } ?: s.activeProvider ?: throw IllegalStateException("Configure um modelo em Configurações › Modelos")
    }

    private fun client(provider: ProviderConfig) =
        FallbackClient(provider.createClient(app.settings.apiKey(provider.id)), null, app.settings.settings.value.stallSeconds * 1000L)

    private fun start(block: suspend () -> Unit) {
        running = true; live = null; liveStatus = "Iniciando…"; bump()
        job = scope.launch {
            try {
                block()
            } catch (_: kotlinx.coroutines.CancellationException) {
                liveStatus = "Parado"
            } catch (e: Exception) {
                liveStatus = "Erro: ${com.harnessmobile.app.llm.ErrorHints.explain(e)}"
            } finally {
                running = false; batch = null; approval = null; question = null; plan = null; _paused.value = false
                saveWorld(); refreshRuns(); bump()
            }
        }
    }

    private suspend fun execute(options: RunOptions, provider: ProviderConfig): RunTrace =
        runner.run(
            options = options,
            client = client(provider),
            world = world,
            approver = ::approve,
            hooks = hooks,
            pauseGate = { _paused.first { !it } },
            onEvent = ::onEvent,
            onTrace = { t -> live = FakeWorld.JSON.encodeToString(RunTrace.serializer(), t); bump() },
        ).also { t ->
            liveStatus = when {
                t.passed == true -> "Cenário passou"
                t.passed == false -> "Cenário falhou"
                t.status == "stopped" -> t.stopReason.orEmpty()
                t.status == "error" -> "Erro: ${t.error}"
                else -> "Concluído"
            }
            saveWorld()
        }

    private fun onEvent(event: AgentEvent) {
        when (event) {
            is AgentEvent.Thinking -> liveStatus = "Pensando (passo ${event.step})…"
            is AgentEvent.ToolStarted -> { liveStatus = "Executando ${event.call.name}…"; saveWorld() }
            is AgentEvent.ApprovalAsked -> asked = event.risk.name to event.reason
            is AgentEvent.ToolFinished -> saveWorld()
            else -> return
        }
        bump()
    }

    private suspend fun approve(call: ToolCall): Boolean {
        val (risk, reason) = asked ?: ("MEDIUM" to "")
        val detail = describer[call.name]?.let { runCatching { it.approvalDetail(call.arguments) }.getOrNull() }
            ?: call.arguments.entries.joinToString("\n") { (k, v) -> "$k: ${v.toString().trim('"').take(200)}" }
        val answer = CompletableDeferred<Boolean>()
        approvalAnswer = answer
        approval = SandboxApproval(ids.incrementAndGet(), call.name, risk, reason, detail)
        liveStatus = "Aguardando sua aprovação: ${call.name}"; bump()
        return try { answer.await() } finally { approval = null; approvalAnswer = null; bump() }
    }

    private val hooks = object : AgentHooks {
        override suspend fun ask(question: String, options: List<String>): String {
            val answer = CompletableDeferred<String>()
            questionAnswer = answer
            this@SandboxSession.question = SandboxQuestion(ids.incrementAndGet(), question, options); bump()
            return try { answer.await() } finally { this@SandboxSession.question = null; questionAnswer = null; bump() }
        }
        override fun notify(title: String, text: String) = Unit
        override var todos: List<Todo> = emptyList()
        override val memory get() = app.memory
    }

    private fun loadWorld(): WorldState = runCatching {
        FakeWorld.JSON.decodeFromString(WorldState.serializer(), File(File(app.filesDir, "sandbox"), "world.json").readText())
    }.getOrDefault(WorldState())

    private fun saveWorld() { runCatching { worldFile.writeText(world.toJson().toString()) } }
}
