package com.harnessmobile.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.TextUtils
import android.webkit.JavascriptInterface
import com.harnessmobile.app.BuildConfig
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.AgentSession
import com.harnessmobile.app.agent.UiItem
import com.harnessmobile.app.data.CloudClient
import com.harnessmobile.app.data.UpdateState
import com.harnessmobile.app.data.cleanSecret
import com.harnessmobile.app.mcp.McpClient
import com.harnessmobile.app.mcp.McpServer
import kotlinx.coroutines.withTimeout
import com.harnessmobile.app.device.HarnessAccessibilityService
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.ImageData
import com.harnessmobile.app.llm.LlmException
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.llm.ProviderKind
import com.harnessmobile.app.llm.ProviderPresets
import com.harnessmobile.app.llm.ToolSpec
import com.harnessmobile.app.llm.createClient
import com.harnessmobile.app.tools.schema
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.UUID

/**
 * JS ⇄ Kotlin bridge. The React UI calls `DigitNative.call(method, argsJson)`;
 * Kotlin pushes updates through [push] (`window.digit.receive(type, payload)`).
 */
class DigitBridge(
    private val activity: MainActivity,
    private val push: (type: String, payload: JsonElement) -> Unit,
) {
    private val app = activity.application as HarnessApp
    private val session: AgentSession get() = app.session
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingSpeech: String? = null

    /** Reads an answer aloud (like the island's Jarvis); the first call starts the engine. */
    private fun speak(text: String) {
        val clean = text.take(TextToSpeech.getMaxSpeechInputLength() - 1)
        if (clean.isBlank()) return
        val engine = tts
        if (engine == null) {
            pendingSpeech = clean
            tts = TextToSpeech(activity) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (!ttsReady) {
                    push("speech", buildJsonObject { put("speaking", false); put("message", "Leitura em voz alta indisponível neste aparelho.") })
                    return@TextToSpeech
                }
                tts?.language = java.util.Locale("pt", "BR")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = push("speech", buildJsonObject { put("speaking", true) })
                    override fun onDone(utteranceId: String?) = push("speech", buildJsonObject { put("speaking", false) })
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) = push("speech", buildJsonObject { put("speaking", false) })
                })
                pendingSpeech?.let { tts?.speak(it, TextToSpeech.QUEUE_FLUSH, null, "digit") }
                pendingSpeech = null
            }
            return
        }
        if (ttsReady) engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "digit") else pendingSpeech = clean
    }

    fun shutdown() {
        tts?.shutdown()
        tts = null
    }

    @JavascriptInterface
    fun call(method: String, argsJson: String?): String = try {
        val args = argsJson?.takeIf { it.isNotBlank() }?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
        val result = dispatch(method, args)
        buildJsonObject { put("ok", true); put("data", result) }.toString()
    } catch (e: Exception) {
        buildJsonObject { put("ok", false); put("error", e.message ?: e.toString()) }.toString()
    }

    private fun dispatch(method: String, a: JsonObject): JsonElement {
        when (method) {
            "snapshot" -> return buildJsonObject {
                put("state", stateJson())
                put("settings", settingsJson())
                activity.insetsJson()?.let { put("insets", it) }
            }
            "send" -> {
                val images = (a["images"] as? kotlinx.serialization.json.JsonArray).orEmpty().take(MAX_IMAGES).map { element ->
                    val image = element.jsonObject
                    val data = image.s("base64").orEmpty()
                    require(data.isNotEmpty() && data.length <= MAX_IMAGE_BASE64) { "Imagem muito grande ou inválida" }
                    val mime = image.s("mimeType") ?: "image/jpeg"
                    require(mime in setOf("image/jpeg", "image/png", "image/webp")) { "Formato de imagem não suportado" }
                    ImageData(data, mime)
                }
                session.send(a.s("text").orEmpty(), images)
            }
            "retry" -> session.retry()
            "regenerate" -> session.regenerate()
            "editLast" -> session.editLast(a.s("text").orEmpty())
            "share" -> activity.runOnUiThread {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.s("text").orEmpty())
                activity.startActivity(Intent.createChooser(send, "Compartilhar resposta"))
            }
            "dictate" -> activity.runOnUiThread { activity.startDictation() }
            "checkUpdate" -> app.updater.check()
            "downloadUpdate" -> app.updater.download()
            "installUpdate" -> activity.runOnUiThread { app.updater.install() }
            "speak" -> activity.runOnUiThread { speak(a.s("text").orEmpty()) }
            "stopSpeaking" -> activity.runOnUiThread { tts?.stop(); push("speech", buildJsonObject { put("speaking", false) }) }
            "pickImages" -> activity.runOnUiThread { activity.pickImages() }
            "stop" -> session.stop()
            "newConversation", "clear" -> session.newConversation()
            "openConversation" -> session.open(a.s("id").orEmpty())
            "renameConversation" -> session.rename(a.s("id").orEmpty(), a.s("title").orEmpty())
            "deleteConversation" -> session.delete(a.s("id").orEmpty())
            "cloudAuth" -> cloudAuth(a.s("url").orEmpty(), a.s("email").orEmpty(), a.s("password").orEmpty(), a.b("create") == true)
            "cloudLogout" -> cloudLogout()
            "cloudSync" -> scope.launch { session.syncNow() }
            "answerQuestion" -> session.answerQuestion(a.l("id") ?: 0, a.s("answer").orEmpty())
            "deleteMemory" -> app.memory.remove(a.s("id").orEmpty())
            "setToolGroup" -> {
                val group = a.s("group").orEmpty()
                val enabled = a.b("enabled") != false
                app.settings.update { s ->
                    s.copy(disabledToolGroups = if (enabled) s.disabledToolGroups - group else (s.disabledToolGroups + group).distinct())
                }
            }
            "saveMcp" -> {
                val name = a.s("name").orEmpty().trim()
                val url = a.s("url").orEmpty().trim()
                require(name.isNotEmpty() && (url.startsWith("https://") || url.startsWith("http://"))) { "Nome e URL http(s) obrigatórios" }
                val server = McpServer(name, url, a.s("secret")?.trim()?.takeIf { it.isNotEmpty() })
                app.settings.update { s -> s.copy(mcpServers = s.mcpServers.filterNot { it.name == name } + server) }
                testMcp(server)
            }
            "deleteMcp" -> app.settings.update { s -> s.copy(mcpServers = s.mcpServers.filterNot { it.name == a.s("name") }) }
            "testMcp" -> app.settings.settings.value.mcpServers.firstOrNull { it.name == a.s("name") }?.let { testMcp(it) }
            "approve" -> session.resolveApproval(a.l("id") ?: 0, a.b("allow") == true)
            "saveProvider" -> {
                val p = a["provider"]!!.jsonObject
                val config = ProviderConfig(
                    id = p.s("id")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                    name = p.s("name").orEmpty().ifBlank { "Provedor" },
                    kind = ProviderKind.valueOf(p.s("kind") ?: ProviderKind.OPENAI_COMPATIBLE.name),
                    baseUrl = p.s("baseUrl").orEmpty().trim(),
                    model = p.s("model").orEmpty().trim(),
                    vision = p.b("vision") == true,
                )
                // null apiKey = keep the stored one; empty string = remove it.
                app.settings.saveProvider(config, a.s("apiKey"))
                return JsonPrimitive(config.id)
            }
            "deleteProvider" -> app.settings.deleteProvider(a.s("id").orEmpty())
            "setActiveProvider" -> app.settings.update { it.copy(activeProviderId = a.s("id")) }
            "testProvider" -> testProvider(a.s("id").orEmpty(), a.b("checkTools") == true)
            "listModels" -> listModels(a)
            "saveIntegration" -> app.settings.saveIntegration(a.s("name").orEmpty().trim(), a.s("token").orEmpty().trim())
            "deleteIntegration" -> app.settings.deleteIntegration(a.s("name").orEmpty())
            "updateAgent" -> app.settings.update { s ->
                s.copy(
                    maxSteps = a.i("maxSteps")?.coerceIn(1, 200) ?: s.maxSteps,
                    confirmSensitive = a.b("confirmSensitive") ?: s.confirmSensitive,
                    extraInstructions = a.s("extraInstructions") ?: s.extraInstructions,
                    theme = a.s("theme")?.takeIf { it in MainActivity.THEMES } ?: s.theme,
                    island = a.b("island") ?: s.island,
                )
            }
            "openAccessibility" -> activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "openAppInfo" -> activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            "requestNotifications" -> activity.runOnUiThread { activity.requestNotificationPermission() }
            "openUrl" -> activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.s("url"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "copy" -> activity.runOnUiThread {
                val clipboard = activity.getSystemService(android.content.ClipboardManager::class.java)
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Digit", a.s("text").orEmpty()))
            }
            "exit" -> activity.runOnUiThread { activity.moveTaskToBack(true) }
            else -> throw IllegalArgumentException("Método desconhecido: $method")
        }
        return JsonNull
    }

    private fun testMcp(server: McpServer) {
        scope.launch {
            val payload = try {
                val headers = server.secret?.let { app.settings.integrationToken(it) }?.let { mapOf("Authorization" to "Bearer $it") }.orEmpty()
                val tools = withTimeout(20_000) { McpClient(server.url, headers).listTools() }
                buildJsonObject {
                    put("name", server.name); put("ok", true)
                    put("message", "${tools.size} ferramenta(s): " + tools.take(8).joinToString { it.name } + if (tools.size > 8) "…" else "")
                }
            } catch (e: Exception) {
                buildJsonObject { put("name", server.name); put("ok", false); put("message", e.message ?: e.toString()) }
            }
            push("mcpTest", payload)
        }
    }

    /** Runs async; the result arrives as a `cloudAuth` push so the UI thread never blocks on the network. */
    private fun cloudAuth(url: String, email: String, password: String, create: Boolean) {
        scope.launch {
            val payload = try {
                val client = CloudClient(url)
                val token = if (create) client.register(email.trim(), password) else client.login(email.trim(), password)
                app.settings.cloudToken = token
                app.settings.update { it.copy(cloudUrl = url.trim().trimEnd('/'), cloudEmail = email.trim().lowercase()) }
                session.syncNow()
                buildJsonObject { put("ok", true) }
            } catch (e: Exception) {
                buildJsonObject { put("ok", false); put("message", e.message ?: e.toString()) }
            }
            push("cloudAuth", payload)
        }
    }

    private fun cloudLogout() {
        val s = app.settings.settings.value
        val token = app.settings.cloudToken
        if (token != null && s.cloudUrl.isNotBlank()) scope.launch { CloudClient(s.cloudUrl, token).logout() }
        app.settings.cloudToken = null
        app.settings.update { it.copy(cloudEmail = null, lastSyncAt = 0) }
    }

    /** Accepts the unsaved form (kind, baseUrl, apiKey); an empty key falls back to the one stored for `id`. */
    private fun listModels(a: JsonObject) {
        val id = a.s("id").orEmpty()
        val requestId = requireNotNull(a.s("requestId")) { "Identificador de busca obrigatório" }
        val key = cleanSecret(a.s("apiKey").orEmpty()).takeIf { it.isNotBlank() } ?: if (id.isNotBlank()) app.settings.apiKey(id) else ""
        val config = ProviderConfig(
            id = id.ifBlank { "draft" },
            name = "draft",
            kind = ProviderKind.valueOf(a.s("kind") ?: ProviderKind.OPENAI_COMPATIBLE.name),
            baseUrl = a.s("baseUrl").orEmpty().trim(),
            model = "",
            vision = false,
        )
        scope.launch {
            val payload = try {
                val models = withTimeout(20_000) { config.createClient(key).listModels() }
                buildJsonObject {
                    put("ok", true)
                    putJsonArray("models") { models.forEach { add(JsonPrimitive(it)) } }
                    if (models.isEmpty()) put("message", "O provedor não devolveu a lista; digite o nome do modelo.")
                }
            } catch (e: Exception) {
                buildJsonObject { put("ok", false); put("message", e.message ?: e.toString()) }
            }
            push("models", JsonObject(payload + ("requestId" to JsonPrimitive(requestId))))
        }
    }

    private fun testProvider(id: String, checkTools: Boolean) {
        val provider = app.settings.settings.value.providers.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Provedor não existe")
        scope.launch {
            val started = System.currentTimeMillis()
            fun elapsed() = "%.1f s".format(java.util.Locale("pt", "BR"), (System.currentTimeMillis() - started) / 1000.0)
            val payload = try {
                val client = provider.createClient(app.settings.apiKey(id))
                val message = if (checkTools) {
                    val probe = ToolSpec("digit_probe", "Verifica se o modelo consegue solicitar uma ferramenta de teste.", schema {})
                    val reply = client.complete(
                        "Quando a pessoa pedir o diagnóstico, chame a ferramenta digit_probe.",
                        listOf(ChatMessage.User("Faça o diagnóstico chamando digit_probe.")),
                        listOf(probe),
                    )
                    if (reply.toolCalls.none { it.name == probe.name }) {
                        throw LlmException("O modelo respondeu, mas não chamou a ferramenta de teste. Tente um modelo compatível com ferramentas.")
                    }
                    "O modelo chamou a ferramenta em ${elapsed()}. Nenhuma ação foi executada."
                } else {
                    val reply = client.complete("Responda apenas: OK", listOf(ChatMessage.User("ping")), emptyList())
                    val text = reply.text?.takeIf { it.isNotBlank() }
                        ?: throw LlmException("O modelo não retornou texto. Confira se ele aceita mensagens de chat.")
                    "Chat respondeu em ${elapsed()} · ${text.take(80)}"
                }
                buildJsonObject { put("ok", true); put("message", message) }
            } catch (e: Exception) {
                val hint = if ((e as? LlmException)?.statusCode in listOf(401, 403)) {
                    "\nO provedor recusou a chave. Confira se ela é deste provedor e se foi copiada inteira."
                } else ""
                buildJsonObject { put("ok", false); put("message", "${e.message ?: e} (${elapsed()})$hint") }
            }
            push("providerTest", JsonObject(payload + mapOf("id" to JsonPrimitive(id), "checkTools" to JsonPrimitive(checkTools))))
        }
    }

    fun updateJson(): JsonObject = buildJsonObject {
        put("current", BuildConfig.VERSION_NAME)
        fun release(r: com.harnessmobile.app.data.AppRelease) {
            put("version", r.version); put("tag", r.tag); put("notes", r.notes.take(1500))
        }
        when (val s = app.updater.state.value) {
            UpdateState.Idle -> put("status", "idle")
            UpdateState.Checking -> put("status", "checking")
            UpdateState.UpToDate -> put("status", "upToDate")
            is UpdateState.Available -> { put("status", "available"); release(s.release) }
            is UpdateState.Downloading -> { put("status", "downloading"); put("percent", s.percent); release(s.release) }
            is UpdateState.Ready -> { put("status", "ready"); release(s.release) }
            is UpdateState.Error -> { put("status", "error"); put("message", s.message) }
        }
    }

    fun stateJson(): JsonObject = buildJsonObject {
        put("running", session.running.value)
        put("canRetry", session.canRetry)
        put("status", session.status.value)
        put("currentId", session.currentId.value)
        putJsonArray("conversations") {
            session.conversations.value.forEach { c ->
                addJsonObject { put("id", c.id); put("title", c.title); put("updatedAt", c.updatedAt) }
            }
        }
        putJsonObject("sync") {
            put("busy", session.sync.value.busy)
            put("error", session.sync.value.error)
        }
        val question = session.question.value
        if (question == null) put("question", JsonNull) else putJsonObject("question") {
            put("id", question.id); put("text", question.question)
            putJsonArray("options") { question.options.forEach { add(JsonPrimitive(it)) } }
        }
        putJsonArray("todos") {
            session.todos.value.forEach { t -> addJsonObject { put("id", t.id); put("text", t.text); put("done", t.done) } }
        }
        val approval = session.pendingApproval.value
        if (approval == null) put("approval", JsonNull) else putJsonObject("approval") {
            put("id", approval.id); put("tool", approval.toolName); put("summary", approval.summary)
        }
        putJsonArray("items") {
            session.items.value.forEach { item ->
                addJsonObject {
                    put("id", item.id)
                    when (item) {
                        is UiItem.User -> { put("kind", "user"); put("text", item.text); put("images", item.imageCount) }
                        is UiItem.Assistant -> { put("kind", "assistant"); put("text", item.text) }
                        is UiItem.Info -> { put("kind", "info"); put("text", item.text); put("error", item.isError) }
                        is UiItem.Tool -> {
                            put("kind", "tool"); put("name", item.name); put("args", item.args.take(1500))
                            put("output", item.output?.take(2500)); put("image", item.hasImage); put("error", item.isError)
                            put("done", item.output != null)
                        }
                    }
                }
            }
        }
    }

    fun settingsJson(): JsonObject {
        val s = app.settings.settings.value
        return buildJsonObject {
            putJsonArray("providers") {
                s.providers.forEach { p ->
                    addJsonObject {
                        put("id", p.id); put("name", p.name); put("kind", p.kind.name); put("baseUrl", p.baseUrl)
                        put("model", p.model); put("vision", p.vision); put("hasKey", app.settings.hasApiKey(p.id))
                        put("keyPreview", keyPreview(app.settings.apiKey(p.id)))
                    }
                }
            }
            put("activeProviderId", s.activeProvider?.id)
            putJsonArray("integrations") { s.integrations.forEach { add(JsonPrimitive(it)) } }
            put("maxSteps", s.maxSteps)
            put("confirmSensitive", s.confirmSensitive)
            put("extraInstructions", s.extraInstructions)
            put("theme", s.theme.takeIf { it in MainActivity.THEMES } ?: "escuro")
            put("island", s.island)
            put("systemDark", activity.isSystemDark())
            putJsonArray("presets") {
                ProviderPresets.all.forEach { p ->
                    addJsonObject {
                        put("name", p.name); put("kind", p.kind.name); put("baseUrl", p.baseUrl)
                        put("model", p.model); put("vision", p.vision); put("keyHint", p.keyHint)
                    }
                }
            }
            putJsonObject("permissions") {
                put("accessibility", isAccessibilityEnabled())
                put("accessibilityConnected", HarnessAccessibilityService.instance != null)
                put("notifications", activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            }
            put("version", BuildConfig.VERSION_NAME)
            putJsonArray("memory") {
                app.memory.facts.value.forEach { f -> addJsonObject { put("id", f.id); put("text", f.text) } }
            }
            putJsonArray("mcpServers") {
                s.mcpServers.forEach { m -> addJsonObject { put("name", m.name); put("url", m.url); put("secret", m.secret) } }
            }
            putJsonArray("disabledToolGroups") { s.disabledToolGroups.forEach { add(JsonPrimitive(it)) } }
            putJsonObject("cloud") {
                put("url", s.cloudUrl)
                put("email", s.cloudEmail)
                put("signedIn", s.cloudEmail != null && app.settings.cloudToken != null)
                put("lastSyncAt", s.lastSyncAt)
            }
            put("workspace", session.workspace.absolutePath)
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(activity.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(activity, HarnessAccessibilityService::class.java)
        val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
        return splitter.any { ComponentName.unflattenFromString(it) == me }
    }
}

private const val MAX_IMAGES = 4
private const val MAX_IMAGE_BASE64 = 3_000_000

private fun keyPreview(key: String): String? = when {
    key.isEmpty() -> null
    key.length <= 10 -> "${key.length} caracteres"
    else -> "${key.take(4)}…${key.takeLast(4)} · ${key.length} caracteres"
}

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
