package com.harnessmobile.app.agent

import android.content.Intent
import android.os.Build
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.data.AppSettings
import com.harnessmobile.app.data.CloudClient
import com.harnessmobile.app.data.ConversationSync
import com.harnessmobile.app.data.SyncedSettings
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.ImageData
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.createClient
import com.harnessmobile.app.mcp.McpClient
import com.harnessmobile.app.mcp.mcpTools
import com.harnessmobile.app.tools.AgentHooks
import com.harnessmobile.app.tools.Todo
import com.harnessmobile.app.tools.ToolGroups
import com.harnessmobile.app.tools.ToolRegistry
import com.harnessmobile.app.tools.agentTools
import com.harnessmobile.app.tools.browserTools
import com.harnessmobile.app.tools.phoneExtraTools
import com.harnessmobile.app.tools.phoneTools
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

data class ApprovalRequest(val id: Long, val toolName: String, val summary: String)

data class QuestionRequest(val id: Long, val question: String, val options: List<String>)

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

    private val hooks = object : AgentHooks {
        override suspend fun ask(question: String, options: List<String>): String {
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
        val off = settings.disabledToolGroups.toSet()
        val local = phoneTools() + phoneExtraTools(app) + systemTools(app) +
            workspaceTools(workspace) { app.settings.integrationToken(it) } +
            webTools() + browserTools(app.browser) + agentTools(hooks)
        val remote = if (ToolGroups.MCP in off) emptyList() else settings.mcpServers.flatMap { server ->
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

    private fun add(item: UiItem) = _items.update { it + item }
    private fun nextId() = ids.incrementAndGet()

    fun send(text: String, images: List<ImageData> = emptyList()) {
        if (_running.value || (text.isBlank() && images.isEmpty())) return
        val settings = app.settings.settings.value
        val provider = settings.activeProvider
        if (_currentId.value == null) {
            _currentId.value = UUID.randomUUID().toString()
            currentCreatedAt = System.currentTimeMillis()
        }
        val isFirst = _items.value.none { it is UiItem.User }
        val prompt = text.ifBlank { "Veja a imagem anexada." }
        add(UiItem.User(nextId(), text, imageCount = images.size))
        if (provider == null) {
            add(UiItem.Info(nextId(), "Configure um provedor de IA em Configurações.", isError = true))
            return
        }
        history += ChatMessage.User(prompt, images)
        persist(title = if (isFirst) Conversation.titleFrom(prompt) else null)
        startRun(settings, provider)
    }

    /** Drops the last answer (and the tool calls that produced it) and asks the model again. */
    fun regenerate() {
        if (_running.value) return
        val settings = app.settings.settings.value
        val provider = settings.activeProvider ?: return
        val (historyIdx, itemIdx) = lastTurn() ?: return
        while (history.size > historyIdx + 1) history.removeAt(history.lastIndex)
        _items.value = _items.value.take(itemIdx + 1)
        persist()
        startRun(settings, provider)
    }

    /** Replaces the last user message (and everything after it) with [text], then runs again. */
    fun editLast(text: String) {
        if (_running.value || text.isBlank()) return
        val (historyIdx, itemIdx) = lastTurn() ?: return
        while (history.size > historyIdx) history.removeAt(history.lastIndex)
        _items.value = _items.value.take(itemIdx)
        send(text)
    }

    /** Index of the last user prompt in [history] and of its bubble in [items]. */
    private fun lastTurn(): Pair<Int, Int>? {
        val historyIdx = history.indexOfLast { it is ChatMessage.User }
        if (historyIdx < 0) return null
        val prompt = (history[historyIdx] as ChatMessage.User).text
        val itemIdx = _items.value.indexOfLast { it is UiItem.User && (it.text == prompt || (it.text.isBlank() && it.imageCount > 0)) }
        return if (itemIdx < 0) null else historyIdx to itemIdx
    }

    /** True when the last run stopped before the model answered, so it can continue from the same history. */
    val canRetry: Boolean
        get() = !_running.value && history.lastOrNull().let { it is ChatMessage.User || it is ChatMessage.ToolResult }

    fun retry() {
        if (!canRetry) return
        val settings = app.settings.settings.value
        val provider = settings.activeProvider
        if (provider == null) {
            add(UiItem.Info(nextId(), "Configure um provedor de IA em Configurações.", isError = true))
            return
        }
        startRun(settings, provider)
    }

    private fun startRun(settings: AppSettings, provider: ProviderConfig) {
        _running.value = true
        _status.value = "Iniciando…"
        job = scope.launch {
            try {
                app.startForegroundService(Intent(app, AgentService::class.java))
                val tools = buildTools(settings)
                val now = SimpleDateFormat("EEEE, dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date())
                val loop = AgentLoop(
                    client = provider.createClient(app.settings.apiKey(provider.id)),
                    tools = tools,
                    systemPrompt = SystemPrompt.build(
                        settings.extraInstructions, now,
                        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                        app.memory.facts.value, _todos.value,
                    ),
                    maxSteps = settings.maxSteps,
                    requireApproval = settings.confirmSensitive,
                    approver = ::requestApproval,
                    onEvent = ::onEvent,
                )
                loop.run(history)
            } catch (e: CancellationException) {
                add(UiItem.Info(nextId(), "Interrompido."))
            } catch (e: Exception) {
                add(UiItem.Info(nextId(), e.message ?: e.toString(), isError = true))
            } finally {
                val repaired = AgentLoop.repairHistory(history)
                history.clear()
                history.addAll(repaired)
                _items.update { items ->
                    items.map { item ->
                        if (item is UiItem.Tool && item.output == null) {
                            item.copy(output = "A ação foi interrompida antes de retornar um resultado.", isError = true)
                        } else item
                    }
                }
                _pendingApproval.value = null
                approval = null
                _status.value = ""
                persist()
                _running.value = false
                syncInBackground()
            }
        }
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

    private fun onEvent(event: AgentEvent) {
        when (event) {
            is AgentEvent.Thinking -> _status.value = "Pensando (passo ${event.step})…"
            is AgentEvent.AssistantText -> add(UiItem.Assistant(nextId(), event.text))
            is AgentEvent.ToolStarted -> {
                _status.value = "Executando ${event.call.name}…"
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
        }
    }

    private suspend fun requestApproval(call: ToolCall): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        val id = nextId()
        approval = id to deferred
        _status.value = "Aguardando sua aprovação: ${call.name}"
        _pendingApproval.value = ApprovalRequest(id, call.name, describe(call))
        return try {
            deferred.await()
        } finally {
            _pendingApproval.value = null
            approval = null
        }
    }

    private fun describe(call: ToolCall): String =
        call.arguments.entries.joinToString("\n") { (k, v) -> "$k: ${v.toString().trim('"').take(300)}" }

    fun resolveApproval(id: Long, allowed: Boolean) {
        val current = approval ?: return
        if (current.first == id) current.second.complete(allowed)
    }

    fun stop() {
        approval?.second?.complete(false)
        job?.cancel()
    }

    /* ---------------- Cloudflare sync ---------------- */

    private fun cloud(): CloudClient? {
        val s = app.settings.settings.value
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
