package com.harnessmobile.app.agent

import android.content.Intent
import android.os.Build
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.data.AppSettings
import com.harnessmobile.app.data.CloudClient
import com.harnessmobile.app.data.ConversationSync
import com.harnessmobile.app.data.SyncedSettings
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.FallbackClient
import com.harnessmobile.app.llm.ImageData
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.createClient
import com.harnessmobile.app.llm.isLocal
import com.harnessmobile.app.llm.seesImages
import com.harnessmobile.app.mcp.McpClient
import com.harnessmobile.app.mcp.mcpTools
import com.harnessmobile.app.tools.AgentHooks
import com.harnessmobile.app.tools.Todo
import com.harnessmobile.app.tools.ToolGroups
import com.harnessmobile.app.tools.ToolRegistry
import com.harnessmobile.app.tools.agentTools
import com.harnessmobile.app.tools.browserTools
import com.harnessmobile.app.tools.GenerateImage as GenerateImageTool
import com.harnessmobile.app.tools.phoneExtraTools
import com.harnessmobile.app.tools.phoneTools
import com.harnessmobile.app.tools.linuxTools
import com.harnessmobile.app.tools.scheduleTools
import com.harnessmobile.app.tools.systemTools
import com.harnessmobile.app.tools.webTools
import com.harnessmobile.app.tools.workspaceTools
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

data class ApprovalRequest(
    val id: Long,
    val toolName: String,
    val summary: String,
    val risk: String = "",
    val reason: String = "",
    /** Masked screenshot of the screen at the moment of asking, as a data: URL; null when it could not be taken. */
    val image: String? = null,
    /** The app in front; when set, "Sempre neste app" may be offered (only for MEDIUM: typing and ordinary taps). */
    val app: String? = null,
) {
    val canAlways get() = risk == "MEDIUM" && !app.isNullOrBlank() && !SensitiveApps.isSensitive(app)
}

/** A dry-run waiting for the user: the steps the model intends to take, nothing executed yet. */
data class PlanRequest(val id: Long, val steps: List<String>)

data class QuestionRequest(val id: Long, val question: String, val options: List<String>)

/** How a run ended, for the bubble: [kind] is done, stopped (a limit), error or cancelled. */
data class RunOutcome(val id: Long, val kind: String, val text: String)

data class SyncState(val busy: Boolean = false, val error: String? = null)

/** Process-wide agent state shared by the UI, the foreground service and notification actions. */
class AgentSession(private val app: HarnessApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ids = AtomicLong()
    private val history = mutableListOf<ChatMessage>()
    private val store = ConversationStore(File(app.filesDir, "conversations"))
    private val syncMutex = Mutex()
    private var job: Job? = null
    private var approval: Pair<Long, CompletableDeferred<Boolean>>? = null
    private var currentCreatedAt = 0L

    private val _items = MutableStateFlow<List<UiItem>>(emptyList())
    val items: StateFlow<List<UiItem>> = _items.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _pendingApproval = MutableStateFlow<ApprovalRequest?>(null)
    val pendingApproval: StateFlow<ApprovalRequest?> = _pendingApproval.asStateFlow()

    private val _conversations = MutableStateFlow(store.list())
    val conversations: StateFlow<List<ConversationMeta>> = _conversations.asStateFlow()

    private val _currentId = MutableStateFlow<String?>(null)
    val currentId: StateFlow<String?> = _currentId.asStateFlow()

    private val _sync = MutableStateFlow(SyncState())
    val sync: StateFlow<SyncState> = _sync.asStateFlow()

    private val _question = MutableStateFlow<QuestionRequest?>(null)
    val question: StateFlow<QuestionRequest?> = _question.asStateFlow()
    private var questionAnswer: Pair<Long, CompletableDeferred<String>>? = null

    private val _todos = MutableStateFlow<List<Todo>>(emptyList())
    val todos: StateFlow<List<Todo>> = _todos.asStateFlow()

    private val _paused = MutableStateFlow(false)
    /** The run waits before its next model call or tool while this is true (Pausar / Retomar). */
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    private val _cost = MutableStateFlow(0.0)
    /** Estimated dollars the current run has spent (0 when the provider has no price). */
    val cost: StateFlow<Double> = _cost.asStateFlow()

    private val _currentCall = MutableStateFlow<ToolCall?>(null)
    /** The action running right now (null while the model thinks), so the bubble can say what the agent is doing. */
    val currentCall: StateFlow<ToolCall?> = _currentCall.asStateFlow()

    private val _outcome = MutableStateFlow<RunOutcome?>(null)
    /** The end of the last run (done, a limit hit, an error), shown by the bubble before it goes away. */
    val outcome: StateFlow<RunOutcome?> = _outcome.asStateFlow()

    private val _lastRun = MutableStateFlow<String?>(null)
    /** Id of the run that just finished, so the chat can ask "Fez certo?" with one tap. */
    val lastRun: StateFlow<String?> = _lastRun.asStateFlow()
    fun dismissVerdict() { _lastRun.value = null }

    private val _tokens = MutableStateFlow(0)
    /** Estimated tokens the current run has spent so far, shown live next to the limit. */
    val tokens: StateFlow<Int> = _tokens.asStateFlow()
    @Volatile var tokenLimit = 0; private set

    fun pause(on: Boolean) {
        if (!_running.value) return
        _paused.value = on
        if (on) _status.value = "Pausado"
    }

    private val _plan = MutableStateFlow<PlanRequest?>(null)
    val plan: StateFlow<PlanRequest?> = _plan.asStateFlow()
    private var planAnswer: CompletableDeferred<String>? = null

    /** Risk and reason of the call the policy is about to ask about; read when the approval card is built. */
    @Volatile private var lastAsk: Pair<String, String>? = null
    private var recorder: TraceRecorder? = null

    fun decidePlan(id: Long, mode: String) { if (_plan.value?.id == id) planAnswer?.complete(mode) }

    private val hooks = object : AgentHooks {
        override suspend fun ask(question: String, options: List<String>): String {
            if (unattended) return "Não há ninguém para responder agora (tarefa agendada). Escolha a opção mais segura ou encerre explicando o que faltou."
            val deferred = CompletableDeferred<String>()
            val id = nextId()
            questionAnswer = id to deferred
            _status.value = "Aguardando sua resposta"
            _question.value = QuestionRequest(id, question, options)
            return try {
                deferred.await()
            } finally {
                _question.value = null
                questionAnswer = null
            }
        }

        override fun notify(title: String, text: String) = AgentService.postMessage(app, title, text)

        override var todos: List<Todo>
            get() = _todos.value
            set(value) { _todos.value = value }

        override val memory get() = app.memory
    }

    fun answerQuestion(id: Long, answer: String) {
        val current = questionAnswer ?: return
        if (current.first == id && answer.isNotBlank()) {
            add(UiItem.User(nextId(), answer.trim()))
            current.second.complete(answer.trim())
        }
    }

    /** Builds the tool set for one run; MCP servers are contacted here, failures only drop that server. */
    private suspend fun buildTools(settings: AppSettings): ToolRegistry {
        // Local mode: nothing the agent does may reach the internet (web, browser, image generation, remote MCP).
        val off = settings.disabledToolGroups.toSet() + if (settings.localOnly) setOf(ToolGroups.WEB, ToolGroups.BROWSER) else emptySet()
        val local = phoneTools() + phoneExtraTools(app) + systemTools(app) +
            workspaceTools(workspace) { app.settings.integrationToken(it) } +
            webTools() + browserTools(app.browser) + GenerateImageTool(app.settings, workspace) + com.harnessmobile.app.tools.SaveToGallery(app, workspace) + agentTools(hooks) + scheduleTools(app, app.schedule) +
            (if (app.linux.supported()) linuxTools(app.linux) else emptyList())
        val remote = if (ToolGroups.MCP in off) emptyList() else settings.mcpServers.filter { !settings.localOnly || com.harnessmobile.app.net.CleartextGuard.isLocalHost(android.net.Uri.parse(it.url).host.orEmpty()) }.flatMap { server ->
            try {
                withTimeout(15_000) {
                    val headers = server.secret?.let { app.settings.integrationToken(it) }?.let { mapOf("Authorization" to "Bearer $it") }.orEmpty()
                    mcpTools(server, McpClient(server.url, headers))
                }
            } catch (e: CancellationException) {
                if (e is TimeoutCancellationException) {
                    add(UiItem.Info(nextId(), "MCP ${server.name}: sem resposta em 15 s", isError = true)); emptyList()
                } else throw e
            } catch (e: Exception) {
                add(UiItem.Info(nextId(), "MCP ${server.name}: ${e.message}", isError = true))
                emptyList()
            }
        }
        return ToolRegistry((local + remote).filter { it.group !in off })
    }

    val workspace: File by lazy { File(app.filesDir, "workspace").apply { mkdirs() } }

    private companion object {
        const val WAKE_LOCK_MS = 15 * 60_000L
        /** Hard ceiling for one real run; the run stops and records why instead of running forever. */
        const val RUN_TIME_LIMIT_MS = 15 * 60_000L
    }

    private fun add(item: UiItem) = _items.update { it + item }
    private fun nextId() = ids.incrementAndGet()

    /** Entry point for alarms: a fresh conversation, run without anyone to approve or answer. */
    fun runScheduled(title: String, prompt: String) {
        if (_running.value) return
        newConversation()
        val lock = app.getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "digit:scheduled")
        lock.acquire(WAKE_LOCK_MS)
        send(prompt, unattended = true, title = "Agendada: $title")
        // send() returns at once; the lock is dropped when the run's job completes (or right away if nothing started).
        val running = job
        if (running == null || !_running.value) lock.release() else running.invokeOnCompletion { if (lock.isHeld) lock.release() }
    }

    private var unattended = false
    private var compactionNoted = false
    /** Starts a run. [unattended] is for scheduled tasks: nobody can answer, so approvals are denied and questions auto-answered. */
    fun send(text: String, images: List<ImageData> = emptyList(), thumbs: List<String> = emptyList(), unattended: Boolean = false, title: String? = null, plan: Boolean = false) {
        if (_running.value || (text.isBlank() && images.isEmpty())) return
        val settings = app.settings.settings.value
        val active = settings.activeProvider
        val prompt = text.ifBlank { "Veja a imagem anexada." }
        val routed = ModelRouter.pick(settings, prompt, images.isNotEmpty(), plan) { app.settings.hasApiKey(it.id) && (!settings.localOnly || it.isLocal) }
        val provider = routed ?: active
        if (_currentId.value == null) {
            _currentId.value = UUID.randomUUID().toString()
            currentCreatedAt = System.currentTimeMillis()
        }
        val isFirst = _items.value.none { it is UiItem.User }
        add(UiItem.User(nextId(), prompt, thumbs))
        if (provider == null) {
            add(UiItem.Info(nextId(), "Configure um provedor de IA em Configurações.", isError = true))
            return
        }
        if (settings.localOnly && !provider.isLocal) {
            add(UiItem.Info(nextId(), "Modo local ligado: ${provider.name} está na internet, então não mandei nada. Escolha um modelo da sua rede (Ollama, LM Studio) ou desligue o modo local em Configurações › Agente.", isError = true))
            return
        }
        if (images.isNotEmpty() && !provider.seesImages) {
            add(UiItem.Info(nextId(), "O modelo ${provider.model} não está marcado como compatível com imagens. Edite o provedor e ligue \"Visão\", ou use um modelo com visão.", isError = true))
            return
        }
        history += ChatMessage.User(prompt, images)
        persist(title = title ?: if (isFirst) Conversation.titleFrom(prompt) else null)
        _running.value = true
        this.unattended = unattended
        compactionNoted = false
        _status.value = "Iniciando…"
        app.startForegroundService(Intent(app, AgentService::class.java))

        job = scope.launch {
            val trace = RunTrace(
                id = RunHistory.newId(), mode = "real", prompt = prompt.take(2_000),
                provider = provider.name, model = provider.model, startedAt = System.currentTimeMillis(), maxSteps = settings.maxSteps,
                maxMillis = RUN_TIME_LIMIT_MS, maxTokens = settings.runTokenLimit,
                route = if (routed != null) "roteador: pedido simples" else "ativo",
            )
            var rec0Note: String? = null
            if (routed != null) add(UiItem.Info(nextId(), "Pedido simples: usando ${routed.name} · ${routed.model}. Se falhar, ${active?.model} assume."))
            if ((settings.runCostLimitUsd > 0 || settings.dailyCostLimitUsd > 0) && ModelRouter.priceFor(provider) == null) {
                add(UiItem.Info(nextId(), "Sem preço para ${provider.model}: o limite em dinheiro não vale neste pedido (o de tokens continua). Informe o preço em Modelos › Editar › Conexão e ajustes."))
                rec0Note = "Limite em dinheiro desativado: modelo sem preço"
            }
            val spentBefore = runCatching { app.runs.spentToday() }.getOrDefault(0.0)
            var costStop: String? = null
            var errorText: String? = null
            _outcome.value = null
            val rec = TraceRecorder(trace) { t ->
                _tokens.value = t.tokensIn + t.tokensOut
                t.costUsd = ModelRouter.costUsd(provider, t.tokensIn, t.tokensOut)
                _cost.value = t.costUsd
                // Money limits: stop between steps once this request, or today's total, reaches the limit.
                val reason = when {
                    costStop != null -> null
                    settings.runCostLimitUsd > 0 && t.costUsd >= settings.runCostLimitUsd ->
                        "Limite de US$ %.2f por pedido atingido (≈US$ %.3f)".format(settings.runCostLimitUsd, t.costUsd)
                    settings.dailyCostLimitUsd > 0 && spentBefore + t.costUsd >= settings.dailyCostLimitUsd ->
                        "Limite de US$ %.2f por dia atingido".format(settings.dailyCostLimitUsd)
                    else -> null
                }
                if (reason != null) { costStop = reason; job?.cancel() }
            }.also { recorder = it }
            _tokens.value = 0; _cost.value = 0.0; _paused.value = false; tokenLimit = settings.runTokenLimit; _lastRun.value = null
            if (unattended) rec.note("Tarefa agendada: sem ninguém para aprovar; ações que pedem aprovação são negadas")
            rec0Note?.let(rec::note)
            try {
                val tools = buildTools(settings)
                activeTools = tools
                val now = SimpleDateFormat("EEEE, dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date())
                val primary = provider.createClient(app.settings.apiKey(provider.id))
                (primary as? com.harnessmobile.app.llm.OpenAiCompatibleClient)?.onImagesRejected = {
                    // A text-only model: stop sending screenshots to this model only; others of the provider keep them.
                    app.settings.update { s ->
                        s.copy(providers = s.providers.map { if (it.id == provider.id) it.copy(textOnlyModels = (it.textOnlyModels + provider.model).distinct()) else it })
                    }
                    add(UiItem.Info(nextId(), "${provider.model} não aceita imagens; continuei só com o texto da tela. Os outros modelos do ${provider.name} continuam recebendo capturas."))
                    rec.note("Modelo recusou imagens; seguindo sem capturas")
                }
                // A routed request falls back to the active model; otherwise to the reserve model of Agente.
                val backup = (if (routed != null) active else settings.fallbackProvider)?.takeIf { !settings.localOnly || it.isLocal }
                val reserve = backup?.let { it.createClient(app.settings.apiKey(it.id)) }
                val client = FallbackClient(primary, reserve, settings.stallSeconds * 1000L) { reason ->
                    add(UiItem.Info(nextId(), "Modelo principal indisponível ($reason). Usando ${backup?.model}."))
                    rec.note("Modelo reserva assumiu: $reason")
                }
                var stepwise = false
                if (plan && !unattended) {
                    _status.value = "Planejando (nada é executado)…"
                    val screen = runCatching { com.harnessmobile.app.device.HarnessAccessibilityService.instance?.readScreen() }.getOrNull()
                        ?.let(com.harnessmobile.app.tools.SensitiveData::mask)
                    val steps = Planner.plan(client, prompt, screen)
                    val request = PlanRequest(nextId(), steps)
                    val answer = CompletableDeferred<String>().also { planAnswer = it }
                    _plan.value = request
                    _status.value = "Aguardando você aprovar o plano"
                    val mode = try { answer.await() } finally { _plan.value = null; planAnswer = null }
                    if (mode == "cancel") {
                        add(UiItem.Info(nextId(), "Plano cancelado; nada foi executado."))
                        trace.status = "cancelled"; trace.stopReason = "Plano cancelado pelo usuário"
                        return@launch
                    }
                    stepwise = mode == "step"
                    add(UiItem.Info(nextId(), "Plano aprovado (${steps.size} passos${if (stepwise) ", passo a passo" else ""}):\n" +
                        steps.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n")))
                    history[history.lastIndex] = ChatMessage.User(Planner.approvedPrompt(prompt, steps), images)
                }
                val policy = PolicyEngine(
                    confirmOptional = settings.confirmSensitive,
                    unattended = unattended,
                    stepwise = stepwise,
                    blockedApps = settings.blockedApps.map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
                    foregroundPackage = { com.harnessmobile.app.device.HarnessAccessibilityService.instance?.foregroundPackage() },
                    trustedApps = { app.settings.settings.value.trustedApps.toSet() },
                    screenKey = { com.harnessmobile.app.device.HarnessAccessibilityService.instance?.screenKey() },
                    packageFor = { name ->
                        runCatching { com.harnessmobile.app.tools.launchableApps(app) }.getOrDefault(emptyList()).firstOrNull {
                            it.packageName.equals(name, true) || it.label.equals(name, true) || it.label.contains(name, true)
                        }?.packageName
                    },
                )
                activePolicy = policy
                val loop = AgentLoop(
                    client = client,
                    tools = tools,
                    systemPrompt = SystemPrompt.build(
                        settings.extraInstructions, now,
                        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                        app.memory.facts.value, _todos.value, com.harnessmobile.app.tools.navigationMode(app),
                        unattended,
                    ),
                    maxSteps = settings.maxSteps,
                    approver = ::requestApproval,
                    // A small model cannot take the slider's budget: never plan for more than 60% of its real window.
                    contextBudgetTokens = provider.contextWindow.takeIf { it > 0 }
                        ?.let { minOf(settings.contextBudgetTokens, (it * 0.6).toInt()) } ?: settings.contextBudgetTokens,
                    onEvent = { rec.on(it); onEvent(it) },
                    policy = policy,
                    limits = RunLimits(maxMillis = RUN_TIME_LIMIT_MS, maxTokens = settings.runTokenLimit),
                    pauseGate = { if (_paused.value) _paused.first { !it } },
                )
                loop.run(history)
                if (trace.status == "running") trace.status = "done"
            } catch (e: CancellationException) {
                if (costStop != null) {
                    add(UiItem.Info(nextId(), "$costStop; parei. Ajuste em Configurações › Agente."))
                    trace.status = "stopped"; trace.stopReason = costStop
                } else {
                    add(UiItem.Info(nextId(), "Interrompido."))
                    trace.status = "cancelled"; if (trace.stopReason == null) trace.stopReason = "Parado pelo usuário"
                }
            } catch (e: Exception) {
                errorText = com.harnessmobile.app.llm.ErrorHints.explain(e)
                add(UiItem.Info(nextId(), errorText!!, isError = true))
                trace.status = "error"; trace.error = e.message ?: e.toString()
                if (e is com.harnessmobile.app.llm.LlmException && ModelRetirement.isRetired(e)) {
                    val next = ModelRetirement.retire(app.settings, provider.id, provider.model)
                    add(UiItem.Info(nextId(), if (next != null) "Tirei ${provider.model} da sua lista. Agora o ${provider.name} usa $next; mande o pedido de novo."
                        else "Tirei ${provider.model} da sua lista. Escolha outro em Configurações › Modelos › Editar."))
                }
            } finally {
                trace.endedAt = System.currentTimeMillis()
                // Real-mode traces stay on the phone (files/runs), with no screenshots; they feed the history and scoreboard.
                runCatching { app.runs.save(trace) }
                _currentCall.value = null
                _outcome.value = RunOutcome(
                    nextId(), trace.status,
                    when (trace.status) {
                        "done" -> trace.answer?.trim()?.takeIf { it.isNotEmpty() }?.let { "Pronto. ${it.take(220)}" } ?: "Pronto."
                        "stopped" -> trace.stopReason ?: "Parei num limite."
                        "error" -> errorText ?: "Deu erro: ${trace.error.orEmpty().take(200)}"
                        else -> trace.stopReason ?: "Parado."
                    },
                )
                _lastRun.value = if (!this@AgentSession.unattended && trace.status != "cancelled" && trace.steps.isNotEmpty()) trace.id else null
                recorder = null
                val repaired = AgentLoop.repairHistory(history)
                history.clear()
                history.addAll(repaired)
                _pendingApproval.value = null
                approval = null
                _paused.value = false
                _status.value = ""
                persist()
                _running.value = false
                if (this@AgentSession.unattended) reportUnattended()
                this@AgentSession.unattended = false
                syncInBackground()
            }
        }
    }

    private fun reportUnattended() {
        val last = _items.value.lastOrNull { it is UiItem.Assistant || (it is UiItem.Info && it.isError) }
        val text = when (last) {
            is UiItem.Assistant -> last.text
            is UiItem.Info -> last.text
            else -> "Terminou sem resposta."
        }
        AgentService.postMessage(app, "Tarefa agendada concluída", text.take(300))
    }

    /** Writes the open conversation to disk; [title] is only given on the first message. */
    private fun persist(title: String? = null) {
        val id = _currentId.value ?: return
        val existing = _conversations.value.firstOrNull { it.id == id }
        store.save(
            Conversation(
                id = id,
                title = title ?: existing?.title ?: "Nova conversa",
                createdAt = currentCreatedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
                history = history.toList(),
                items = _items.value,
                todos = _todos.value,
            ),
        )
        refreshList()
    }

    private fun refreshList() {
        _conversations.value = store.list()
    }

    fun open(id: String) {
        if (_running.value || id == _currentId.value) return
        val conversation = store.load(id) ?: return
        history.clear()
        history.addAll(conversation.history)
        _items.value = conversation.items
        _todos.value = conversation.todos
        ids.set(conversation.items.maxOfOrNull { it.id } ?: 0)
        currentCreatedAt = conversation.createdAt
        _currentId.value = id
    }

    fun newConversation() {
        if (_running.value) return
        history.clear()
        _items.value = emptyList()
        _todos.value = emptyList()
        _currentId.value = null
        currentCreatedAt = 0
    }

    fun rename(id: String, title: String) {
        val clean = title.trim().take(80)
        if (clean.isEmpty()) return
        val conversation = store.load(id) ?: return
        store.save(conversation.copy(title = clean, updatedAt = System.currentTimeMillis()))
        refreshList()
        syncInBackground()
    }

    fun delete(id: String) {
        if (_running.value && id == _currentId.value) return
        store.delete(id)
        if (id == _currentId.value) newConversation()
        refreshList()
        cloud()?.let { client -> scope.launch { runCatching { client.delete(id) } } }
    }

    private var streamingId: Long? = null

    private fun onEvent(event: AgentEvent) {
        when (event) {
            is AgentEvent.Thinking -> {
                streamingId = null
                _status.value = "Pensando (passo ${event.step})…"
                _currentCall.value = null
            }
            is AgentEvent.AssistantDelta -> {
                val id = streamingId
                if (id == null) {
                    val created = nextId()
                    streamingId = created
                    add(UiItem.Assistant(created, event.text))
                } else {
                    _items.update { list -> list.map { if (it is UiItem.Assistant && it.id == id) it.copy(text = it.text + event.text) else it } }
                }
            }
            is AgentEvent.AssistantText -> {
                val id = streamingId
                streamingId = null
                // The stream already put this text on screen; the final text just makes it exact.
                if (id != null) _items.update { list -> list.map { if (it is UiItem.Assistant && it.id == id) it.copy(text = event.text) else it } }
                else add(UiItem.Assistant(nextId(), event.text))
            }
            is AgentEvent.ToolStarted -> {
                _status.value = "Executando ${event.call.name}…"
                _currentCall.value = event.call
                add(UiItem.Tool(nextId(), event.call.id, event.call.name, event.call.arguments.toString()))
            }
            is AgentEvent.ToolFinished -> _items.update { list ->
                list.map {
                    if (it is UiItem.Tool && it.callId == event.call.id && it.output == null) {
                        it.copy(output = event.output, hasImage = event.hasImage, isError = event.isError)
                    } else it
                }
            }
            is AgentEvent.Finished -> event.reason?.let { add(UiItem.Info(nextId(), it)) }
            is AgentEvent.ApprovalAsked -> lastAsk = event.risk.name to event.reason
            is AgentEvent.Suspicious -> add(UiItem.Info(nextId(), "Conteúdo da tela com instruções para o agente foi ignorado (${event.call.name})."))
            is AgentEvent.Compacted -> if (!compactionNoted) {
                compactionNoted = true
                add(UiItem.Info(nextId(), "Conversa longa: ${event.what}."))
            }
            else -> Unit
        }
    }

    private suspend fun requestApproval(call: ToolCall): Boolean {
        if (unattended) {
            add(UiItem.Info(nextId(), "Tarefa agendada: ${call.name} precisa de aprovação e foi negada."))
            return false
        }
        val deferred = CompletableDeferred<Boolean>()
        val id = nextId()
        approval = id to deferred
        _status.value = "Aguardando sua aprovação: ${call.name}"
        val (risk, reason) = lastAsk ?: ("" to "")
        val front = runCatching { activePolicy?.currentApp() }.getOrNull()?.takeIf { it != app.packageName }
        _pendingApproval.value = ApprovalRequest(id, call.name, describe(call), risk, reason, app = front)
        // The card shows the screen the action will happen on; the capture is masked like any other screenshot.
        scope.launch {
            val shot = runCatching { com.harnessmobile.app.device.HarnessAccessibilityService.instance?.screenshot(maxSide = 560) }.getOrNull()
            val current = _pendingApproval.value
            if (shot != null && current?.id == id) {
                _pendingApproval.value = current.copy(image = "data:${shot.first.mimeType};base64,${shot.first.base64}")
            }
        }
        return try {
            deferred.await()
        } finally {
            _pendingApproval.value = null
            approval = null
        }
    }

    private fun describe(call: ToolCall): String =
        activeTools?.get(call.name)?.let { runCatching { it.approvalDetail(call.arguments) }.getOrNull() }
            ?: call.arguments.entries.joinToString("\n") { (k, v) -> "$k: ${v.toString().trim('"').take(300)}" }

    /** The registry of the run in progress, so the approval card can ask a tool to explain what it is about to do. */
    @Volatile
    private var activeTools: com.harnessmobile.app.tools.ToolRegistry? = null

    /**
     * [always]: the user chose "Sempre neste app"; typing and ordinary taps in that app stop asking from now on
     * (Configurações › Agente lists them). Ignored for anything but MEDIUM.
     */
    fun exportConversations(): String = store.exportAll()

    fun importConversations(text: String): Int = store.importAll(text).also { _conversations.value = store.list() }

    fun resolveApproval(id: Long, allowed: Boolean, always: Boolean = false) {
        val current = approval ?: return
        if (current.first != id) return
        val req = _pendingApproval.value
        if (allowed && always && req?.id == id && req.canAlways) {
            val pkg = req.app!!
            app.settings.update { s -> s.copy(trustedApps = (s.trustedApps + pkg).distinct()) }
            add(UiItem.Info(nextId(), "Tocar em botões com nome e digitar em $pkg passam sozinhos, por até ${PolicyEngine.TRUST_BURST} ações seguidas na mesma tela; quando a tela muda, eu confirmo de novo. Enviar, pagar e apagar continuam pedindo. Dá para desfazer em Configurações › Agente."))
        }
        current.second.complete(allowed)
    }

    @Volatile
    private var activePolicy: PolicyEngine? = null

    fun stop() {
        _paused.value = false
        planAnswer?.complete("cancel")
        approval?.second?.complete(false)
        job?.cancel()
    }

    /* ---------------- Cloudflare sync ---------------- */

    private fun cloud(): CloudClient? {
        val s = app.settings.settings.value
        if (s.localOnly) return null
        val token = app.settings.cloudToken ?: return null
        if (s.cloudUrl.isBlank()) return null
        return CloudClient(s.cloudUrl, token)
    }

    fun syncInBackground() {
        if (cloud() == null) return
        scope.launch { syncNow() }
    }

    /** One round: conversations (last write wins, tombstones for deletions) and shared settings. */
    suspend fun syncNow() = syncMutex.withLock {
        val client = cloud() ?: return@withLock
        _sync.value = SyncState(busy = true)
        try {
            val openId = _currentId.value
            // Never touch the conversation the agent is writing to right now.
            val plan = ConversationSync(store, client).run(skip = if (_running.value) openId else null)
            if (openId != null && !_running.value) {
                if (openId in plan.deleteLocal) newConversation()
                else if (openId in plan.pull) { _currentId.value = null; open(openId) }
            }
            syncSettings(client)
            refreshList()
            app.settings.update { it.copy(lastSyncAt = System.currentTimeMillis()) }
            _sync.value = SyncState()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _sync.value = SyncState(error = e.message ?: e.toString())
        }
    }

    private suspend fun syncSettings(client: CloudClient) {
        val local = app.settings.settings.value
        val remote = client.getSettings()
        val remoteUpdated = (remote?.get("updatedAt") as? JsonPrimitive)?.longOrNull ?: 0L
        val remoteData = remote?.get("settings")
        if (remoteData != null && remoteUpdated > local.settingsUpdatedAt) {
            val synced = ConversationJson.decodeFromJsonElement(SyncedSettings.serializer(), remoteData)
            app.settings.update { it.withSynced(synced).copy(settingsUpdatedAt = remoteUpdated) }
        } else if (local.settingsUpdatedAt > remoteUpdated) {
            val data = buildJsonObject {
                put("settings", ConversationJson.encodeToJsonElement(SyncedSettings.serializer(), local.synced))
                put("updatedAt", JsonPrimitive(local.settingsUpdatedAt))
            }
            client.putSettings(data, local.settingsUpdatedAt)
        }
    }
}
