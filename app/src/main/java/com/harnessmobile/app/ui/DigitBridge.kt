package com.harnessmobile.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
import android.webkit.JavascriptInterface
import com.harnessmobile.app.BuildConfig
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.AgentSession
import com.harnessmobile.app.agent.UiItem
import com.harnessmobile.app.data.CloudClient
import com.harnessmobile.app.data.cleanSecret
import com.harnessmobile.app.mcp.McpClient
import com.harnessmobile.app.mcp.McpServer
import com.harnessmobile.app.schedule.ScheduleRules
import com.harnessmobile.app.schedule.ScheduledTask
import com.harnessmobile.app.schedule.Scheduler
import kotlinx.coroutines.withTimeout
import com.harnessmobile.app.device.HarnessAccessibilityService
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.llm.ProviderKind
import com.harnessmobile.app.llm.createClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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

/** Provider id of "IA no celular": one entry, whose model is the file chosen in the IA-local folder. */
private const val ON_DEVICE_ID = "ondevice"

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
    private val attachments = ImageAttachments(activity)
    private val docAttachments = DocAttachments(activity)
    private var pendingPrefill: JsonObject? = null
    private val runsApi = RunsApi(app.runs, { text ->
        activity.runOnUiThread {
            activity.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("Digit trace", text))
        }
    }, { bytes, name -> com.harnessmobile.app.tools.Gallery.save(activity, bytes, "image/gif", name) },
        { file, name -> com.harnessmobile.app.tools.Gallery.saveVideo(activity, file, name) },
        {
            val s = app.settings.settings.value
            Triple(s.dailyCostLimitUsd, s.activeProvider?.let { "${it.name} · ${it.model}" },
                s.providers.filter { it.priceIn > 0 || it.priceOut > 0 }.map { "${it.name} · ${it.model}" }.toSet())
        })

    fun runsJson(): JsonObject = runsApi.json()

    /** Picked files: pictures go the image way; PDFs and text files become [DocAttachments]. */
    fun addFiles(uris: List<Uri>, typeHint: String? = null) {
        val (images, docs) = uris.partition { (activity.contentResolver.getType(it) ?: typeHint).orEmpty().startsWith("image/") }
        if (images.isNotEmpty()) addImages(images)
        scope.launch {
            docs.forEach { uri ->
                try {
                    val d = docAttachments.add(uri)
                    push("attachment", buildJsonObject { put("id", d.id); put("thumb", d.thumb); put("name", d.name) })
                } catch (e: Throwable) {
                    push("attachmentError", buildJsonObject { put("message", e.message ?: "Não consegui abrir o arquivo") })
                }
            }
        }
    }

    fun addImages(uris: List<Uri>) {
        scope.launch {
            uris.forEach { uri ->
                try {
                    val a = attachments.add(uri)
                    push("attachment", buildJsonObject { put("id", a.id); put("thumb", a.thumb) })
                } catch (e: Throwable) {
                    push("attachmentError", buildJsonObject { put("message", e.message ?: "Não consegui abrir a imagem") })
                }
            }
        }
    }

    /** Text or files that arrived from outside (share sheet, tile). They only fill the composer; nothing is sent. */
    fun offerPrefill(text: String?, files: List<Uri>, focus: Boolean, typeHint: String? = null) {
        pendingPrefill = buildJsonObject {
            if (!text.isNullOrBlank()) put("text", text.take(8_000))
            put("focus", focus)
        }
        if (files.isNotEmpty()) addFiles(files, typeHint)
        push("prefillReady", JsonObject(emptyMap()))
    }

    fun onVoice(text: String) = push("voice", buildJsonObject { put("text", text) })

    @JavascriptInterface
    fun call(method: String, argsJson: String?): String = try {
        val args = argsJson?.takeIf { it.isNotBlank() }?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
        val result = dispatch(method, args)
        buildJsonObject { put("ok", true); put("data", result) }.toString()
    } catch (e: Exception) {
        buildJsonObject { put("ok", false); put("error", e.message ?: e.toString()) }.toString()
    }

    private fun dispatch(method: String, a: JsonObject): JsonElement {
        runsApi.call(method, a)?.let { return it }
        when (method) {
            "snapshot" -> return buildJsonObject {
                put("state", stateJson())
                put("settings", settingsJson())
                put("runs", runsJson())
                activity.insetsJson()?.let { put("insets", it) }
            }
            "send" -> {
                val ids = (a["attachments"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                val taken = attachments.take(ids)
                val docs = docAttachments.take(ids)
                val text = a.s("text").orEmpty() + docs.joinToString("") { "\n\n[Arquivo anexado: ${it.name}]\n${it.text}" }
                session.send(text, taken.map { it.image } + docs.flatMap { it.pages }, taken.map { it.thumb } + docs.mapNotNull { it.thumb }, plan = a.b("plan") == true, effort = a.s("effort")?.takeIf { it.isNotBlank() }, record = a.b("record") == true)
            }
            "pickImage" -> activity.runOnUiThread { activity.pickImages() }
            "removeAttachment" -> { attachments.remove(a.s("id").orEmpty()); docAttachments.remove(a.s("id").orEmpty()) }
            "voiceInput" -> activity.runOnUiThread { activity.startVoice() }
            "takePrefill" -> return (pendingPrefill ?: JsonNull).also { pendingPrefill = null }
            "stop" -> session.stop()
            "pause" -> session.pause(a.b("on") == true)
            "verdict" -> {
                a.s("id")?.let { id -> app.runs.setVerdict(id, a.s("verdict")?.takeIf { it.isNotBlank() }) }
                session.dismissVerdict()
            }
            "dismissVerdict" -> session.dismissVerdict()
            "exportConversations" -> activity.runOnUiThread { activity.exportConversations() }
            "importConversations" -> activity.runOnUiThread { activity.importConversations() }
            "exportBackup" -> activity.runOnUiThread { activity.exportBackup() }
            "pinWidget" -> {
                val manager = activity.getSystemService(android.appwidget.AppWidgetManager::class.java)
                val cls = if (a.s("kind") == "routines") RoutinesWidget::class.java else DigitWidget::class.java
                if (!manager.isRequestPinAppWidgetSupported) throw IllegalStateException("Esta tela inicial não aceita adicionar pelo app: segure num espaço vazio da tela inicial › Widgets › Digit")
                manager.requestPinAppWidget(android.content.ComponentName(activity, cls), null, null)
            }
            "importBackup" -> activity.runOnUiThread { activity.importBackup() }
            "mirrorSendFiles" -> activity.runOnUiThread { activity.pickFilesForPc() }
            "mirrorOutbox" -> return JsonArray(com.harnessmobile.app.mirror.MirrorService.outbox(app).listFiles().orEmpty().filter { it.isFile }
                .sortedByDescending { it.lastModified() }.map { f -> buildJsonObject { put("name", f.name); put("size", f.length()) } })
            "mirrorOutboxDelete" -> com.harnessmobile.app.mirror.MirrorServer.safeName(a.s("name").orEmpty())?.let { java.io.File(com.harnessmobile.app.mirror.MirrorService.outbox(app), it).delete() }
            "clearMemory" -> app.memory.facts.value.forEach { app.memory.remove(it.id) }
            "visualList" -> return JsonArray(app.visual.all.value.reversed().map { m ->
                buildJsonObject {
                    put("id", m.id); put("note", m.note); put("app", m.app); put("screen", m.screen); put("createdAt", m.createdAt)
                    app.visual.thumb(m.id)?.let { put("thumb", "data:image/jpeg;base64," + android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP)) }
                }
            })
            "visualImage" -> return app.visual.image(a.s("id").orEmpty())?.let { JsonPrimitive("data:image/jpeg;base64," + android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP)) } ?: JsonNull
            "visualDelete" -> app.visual.delete(a.s("id").orEmpty())
            "visualClear" -> app.visual.clear()
            "decidePlan" -> session.decidePlan(a.l("id") ?: 0, a.s("mode") ?: "cancel",
                (a["steps"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
            "compactNow" -> scope.launch { toast(session.compactNow()) }
            "teachStart" -> {
                val service = com.harnessmobile.app.device.HarnessAccessibilityService.instance
                    ?: throw IllegalStateException("Ligue a Acessibilidade do Digit para gravar")
                service.startTeaching()
            }
            "saveSkill" -> {
                val o = a["skill"] as? JsonObject ?: throw IllegalArgumentException("skill ausente")
                val name = o.s("name").orEmpty().trim().take(60)
                require(name.isNotEmpty()) { "Dê um nome à skill" }
                val id = o.s("id")?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString().take(8)
                val skill = com.harnessmobile.app.data.Skill(id, name, o.s("description").orEmpty().trim().ifEmpty { name }.take(400),
                    o.s("body").orEmpty().take(40_000), o.b("enabled") != false, o.s("source") ?: "usuário")
                app.settings.update { s -> s.copy(skills = s.skills.map { if (it.id == id) skill else it }.let { l -> if (l.any { it.id == id }) l else l + skill }) }
            }
            "deleteSkill" -> app.settings.update { s -> s.copy(skills = s.skills.filterNot { it.id == a.s("id") }) }
            "importSkill" -> scope.launch {
                val msg = runCatching {
                    val text = a.s("text")?.takeIf { it.isNotBlank() } ?: fetchSkill(a.s("url").orEmpty())
                    val skill = com.harnessmobile.app.data.Skill.parse(text) ?: throw IllegalArgumentException("Não achei nome nem instruções nesse texto")
                    app.settings.update { s -> s.copy(skills = s.skills.filterNot { it.name.equals(skill.name, true) } + skill) }
                    "Skill \"${skill.name}\" adicionada"
                }.getOrElse { "Não consegui importar: ${it.message}" }
                toast(msg)
            }
            "runEvals" -> runEvals(a)
            "storeList", "storeGet", "storeInstall", "storePublish", "storeRate" -> store(method, a)
            "openKeyboardSettings" -> activity.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "mirrorStart" -> {
                if (com.harnessmobile.app.device.HarnessAccessibilityService.instance == null) throw IllegalStateException("Ligue a Acessibilidade do Digit para espelhar a tela")
                val remote = app.settings.settings.value.mirrorRemote
                if (!remote && com.harnessmobile.app.mirror.MirrorServer.localAddress() == null) throw IllegalStateException("Conecte o celular a uma rede Wi-Fi para espelhar a tela, ou ligue “Fora de casa”")
                if (remote && app.settings.cloudToken == null) throw IllegalStateException("Para usar fora de casa, entre na sua conta em Configurações › Conta")
                com.harnessmobile.app.mirror.MirrorService.start(activity)
            }
            "setMirrorRemote" -> {
                val on = a.b("on") == true
                if (on && app.settings.cloudToken == null) throw IllegalStateException("Entre na sua conta em Configurações › Conta primeiro")
                app.settings.update { it.copy(mirrorRemote = on) }
            }
            "mirrorStop" -> com.harnessmobile.app.mirror.MirrorService.stop(activity)
            "subagentPause" -> com.harnessmobile.app.agent.SubAgentBoard.pause(a.l("id") ?: 0, a.b("on") == true)
            "subagentStop" -> com.harnessmobile.app.agent.SubAgentBoard.stop(a.l("id") ?: 0)
            "setCarApps" -> app.settings.update { s -> s.copy(carApps = (a["apps"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.distinct()?.take(20).orEmpty()) }
            "openUsageAccess" -> com.harnessmobile.app.hibernate.Hibernator.openUsageAccess(activity)
            "hibernateList" -> {
                if (!com.harnessmobile.app.hibernate.Hibernator.usageGranted(activity)) return buildJsonObject { put("granted", false) }
                val ranked = com.harnessmobile.app.hibernate.HibernateRules.rank(com.harnessmobile.app.hibernate.Hibernator.activity(activity)).take(40)
                return buildJsonObject {
                    put("granted", true)
                    putJsonArray("apps") {
                        ranked.forEach { x ->
                            addJsonObject {
                                put("pkg", x.pkg); put("label", x.label); put("serviceMillis", x.serviceMillis); put("serviceStarts", x.serviceStarts)
                                put("foregroundMillis", x.foregroundMillis); put("lastUsed", x.lastUsed)
                                put("never", com.harnessmobile.app.hibernate.Hibernator.neverReason(activity, x))
                            }
                        }
                    }
                }
            }
            "setHibernateRule" -> {
                val rule = com.harnessmobile.app.llm.LlmJson.decodeFromJsonElement(com.harnessmobile.app.hibernate.HibernateRule.serializer(), a["rule"] ?: throw IllegalArgumentException("regra ausente"))
                val info = runCatching { activity.packageManager.getApplicationInfo(rule.pkg, 0) }.getOrNull() ?: throw IllegalArgumentException("App não encontrado")
                val probe = com.harnessmobile.app.hibernate.AppActivity(rule.pkg, rule.label, 0, 0, 0, 0,
                    system = (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 && (info.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0)
                com.harnessmobile.app.hibernate.Hibernator.neverReason(activity, probe)?.let { throw IllegalArgumentException("Nunca hibernar: $it") }
                app.settings.update { s -> s.copy(hibernate = s.hibernate.filterNot { it.pkg == rule.pkg } + rule) }
                return JsonPrimitive(com.harnessmobile.app.hibernate.HibernateRules.preview(rule))
            }
            "removeHibernateRule" -> app.settings.update { s -> s.copy(hibernate = s.hibernate.filterNot { it.pkg == a.s("pkg") }) }
            "hibernateNow" -> {
                val rule = app.settings.settings.value.hibernate.firstOrNull { it.pkg == a.s("pkg") } ?: throw IllegalArgumentException("Escolha o app primeiro")
                scope.launch { toast(com.harnessmobile.app.hibernate.Hibernator.hibernate(activity, rule)) }
            }
            "useCheaper" -> {
                val target = app.settings.settings.value.providers.firstOrNull { it.name == a.s("provider") } ?: throw IllegalArgumentException("Provedor não encontrado")
                val model = a.s("model").orEmpty().ifBlank { target.model }
                app.settings.update { s ->
                    val providers = s.providers.map { if (it.id == target.id) it.copy(model = model, favorites = (it.favorites + model).distinct()) else it }
                    if (a.s("mode") == "active") s.copy(providers = providers, activeProviderId = target.id)
                    else s.copy(providers = providers, routerSimpleProviderId = target.id)
                }
            }
            "startCarMode" -> {
                val s = app.settings.settings.value
                if (s.carApps.isEmpty()) throw IllegalStateException("Escolha de quais apps o modo carro pode ler as mensagens")
                if (!com.harnessmobile.app.device.NotificationWatcher.isEnabled(activity)) throw IllegalStateException("Libere o Acesso a notificações do Digit (Agente › Automação por notificação)")
                if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) throw IllegalStateException("Permita o microfone para responder por voz")
                activity.startActivity(Intent(activity, com.harnessmobile.app.car.CarActivity::class.java))
            }
            "setWakeWord" -> {
                val on = a.b("on") == true
                if (on && !com.harnessmobile.app.voice.WakeWordService.available(activity)) {
                    throw IllegalStateException(
                        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) "Permita o microfone primeiro"
                        else "Este aparelho não tem reconhecimento de voz no próprio aparelho (precisa de Android 12 ou mais e o pacote de voz offline). O Digit não usa a nuvem para isso",
                    )
                }
                app.settings.update { it.copy(wakeWord = on) }
                if (on) com.harnessmobile.app.voice.WakeWordService.start(activity) else com.harnessmobile.app.voice.WakeWordService.stop(activity)
            }
            "setWakeSpeak" -> app.settings.update { it.copy(wakeSpeak = a.b("on") == true) }
            "mirrorDecide" -> com.harnessmobile.app.mirror.MirrorService.current?.decide(a.s("id").orEmpty(), a.b("allow") == true)
            "pickKeyboard" -> activity.runOnUiThread { activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java).showInputMethodPicker() }
            "evalResults" -> return loadEvals()
            "newConversation", "clear" -> session.newConversation()
            "openConversation" -> session.open(a.s("id").orEmpty())
            "renameConversation" -> session.rename(a.s("id").orEmpty(), a.s("title").orEmpty())
            "deleteConversation" -> session.delete(a.s("id").orEmpty())
            "cloudAuth" -> cloudAuth(a.s("url").orEmpty(), a.s("email").orEmpty(), a.s("password").orEmpty(), a.b("create") == true, a.s("inviteCode").orEmpty())
            "cloudLogout" -> cloudLogout()
            "cloudDeleteAccount" -> cloudDeleteAccount()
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
                session.clearMcpCache()
                testMcp(server)
            }
            "deleteMcp" -> { app.settings.update { s -> s.copy(mcpServers = s.mcpServers.filterNot { it.name == a.s("name") }) }; session.clearMcpCache() }
            "testMcp" -> app.settings.settings.value.mcpServers.firstOrNull { it.name == a.s("name") }?.let { testMcp(it) }
            "approve" -> session.resolveApproval(a.l("id") ?: 0, a.b("allow") == true, a.b("always") == true)
            "saveProvider" -> {
                val raw = a["provider"]!!.jsonObject
                val decoded = com.harnessmobile.app.llm.LlmJson.decodeFromJsonElement(ProviderConfig.serializer(), raw)
                val config = decoded.copy(
                    id = decoded.id.ifBlank { UUID.randomUUID().toString() },
                    name = decoded.name.ifBlank { "Provedor" },
                    baseUrl = decoded.baseUrl.trim(),
                    model = decoded.model.trim(),
                    headers = decoded.headers.filterKeys { it.isNotBlank() }.mapKeys { it.key.trim() }.mapValues { it.value.trim() },
                    contextWindow = decoded.contextWindow.coerceAtLeast(0),
                    maxTokens = decoded.maxTokens.coerceAtLeast(0),
                    retries = decoded.retries.coerceIn(0, 5),
                    systemRole = decoded.systemRole.takeIf { it in setOf("system", "developer") } ?: "system",
                    // The editor does not carry this list: keep what was learned for the provider.
                    textOnlyModels = if (raw.containsKey("textOnlyModels")) decoded.textOnlyModels
                    else app.settings.settings.value.providers.firstOrNull { it.id == decoded.id }?.textOnlyModels.orEmpty(),
                    caps = if (raw.containsKey("caps")) decoded.caps else app.settings.settings.value.providers.firstOrNull { it.id == decoded.id }?.caps.orEmpty(),
                )
                // null apiKey = keep the stored one; empty string = remove it.
                app.settings.saveProvider(config, a.s("apiKey"))
                return JsonPrimitive(config.id)
            }
            "catalog" -> return catalog
            "deleteProvider" -> app.settings.deleteProvider(a.s("id").orEmpty())
            "setActiveProvider" -> app.settings.update { it.copy(activeProviderId = a.s("id")) }
            "selectModel" -> {
                val id = a.s("id").orEmpty()
                val model = a.s("model").orEmpty().trim()
                if (model.isNotEmpty()) app.settings.update { s ->
                    s.copy(
                        activeProviderId = id,
                        providers = s.providers.map { p ->
                            if (p.id != id) p else p.copy(
                                model = model,
                                vision = a.b("vision") ?: p.vision,
                                // Turning vision on for a model is the user saying it does take images.
                                textOnlyModels = if (a.b("vision") == true) p.textOnlyModels - model else p.textOnlyModels,
                                contextWindow = a.i("contextWindow")?.coerceAtLeast(0) ?: p.contextWindow,
                                reasoning = if (a.containsKey("reasoning")) a.s("reasoning").orEmpty() else p.reasoning,
                                favorites = (p.favorites + model).distinct(),
                            )
                        },
                    )
                }
            }
            "testProvider" -> testProvider(a.s("id").orEmpty())
            "probeModels" -> probeModels(a.s("id").orEmpty())
            "checkBalance" -> scope.launch { app.session.checkBalance(a.s("id").orEmpty(), force = true)?.let { push("balance", it.toJson(a.s("id").orEmpty())) } }
            "listModels" -> listModels(a)
            "saveIntegration" -> app.settings.saveIntegration(a.s("name").orEmpty().trim(), a.s("token").orEmpty().trim())
            "deleteIntegration" -> app.settings.deleteIntegration(a.s("name").orEmpty())
            "updateAgent" -> app.settings.update { s ->
                s.copy(
                    maxSteps = a.i("maxSteps")?.coerceIn(1, 200) ?: s.maxSteps,
                    runTokenLimit = a.i("runTokenLimit")?.coerceIn(0, 50_000_000) ?: s.runTokenLimit,
                    runCostLimitUsd = a.d("runCostLimitUsd")?.coerceIn(0.0, 1000.0) ?: s.runCostLimitUsd,
                    dailyCostLimitUsd = a.d("dailyCostLimitUsd")?.coerceIn(0.0, 10_000.0) ?: s.dailyCostLimitUsd,
                    bubbleEnabled = a.b("bubbleEnabled") ?: s.bubbleEnabled,
                    bubbleColor = a.s("bubbleColor")?.takeIf { com.harnessmobile.app.device.BubbleStyle.color(it) != null } ?: s.bubbleColor,
                    bubbleSize = a.s("bubbleSize")?.uppercase()?.takeIf { it in setOf("P", "M", "G") } ?: s.bubbleSize,
                    bubbleShows = (a["bubbleShows"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.filter { it in setOf("acao", "tokens", "passo", "app") }?.distinct() ?: s.bubbleShows,
                    autoOffInBanks = a.b("autoOffInBanks") ?: s.autoOffInBanks,
                    localOnly = a.b("localOnly") ?: s.localOnly,
                    autoMemory = a.b("autoMemory") ?: s.autoMemory,
                    autoFallback = a.b("autoFallback") ?: s.autoFallback,
                    economyMode = a.b("economyMode") ?: s.economyMode,
                    activeProjectId = if (a.containsKey("activeProjectId")) a.s("activeProjectId")?.takeIf { it.isNotBlank() } else s.activeProjectId,
                    projects = (a["projects"] as? JsonArray)?.let { arr ->
                        com.harnessmobile.app.llm.LlmJson.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.data.Project.serializer()), arr)
                            .filter { it.name.isNotBlank() }.distinctBy { it.id }
                    } ?: s.projects,
                    triggers = (a["triggers"] as? JsonArray)?.let { arr ->
                        com.harnessmobile.app.llm.LlmJson.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.data.TriggerRule.serializer()), arr)
                            .filter { it.event in setOf("charging", "headset", "wifi") }
                    } ?: s.triggers,
                    recordFrames = a.b("recordFrames") ?: s.recordFrames,
                    voiceMode = a.b("voiceMode") ?: s.voiceMode,
                    notifRules = (a["notifRules"] as? JsonArray)?.let { arr ->
                        com.harnessmobile.app.llm.LlmJson.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.data.NotifRule.serializer()), arr)
                            .filter { it.pkg.isNotBlank() }.distinctBy { it.pkg }
                    } ?: s.notifRules,
                    routerSimpleProviderId = if (a.containsKey("routerSimpleProviderId")) a.s("routerSimpleProviderId")?.takeIf { it.isNotBlank() } else s.routerSimpleProviderId,
                    imageProviderId = if (a.containsKey("imageProviderId")) a.s("imageProviderId")?.takeIf { it.isNotBlank() } else s.imageProviderId,
                    imageModel = a.s("imageModel")?.trim() ?: s.imageModel,
                    trustedApps = (a["trustedApps"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }?.distinct() ?: s.trustedApps,
                    confirmSensitive = a.b("confirmSensitive") ?: s.confirmSensitive,
                    extraInstructions = a.s("extraInstructions") ?: s.extraInstructions,
                    theme = a.s("theme") ?: s.theme,
                    fallbackProviderId = if (a.containsKey("fallbackProviderId")) a.s("fallbackProviderId")?.takeIf { it.isNotBlank() } else s.fallbackProviderId,
                    stallSeconds = a.i("stallSeconds")?.coerceIn(15, 600) ?: s.stallSeconds,
                    contextBudgetTokens = a.i("contextBudgetTokens")?.coerceIn(4_000, 1_000_000) ?: s.contextBudgetTokens,
                    blockedApps = (a["blockedApps"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }?.distinct()?.take(100) ?: s.blockedApps,
                )
            }
            "openAccessibility" -> activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "browserSnapshot", "browserNav", "browserBack", "browserForward", "browserReload", "browserStop", "browserTap" -> browserAction(method, a)
            "shortcuts" -> return com.harnessmobile.app.llm.LlmJson.encodeToJsonElement(
                kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.agent.Shortcut.serializer()), app.shortcuts.all.value,
            )
            "shortcutDelete" -> app.shortcuts.delete(a.s("id").orEmpty())
            "shortcutRename" -> app.shortcuts.rename(a.s("id").orEmpty(), a.s("name").orEmpty())
            "recentPrompts" -> return JsonArray(app.runs.runs.map { it.prompt.trim() }.filter { it.length in 4..90 && !it.startsWith("Resumo de notificação") }
                .distinct().take(4).map { JsonPrimitive(it) })
            "undoLast" -> {
                val id = a.s("id") ?: app.runs.runs.firstOrNull()?.id ?: throw IllegalArgumentException("Nenhuma tarefa para desfazer")
                val trace = app.runs.store.load(id) ?: throw IllegalArgumentException("Execução não encontrada")
                val prompt = com.harnessmobile.app.agent.DigitActions.undoPrompt(trace) ?: throw IllegalArgumentException("A última tarefa não mexeu em nada que dê para desfazer")
                session.send(prompt)
            }
            "regenerate" -> session.regenerate()
            "enqueue" -> session.enqueue(a.s("text").orEmpty())
            "clearQueue" -> session.clearQueue()
            "acceptMemory" -> session.acceptMemory(a.s("text"))
            "answerShortcutOffer" -> session.answerShortcutOffer(a.b("save") == true, a.s("name"))
            "lessons" -> return JsonArray(app.lessons.all.value.reversed().map { l ->
                buildJsonObject { put("id", l.id); put("app", l.app); put("text", l.text); put("createdAt", l.createdAt) }
            })
            "lessonDelete" -> app.lessons.remove(a.s("id").orEmpty())
            "lessonClear" -> app.lessons.clear()
            "searchConversations" -> return JsonArray(app.session.searchConversations(a.s("query").orEmpty()).map { (m, snip) ->
                buildJsonObject { put("id", m.id); put("title", m.title); put("updatedAt", m.updatedAt); put("snippet", snip) }
            })
            "saveArtifact" -> {
                val name = a.s("name").orEmpty().replace(Regex("[^\\w.\\- ]"), "").trim().ifBlank { "artefato.txt" }.take(80)
                val dir = java.io.File(session.workspace, "artifacts").apply { mkdirs() }
                val file = java.io.File(dir, name)
                file.writeText(a.s("text").orEmpty())
                return JsonPrimitive("artifacts/${file.name}")
            }
            "editLast" -> session.regenerate(a.s("text"))
            "explainScreen" -> com.harnessmobile.app.agent.DigitActions.explainScreen(activity)
            "translateScreen" -> { activity.runOnUiThread { activity.moveTaskToBack(true) }; scope.launch { kotlinx.coroutines.delay(900); com.harnessmobile.app.device.ScreenText.translateFromOutside(activity.applicationContext) } }
            "readAloud" -> return JsonPrimitive(com.harnessmobile.app.device.ScreenText.readAloud(activity.applicationContext, a.s("text")?.takeIf { it.isNotBlank() }))
            "stopReading" -> com.harnessmobile.app.device.ScreenText.stopReading()
            "readScreenAloud" -> { activity.runOnUiThread { activity.moveTaskToBack(true) }; scope.launch { kotlinx.coroutines.delay(900); com.harnessmobile.app.device.ScreenText.readAloud(activity.applicationContext) } }
            "onDeviceList" -> return buildJsonObject {
                val folder = com.harnessmobile.app.llm.OnDeviceModels.folder(activity)
                put("folder", folder.absolutePath.substringAfter("/emulated/0/", folder.absolutePath))
                val active = app.settings.settings.value.providers.firstOrNull { it.id == ON_DEVICE_ID }
                put("active", app.settings.settings.value.activeProviderId == ON_DEVICE_ID)
                putJsonArray("models") {
                    com.harnessmobile.app.llm.OnDeviceModels.list(activity).forEach { f ->
                        addJsonObject {
                            put("name", f.name); put("label", com.harnessmobile.app.llm.OnDeviceModels.label(f.name))
                            put("sizeMb", f.length() / 1_048_576.0); put("context", com.harnessmobile.app.llm.OnDevicePrompt.contextTokens(f.name))
                            put("selected", active?.model == f.name)
                        }
                    }
                }
            }
            "onDeviceUse" -> {
                val name = a.s("name").orEmpty()
                val file = com.harnessmobile.app.llm.OnDeviceModels.file(activity, name) ?: throw IllegalArgumentException("Arquivo não encontrado na pasta")
                val config = ProviderConfig(
                    ON_DEVICE_ID, "IA no celular", ProviderKind.ON_DEVICE, "local://celular", file.name, vision = false,
                    contextWindow = com.harnessmobile.app.llm.OnDevicePrompt.contextTokens(file.name), retries = 0,
                )
                app.settings.update { s -> s.copy(providers = s.providers.filterNot { it.id == ON_DEVICE_ID } + config, activeProviderId = ON_DEVICE_ID) }
            }
            "onDeviceImport" -> activity.runOnUiThread { activity.pickOnDeviceModel() }
            "onDeviceDelete" -> {
                val name = a.s("name").orEmpty()
                com.harnessmobile.app.llm.OnDeviceModels.file(activity, name)?.delete()
                app.settings.update { s ->
                    val p = s.providers.firstOrNull { it.id == ON_DEVICE_ID }
                    if (p?.model != name) s else s.copy(providers = s.providers - p, activeProviderId = if (s.activeProviderId == ON_DEVICE_ID) s.providers.firstOrNull { it.id != ON_DEVICE_ID }?.id else s.activeProviderId)
                }
            }
            "pcPair" -> scope.launch {
                val result = runCatching { app.pc.pair(a.s("address").orEmpty(), a.s("code").orEmpty(), "${Build.MANUFACTURER} ${Build.MODEL}") }
                push("pcPair", buildJsonObject {
                    result.onSuccess { r ->
                        put("ok", r == com.harnessmobile.app.pc.PcLink.Pairing.APPROVED)
                        put("message", when (r) {
                            com.harnessmobile.app.pc.PcLink.Pairing.APPROVED -> "Conectado ao ${app.pc.name}"
                            com.harnessmobile.app.pc.PcLink.Pairing.WRONG_CODE -> "Código errado. Confira o código na janela do Digit PC"
                            com.harnessmobile.app.pc.PcLink.Pairing.LOCKED -> "Muitas tentativas erradas. Espere 10 minutos"
                            com.harnessmobile.app.pc.PcLink.Pairing.DENIED -> "O PC não permitiu (ninguém tocou em Sim, ou tocaram em Não)"
                        })
                    }.onFailure { put("ok", false); put("message", it.message ?: "Não consegui conectar") }
                })
            }
            "pcFrame" -> scope.launch {
                val r = runCatching { app.pc.frame() }
                push("pcFrame", buildJsonObject {
                    r.onSuccess { f ->
                        if (f == null) put("hidden", true)
                        else { put("image", "data:image/jpeg;base64," + android.util.Base64.encodeToString(f.jpeg, android.util.Base64.NO_WRAP)); put("width", f.width); put("height", f.height) }
                    }.onFailure { put("error", it.message ?: "PC não respondeu") }
                })
            }
            "pcInput" -> scope.launch {
                val action = a["action"] as? JsonObject ?: return@launch
                runCatching { app.pc.input(action) }.onSuccess { if (it != "ok") toast(it) }.onFailure { toast(it.message ?: "PC não respondeu") }
            }
            "pcDisconnect" -> scope.launch { app.pc.disconnect() }
            "openNotifAccess" -> activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "requestMic" -> activity.runOnUiThread { activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 41) }
            "requestLocation" -> activity.runOnUiThread { activity.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 42) }
            "saveRoutine" -> {
                val r = com.harnessmobile.app.llm.LlmJson.decodeFromJsonElement(com.harnessmobile.app.routines.Routine.serializer(), a["routine"] ?: throw IllegalArgumentException("rotina ausente"))
                    .let { it.copy(id = it.id.ifBlank { UUID.randomUUID().toString().take(8) }, name = it.name.trim().take(60)) }
                // Edited blocks go back to paused: the user reviews the preview again before it can fire.
                app.settings.update { s -> s.copy(routines = s.routines.filterNot { it.id == r.id } + r.copy(enabled = false)) }
                com.harnessmobile.app.routines.RoutineEngine.rescheduleAll(activity)
                return JsonPrimitive(r.id)
            }
            "deleteRoutine" -> {
                app.settings.update { s -> s.copy(routines = s.routines.filterNot { it.id == a.s("id") }) }
                com.harnessmobile.app.routines.RoutineEngine.cancel(activity, a.s("id").orEmpty())
            }
            "toggleRoutine" -> {
                val r = app.settings.settings.value.routines.firstOrNull { it.id == a.s("id") } ?: throw IllegalArgumentException("Rotina não encontrada")
                val on = a.b("enabled") == true
                if (on) com.harnessmobile.app.routines.RoutineRules.problems(r).firstOrNull()?.let { throw IllegalArgumentException(it) }
                app.settings.update { s -> s.copy(routines = s.routines.map { if (it.id == r.id) it.copy(enabled = on) else it }) }
                com.harnessmobile.app.routines.RoutineEngine.rescheduleAll(activity)
            }
            "runRoutineNow" -> {
                val r = app.settings.settings.value.routines.firstOrNull { it.id == a.s("id") } ?: throw IllegalArgumentException("Rotina não encontrada")
                com.harnessmobile.app.routines.RoutineRules.problems(r).firstOrNull()?.let { throw IllegalArgumentException(it) }
                if (session.running.value) throw IllegalStateException("Espere a tarefa atual terminar")
                session.runRoutine(r, "teste manual")
            }
            "listApps" -> return JsonArray(runCatching { com.harnessmobile.app.tools.launchableApps(activity) }.getOrDefault(emptyList())
                .sortedBy { it.label.lowercase() }.map { buildJsonObject { put("pkg", it.packageName); put("label", it.label) } })
            "disableAccessibility" -> {
                session.stop()
                com.harnessmobile.app.device.HarnessAccessibilityService.instance?.disableSelf()
            }
            "openAppInfo" -> activity.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            "requestNotifications" -> activity.runOnUiThread { activity.requestNotificationPermission() }
            "diagnostics" -> return com.harnessmobile.app.compat.Diagnostics.json(activity, isAccessibilityEnabled(), notificationsAllowed())
            "openBatterySettings" -> activity.runOnUiThread { com.harnessmobile.app.compat.Diagnostics.openBatterySettings(activity) }
            "saveSchedule" -> saveSchedule(a)
            "deleteSchedule" -> {
                val id = a.s("id").orEmpty()
                app.schedule.remove(id)
                Scheduler.cancel(activity, id)
            }
            "toggleSchedule" -> app.schedule.get(a.s("id").orEmpty())?.let {
                val next = it.copy(enabled = a.b("enabled") != false)
                app.schedule.put(next)
                Scheduler.reschedule(activity, next)
            }
            "runScheduleNow" -> app.schedule.get(a.s("id").orEmpty())?.let { t ->
                if (session.running.value) throw IllegalStateException("O agente está ocupado agora")
                activity.runOnUiThread { session.runScheduled(t.title, t.prompt) }
            }
            "openExactAlarmSettings" -> activity.runOnUiThread { Scheduler.openExactAlarmSettings(activity) }
            "linuxInstall" -> scope.launch { runCatching { app.linux.install() } }
            "linuxRemove" -> scope.launch { app.linux.remove() }
            "linuxTest" -> scope.launch { app.linux.selfTest() }
            "checkUpdate" -> app.updater.check()
            "installUpdate" -> app.updater.install()
            "openUrl" -> {
                val uri = Uri.parse(a.s("url").orEmpty().trim())
                require(uri.scheme in setOf("http", "https", "mailto", "tel")) { "Só abro links http, https, e-mail e telefone" }
                activity.runOnUiThread {
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { push("attachmentError", buildJsonObject { put("message", "Nenhum app abre esse link") }) }
                }
            }
            "shareText" -> activity.runOnUiThread {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.s("text").orEmpty())
                activity.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            "workspaceImage" -> {
                val name = a.s("name").orEmpty()
                require(Regex("img-\\d+\\.png").matches(name)) { "Imagem inválida" }
                val f = java.io.File(session.workspace, "images/$name")
                return if (!f.isFile) kotlinx.serialization.json.JsonNull
                else JsonPrimitive("data:image/png;base64," + android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP))
            }
            "saveImageToGallery" -> {
                val name = a.s("name").orEmpty()
                require(Regex("img-\\d+\\.png").matches(name)) { "Imagem inválida" }
                val f = java.io.File(session.workspace, "images/$name")
                require(f.isFile) { "A imagem não existe mais" }
                return JsonPrimitive(com.harnessmobile.app.tools.Gallery.save(activity, f.readBytes(), "image/png", "digit-$name"))
            }
            "copy" -> activity.runOnUiThread {
                val clipboard = activity.getSystemService(android.content.ClipboardManager::class.java)
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Digit", a.s("text").orEmpty()))
            }
            "exit" -> activity.runOnUiThread { activity.moveTaskToBack(true) }
            else -> throw IllegalArgumentException("Método desconhecido: $method")
        }
        return JsonNull
    }

    private fun toast(message: String) = push("toast", buildJsonObject { put("message", message) })

    /**
     * Loja de Skills e atalhos, over the same Worker as sync. Browsing needs only the server address; publishing and
     * rating need the account. Installed Skills start unapproved and shortcuts untrusted: the first use asks.
     */
    private fun store(method: String, a: JsonObject) {
        val s = app.settings.settings.value
        if (s.cloudUrl.isBlank()) throw IllegalStateException("A Loja usa o mesmo servidor da Conta: informe o endereço em Configurações › Conta")
        val client = com.harnessmobile.app.data.CloudClient(s.cloudUrl, app.settings.cloudToken)
        val json = com.harnessmobile.app.llm.LlmJson
        scope.launch {
            try {
                when (method) {
                    "storeList" -> push("store", client.storeList(a.s("kind")?.takeIf { it == "skill" || it == "shortcut" }, a.s("q").orEmpty()))
                    "storeGet" -> push("storeItem", preview(client.storeGet(a.s("id").orEmpty())))
                    "storeInstall" -> {
                        val item = client.storeGet(a.s("id").orEmpty())
                        val name = item.s("name").orEmpty()
                        val body = item["body"] as? JsonObject ?: throw IllegalStateException("Item vazio")
                        when (item.s("kind")) {
                            "skill" -> {
                                val text = body.s("text").orEmpty()
                                if (com.harnessmobile.app.ime.ImeAssist.containsSensitive(text)) throw IllegalStateException("Esta skill tem dado sensível; não instalei")
                                val skill = com.harnessmobile.app.data.Skill(UUID.randomUUID().toString().take(8), name, item.s("description").orEmpty(), text,
                                    source = "loja", approved = false)
                                app.settings.update { st -> st.copy(skills = st.skills.filterNot { it.name.equals(name, true) } + skill) }
                                toast("Skill \"$name\" instalada. Na primeira vez que o agente for usar, ele pede sua aprovação")
                            }
                            "shortcut" -> {
                                val steps = json.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.agent.ShortcutStep.serializer()), body["steps"] ?: JsonArray(emptyList()))
                                val sc = com.harnessmobile.app.agent.ShortcutRules.sanitize(com.harnessmobile.app.agent.Shortcut(
                                    UUID.randomUUID().toString().take(8), name, body.s("app").orEmpty(), steps, source = "loja", trusted = false,
                                )) ?: throw IllegalStateException("Este atalho digitaria CPF, cartão, senha ou PIN, ou tem um passo não permitido; não instalei")
                                app.shortcuts.save(sc)
                                toast("Atalho \"$name\" instalado. Na primeira vez que rodar, ele pede sua aprovação")
                            }
                        }
                    }
                    "storePublish" -> {
                        if (app.settings.cloudToken == null) throw IllegalStateException("Entre na sua conta (Configurações › Conta) para publicar")
                        val id = a.s("id").orEmpty()
                        val item = when (a.s("kind")) {
                            "skill" -> s.skills.firstOrNull { it.id == id }?.let { k ->
                                buildJsonObject {
                                    put("kind", "skill"); put("name", k.name); put("description", k.description)
                                    putJsonArray("apps") { (a["apps"] as? JsonArray)?.forEach { add(it) } }
                                    putJsonArray("asks") { add(JsonPrimitive("instruções para o agente (load_skill)")) }
                                    putJsonObject("body") { put("text", k.body) }
                                }
                            }
                            else -> app.shortcuts.all.value.firstOrNull { it.id == id }?.let { sc ->
                                com.harnessmobile.app.agent.ShortcutRules.sanitize(sc) ?: throw IllegalStateException("Este atalho tem dado sensível; não dá para publicar")
                                buildJsonObject {
                                    put("kind", "shortcut"); put("name", sc.name); put("description", a.s("description")?.takeIf { it.isNotBlank() } ?: sc.name)
                                    putJsonArray("apps") { com.harnessmobile.app.agent.ShortcutRules.appsOf(sc.steps).forEach { add(JsonPrimitive(it)) } }
                                    putJsonArray("asks") { com.harnessmobile.app.agent.ShortcutRules.asksOf(sc.steps).forEach { add(JsonPrimitive(it)) } }
                                    putJsonObject("body") {
                                        put("app", sc.app)
                                        put("steps", json.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.agent.ShortcutStep.serializer()), sc.steps))
                                    }
                                }
                            }
                        } ?: throw IllegalStateException("Item não encontrado")
                        if (com.harnessmobile.app.ime.ImeAssist.containsSensitive(item.toString())) throw IllegalStateException("Tem CPF, cartão ou senha no conteúdo; tire antes de publicar")
                        client.storePublish(item)
                        toast("Publicado na Loja")
                    }
                    "storeRate" -> { client.storeRate(a.s("id").orEmpty(), a.i("stars") ?: 0); toast("Avaliação enviada") }
                }
            } catch (e: Exception) {
                toast(e.message ?: "A Loja não respondeu")
                push("storeError", buildJsonObject { put("message", e.message ?: "erro") })
            }
        }
    }

    /** What the item does, which apps it touches and what it asks for, plus whether it passes the install filter. */
    private fun preview(item: JsonObject): JsonObject {
        val body = item["body"] as? JsonObject
        val blocked = when (item.s("kind")) {
            "skill" -> com.harnessmobile.app.ime.ImeAssist.containsSensitive(body?.s("text").orEmpty())
            else -> runCatching {
                val steps = com.harnessmobile.app.llm.LlmJson.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.agent.ShortcutStep.serializer()), body?.get("steps") ?: JsonArray(emptyList()))
                com.harnessmobile.app.agent.ShortcutRules.sanitize(com.harnessmobile.app.agent.Shortcut("x", "x", "", steps)) == null
            }.getOrDefault(true)
        }
        return JsonObject(item + ("blocked" to JsonPrimitive(blocked)))
    }

    /** A SKILL.md from a link; GitHub page links are turned into the raw file. HTTPS only, 200 KB at most. */
    private fun fetchSkill(url: String): String {
        var u = url.trim()
        require(u.startsWith("https://")) { "Use um link https" }
        Regex("""^https://github\.com/([^/]+)/([^/]+)/blob/(.+)$""").find(u)?.let { m ->
            u = "https://raw.githubusercontent.com/${m.groupValues[1]}/${m.groupValues[2]}/${m.groupValues[3]}"
        }
        val conn = java.net.URL(u).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 15_000; conn.readTimeout = 20_000
        try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            val out = java.io.ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8_192)
                while (out.size() < 200_000) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) }
            }
            return out.toByteArray().decodeToString()
        } finally { conn.disconnect() }
    }

    private val evalsFile get() = java.io.File(app.filesDir, "evals.json")
    private val evalsSerializer = kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.agent.Evals.Result.serializer())
    @Volatile private var evalsRunning = false

    private fun loadEvals(): JsonElement = runCatching {
        com.harnessmobile.app.llm.LlmJson.encodeToJsonElement(evalsSerializer,
            com.harnessmobile.app.llm.LlmJson.decodeFromString(evalsSerializer, evalsFile.readText()))
    }.getOrDefault(JsonArray(emptyList()))

    /** Teste de modelos: the same cases on each chosen provider·model, one after the other; results kept in evals.json. */
    private fun runEvals(a: JsonObject) {
        if (evalsRunning) throw IllegalStateException("Já tem um teste rodando")
        val targets = (a["targets"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val p = app.settings.settings.value.providers.firstOrNull { it.id == o.s("id") } ?: return@mapNotNull null
            p.copy(model = o.s("model")?.takeIf { it.isNotBlank() } ?: p.model)
        }.orEmpty().take(6)
        require(targets.isNotEmpty()) { "Escolha pelo menos um modelo" }
        evalsRunning = true
        scope.launch {
            try {
                val done = mutableListOf<com.harnessmobile.app.agent.Evals.Result>()
                for ((ti, p) in targets.withIndex()) {
                    val result = com.harnessmobile.app.agent.Evals.run(p.createClient(app.settings.apiKey(p.id)), p.name, p.model) { i, n ->
                        push("evalProgress", buildJsonObject {
                            put("label", "${p.name} · ${p.model}"); put("model", ti + 1); put("models", targets.size); put("case", i); put("cases", n)
                        })
                    }
                    done += result
                    val previous = runCatching { com.harnessmobile.app.llm.LlmJson.decodeFromString(evalsSerializer, evalsFile.readText()) }.getOrDefault(emptyList())
                    evalsFile.writeText(com.harnessmobile.app.llm.LlmJson.encodeToString(evalsSerializer, (listOf(result) + previous).take(30)))
                }
                push("evalDone", loadEvals())
                toast("Teste concluído: " + done.joinToString(" · ") { "${it.model} ${it.passed}/${it.total}" })
            } catch (e: Exception) {
                toast("Teste interrompido: ${e.message}")
                push("evalDone", loadEvals())
            } finally {
                evalsRunning = false
            }
        }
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
    private fun cloudAuth(url: String, email: String, password: String, create: Boolean, inviteCode: String) {
        scope.launch {
            val payload = try {
                val client = CloudClient(url)
                val token = if (create) client.register(email.trim(), password, inviteCode) else client.login(email.trim(), password)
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

    /** Deletes the account on the server first; only when that worked is the local sign-in cleared, so nothing is left orphaned. */
    private fun cloudDeleteAccount() {
        val s = app.settings.settings.value
        val token = app.settings.cloudToken
        if (token == null || s.cloudUrl.isBlank()) { cloudLogout(); return }
        scope.launch {
            val payload = try {
                CloudClient(s.cloudUrl, token).deleteAccount()
                app.settings.cloudToken = null
                app.settings.update { it.copy(cloudEmail = null, lastSyncAt = 0) }
                buildJsonObject { put("ok", true) }
            } catch (e: Exception) {
                buildJsonObject { put("ok", false); put("message", e.message ?: e.toString()) }
            }
            push("cloudDelete", payload)
        }
    }

    /** Accepts the unsaved form (kind, baseUrl, apiKey); an empty key falls back to the one stored for `id`. */
    private fun listModels(a: JsonObject) {
        val id = a.s("id").orEmpty()
        val key = cleanSecret(a.s("apiKey").orEmpty()).takeIf { it.isNotBlank() } ?: if (id.isNotBlank()) app.settings.apiKey(id) else ""
        val config = ProviderConfig(
            id = id.ifBlank { "draft" },
            name = "draft",
            kind = ProviderKind.valueOf(a.s("kind") ?: ProviderKind.OPENAI_COMPATIBLE.name),
            baseUrl = a.s("baseUrl").orEmpty().trim(),
            model = "",
            vision = false,
            headers = (a["headers"] as? JsonObject)?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty(),
        )
        scope.launch {
            val payload = try {
                var base = config.baseUrl.trimEnd('/')
                val models = try {
                    withTimeout(20_000) { config.createClient(key).listModels() }
                } catch (e: com.harnessmobile.app.llm.LlmException) {
                    // Most OpenAI-compatible gateways live under /v1; a 404 at <host>/models usually means it was left out.
                    if (e.statusCode != 404 || base.endsWith("/v1") || config.kind != ProviderKind.OPENAI_COMPATIBLE) throw e
                    base = "$base/v1"
                    withTimeout(20_000) { config.copy(baseUrl = base).createClient(key).listModels() }
                }
                buildJsonObject {
                    put("ok", true)
                    putJsonArray("models") { models.forEach { add(JsonPrimitive(it)) } }
                    if (base != config.baseUrl.trimEnd('/')) {
                        put("baseUrl", base)
                        put("message", "Corrigi a URL base para $base (faltava /v1).")
                    } else if (models.isEmpty()) put("message", "O provedor não devolveu a lista; digite o ID do modelo.")
                }
            } catch (e: Exception) {
                val hint = (e as? com.harnessmobile.app.llm.LlmException)?.statusCode?.let { code ->
                    when (code) {
                        401, 403 -> " — a chave foi recusada; confira se copiou inteira."
                        402 -> " — a chave está certa, mas acabou o saldo da conta nesse provedor."
                        404 -> " — endereço não encontrado; confira a URL base (normalmente termina em /v1)."
                        else -> ""
                    }
                }.orEmpty()
                buildJsonObject { put("ok", false); put("message", (e.message ?: e.toString()).take(200) + hint) }
            }
            push("models", payload)
        }
    }

    /** Tokens, money and requests of today's runs (local time) for one provider, or for all when [provider] is null. */
    private fun usageToday(provider: String?): JsonObject {
        val start = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val runs = app.runs.runs.filter { it.startedAt >= start && (provider == null || it.provider == provider) }
        return buildJsonObject {
            put("tokens", runs.sumOf { it.tokens }); put("costUsd", runs.sumOf { it.costUsd }); put("runs", runs.size)
            put("real", runs.isNotEmpty() && runs.all { it.realTokens })
        }
    }

    private var browsing: kotlinx.coroutines.Job? = null

    /** The visible "Navegador" tab: the same off-screen browser the agent uses, as a live picture plus its controls. */
    private fun browserAction(method: String, a: JsonObject) {
        if (method == "browserSnapshot" && browsing?.isActive == true) return
        browsing = scope.launch {
            val b = app.browser
            val error = runCatching {
                when (method) {
                    "browserNav" -> a.s("url").orEmpty().trim().takeIf { it.isNotEmpty() }?.let { b.open(if (it.startsWith("http")) it else "https://$it") }
                    "browserBack" -> b.back()
                    "browserForward" -> b.forward()
                    "browserReload" -> b.reload()
                    "browserStop" -> b.stopLoading()
                    "browserTap" -> b.tapAt(a.d("x") ?: 0.5, a.d("y") ?: 0.5)
                    else -> Unit
                }
            }.exceptionOrNull()?.message
            push("browser", buildJsonObject {
                put("url", b.currentUrl()); put("title", b.title())
                put("image", runCatching { b.snapshot() }.getOrNull())
                put("error", error)
                putJsonArray("visits") { b.visits.takeLast(15).reversed().forEach { (u, t, at) -> addJsonObject { put("url", u); put("title", t); put("at", at) } } }
            })
        }
    }

    private var probing: kotlinx.coroutines.Job? = null

    /** Runs [com.harnessmobile.app.llm.CapabilityProbe] on the provider's models (the ones in use, or up to 8 from its list). */
    private fun probeModels(id: String) {
        val provider = app.settings.settings.value.providers.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Provedor não existe")
        if (probing?.isActive == true) return
        probing = scope.launch {
            val key = app.settings.apiKey(id)
            var models = (provider.favorites + provider.model).filter { it.isNotBlank() }.distinct()
            if (models.size < 3) {
                val listed = runCatching { withTimeout(20_000) { provider.createClient(key).listModels() } }.getOrDefault(emptyList())
                models = (models + listed.filterNot { it in models }).take(8)
            }
            models = models.take(12)
            push("probe", buildJsonObject { put("id", id); put("done", 0); put("total", models.size) })
            val gate = kotlinx.coroutines.sync.Semaphore(3)
            var done = 0
            val results = kotlinx.coroutines.coroutineScope {
                models.map { model ->
                    async {
                        gate.acquire()
                        try {
                            val cfg = provider.copy(model = model, vision = true, textOnlyModels = emptyList())
                            val client = cfg.createClient(key)
                            var dropped = false
                            (client as? com.harnessmobile.app.llm.OpenAiCompatibleClient)?.onImagesRejected = { dropped = true }
                            val caps = com.harnessmobile.app.llm.CapabilityProbe.probe(client, { dropped })
                            synchronized(this@DigitBridge) { done++ }
                            push("probe", buildJsonObject { put("id", id); put("done", done); put("total", models.size); put("model", model) })
                            model to caps
                        } finally { gate.release() }
                    }
                }.map { it.await() }
            }
            app.settings.update { s ->
                s.copy(providers = s.providers.map { p ->
                    if (p.id != id) p else p.copy(
                        caps = p.caps + results,
                        textOnlyModels = (p.textOnlyModels + results.filter { it.second.vision == false }.map { it.first } -
                            results.filter { it.second.vision == true }.map { it.first }.toSet()).distinct(),
                    )
                })
            }
            push("probe", buildJsonObject { put("id", id); put("done", models.size); put("total", models.size); put("finished", true) })
        }
    }

    private fun testProvider(id: String) {
        val provider = app.settings.settings.value.providers.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Provedor não existe")
        scope.launch {
            val started = System.currentTimeMillis()
            fun elapsed() = "%.1f s".format(java.util.Locale("pt", "BR"), (System.currentTimeMillis() - started) / 1000.0)
            val payload = try {
                val client = provider.createClient(app.settings.apiKey(id))
                val reply = withTimeout(45_000) { client.complete("Responda apenas: OK", listOf(ChatMessage.User("ping")), emptyList()) }
                buildJsonObject { put("id", id); put("ok", true); put("message", "Conectado em ${elapsed()} · resposta: ${reply.text?.take(80) ?: "(vazia)"}") }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                // A key that lists models but whose model stays silent is a slow or queued model, not a bad key.
                val keyOk = runCatching { withTimeout(10_000) { provider.createClient(app.settings.apiKey(id)).listModels() }.isNotEmpty() }.getOrDefault(false)
                val why = if (keyOk) "A chave funciona, mas este modelo não respondeu em 45 s (fila ou plano gratuito lento). Escolha outro na faixa do chat ou em Editar."
                else "O provedor não respondeu em 45 s. Confira a internet e a URL."
                buildJsonObject { put("id", id); put("ok", false); put("message", why) }
            } catch (e: Exception) {
                val raw = e.message ?: e.toString()
                val hint = (e as? com.harnessmobile.app.llm.LlmException)?.let { com.harnessmobile.app.llm.ErrorHints.hintFor(it.statusCode, raw) }
                val message = if (hint != null) "$hint (${elapsed()})\n${raw.take(200)}" else "$raw (${elapsed()})"
                buildJsonObject { put("id", id); put("ok", false); put("message", message) }
            }
            push("providerTest", payload)
        }
    }

    fun stateJson(): JsonObject = buildJsonObject {
        put("running", session.running.value)
        put("paused", session.paused.value)
        put("tokens", session.tokens.value)
        put("tokenLimit", session.tokenLimit)
        put("cost", session.cost.value)
        put("lastRun", session.lastRun.value)
        put("outcomeKind", session.outcome.value?.kind)
        putJsonArray("queue") { session.queue.value.forEach { add(JsonPrimitive(it)) } }
        putJsonArray("memorySuggestions") { session.memorySuggestions.value.forEach { add(JsonPrimitive(it)) } }
        session.shortcutOffer.value?.let { o -> put("shortcutOffer", buildJsonObject { put("id", o.id); put("name", o.name); put("app", o.app); put("times", o.times) }) }
        putJsonArray("subagents") {
            com.harnessmobile.app.agent.SubAgentBoard.cards.value.forEach { c ->
                addJsonObject {
                    put("id", c.id); put("kind", c.kind); put("task", c.task); put("model", c.model); put("startedAt", c.startedAt)
                    put("step", c.step); put("doing", c.doing); put("place", c.place); put("status", c.status); put("endedAt", c.endedAt)
                }
            }
        }
        com.harnessmobile.app.mirror.MirrorService.status.value.let { m ->
            putJsonObject("mirror") {
                put("running", m.running); put("address", m.address); put("code", m.code); put("error", m.error)
                put("pendingIp", m.pendingIp); put("pendingId", m.pendingId)
                putJsonArray("clients") { m.clients.forEach { add(JsonPrimitive(if (it.startsWith("internet:")) "pela internet" else it)) } }
                put("remote", m.remote); put("remoteConnected", m.remoteConnected); put("remotePage", m.remotePage); put("remoteError", m.remoteError)
            }
        }
        put("step", session.currentStep)
        put("maxSteps", app.settings.settings.value.maxSteps)
        put("status", session.status.value)
        put("currentId", session.currentId.value)
        putJsonArray("conversations") {
            session.conversations.value.forEach { c ->
                addJsonObject { put("id", c.id); put("title", c.title); put("updatedAt", c.updatedAt); put("projectId", c.projectId); c.auto?.let { put("auto", it) } }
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
            put("risk", approval.risk); put("reason", approval.reason); put("image", approval.image)
            put("app", approval.app); put("canAlways", approval.canAlways)
        }
        val plan = session.plan.value
        if (plan == null) put("plan", JsonNull) else putJsonObject("plan") {
            put("id", plan.id)
            putJsonArray("steps") { plan.steps.forEach { add(JsonPrimitive(it)) } }
        }
        putJsonArray("items") {
            session.items.value.forEach { item ->
                addJsonObject {
                    put("id", item.id)
                    when (item) {
                        is UiItem.User -> {
                            put("kind", "user"); put("text", item.text)
                            if (item.thumbs.isNotEmpty()) putJsonArray("thumbs") { item.thumbs.forEach { add(JsonPrimitive(it)) } }
                        }
                        is UiItem.Assistant -> { put("kind", "assistant"); put("text", item.text) }
                        is UiItem.Info -> { put("kind", "info"); put("text", item.text); put("error", item.isError) }
                        is UiItem.Thought -> { put("kind", "thought"); put("text", item.text) }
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

    private fun saveSchedule(a: JsonObject) {
        val now = System.currentTimeMillis()
        val repeat = a.s("repeat") ?: ScheduledTask.ONCE
        require(repeat in ScheduledTask.repeats) { "Repetição inválida" }
        val prompt = a.s("prompt").orEmpty().trim()
        require(prompt.isNotEmpty()) { "Escreva o que o Digit deve fazer" }
        val title = a.s("title").orEmpty().trim().ifEmpty { prompt }.take(60)
        val existing = a.s("id")?.takeIf { it.isNotBlank() }?.let { app.schedule.get(it) }
        val id = existing?.id ?: UUID.randomUUID().toString().take(8)
        val base = ScheduledTask(id, title, prompt, repeat, createdAt = existing?.createdAt ?: now, lastRunAt = existing?.lastRunAt ?: 0, enabled = existing?.enabled ?: true)
        val task = if (repeat == ScheduledTask.INTERVAL) {
            base.copy(intervalMinutes = (a.i("intervalMinutes") ?: 60).coerceAtLeast(ScheduledTask.MIN_INTERVAL_MINUTES))
        } else {
            val minutes = ScheduleRules.parseTime(a.s("time").orEmpty()) ?: throw IllegalArgumentException("Horário inválido")
            if (repeat == ScheduledTask.ONCE) {
                val at = ScheduleRules.oneOffAt(a.s("date"), minutes, now)
                require(at > now) { "Esse horário já passou" }
                base.copy(at = at, lastRunAt = 0)
            } else base.copy(timeMinutes = minutes)
        }
        app.schedule.put(task)
        Scheduler.reschedule(activity, task)
    }

    private fun scheduleJson() = kotlinx.serialization.json.JsonArray(
        app.schedule.tasks.value.map { t ->
            buildJsonObject {
                put("id", t.id); put("title", t.title); put("prompt", t.prompt); put("repeat", t.repeat)
                put("enabled", t.enabled); put("lastRunAt", t.lastRunAt)
                put("summary", ScheduleRules.describe(t))
                put("next", ScheduleRules.nextRun(t, System.currentTimeMillis()))
                val zoned = if (t.repeat == ScheduledTask.ONCE) java.time.Instant.ofEpochMilli(t.at).atZone(java.time.ZoneId.systemDefault()) else null
                put("date", zoned?.toLocalDate()?.toString())
                val minutes = if (zoned != null) zoned.hour * 60 + zoned.minute else t.timeMinutes
                put("time", "%02d:%02d".format(minutes / 60, minutes % 60))
                put("intervalMinutes", t.intervalMinutes)
            }
        },
    )

    /** Provider catalog (assets/providers.json, built by tools/gen-provider-catalog.mjs); sent once on demand, not with every settings push. */
    private val catalog: JsonElement by lazy {
        runCatching {
            val text = activity.assets.open("providers.json").bufferedReader().use { it.readText() }
            Json.parseToJsonElement(text).jsonObject["providers"]!!
        }.getOrElse { JsonArray(emptyList()) }
    }

    fun settingsJson(): JsonObject {
        val s = app.settings.settings.value
        return buildJsonObject {
            putJsonArray("providers") {
                s.providers.forEach { p ->
                    add(
                        JsonObject(
                            com.harnessmobile.app.llm.LlmJson.encodeToJsonElement(ProviderConfig.serializer(), p).jsonObject + mapOf(
                                "hasKey" to JsonPrimitive(app.settings.hasApiKey(p.id) || p.kind == ProviderKind.ON_DEVICE),
                                "keyPreview" to (keyPreview(app.settings.apiKey(p.id))?.let { JsonPrimitive(it) } ?: JsonNull),
                                "balance" to (session.knownBalance(p.id)?.toJson(p.id) ?: JsonNull),
                                "quota" to (com.harnessmobile.app.llm.QuotaMeter.forUrl(p.baseUrl)?.toJson() ?: JsonNull),
                                "today" to usageToday(p.name),
                            ),
                        ),
                    )
                }
            }
            put("activeProviderId", s.activeProvider?.id)
            putJsonArray("integrations") { s.integrations.forEach { add(JsonPrimitive(it)) } }
            put("maxSteps", s.maxSteps)
            put("confirmSensitive", s.confirmSensitive)
            put("fallbackProviderId", s.fallbackProvider?.id)
            put("stallSeconds", s.stallSeconds)
            putJsonArray("blockedApps") { s.blockedApps.forEach { add(JsonPrimitive(it)) } }
            put("runTokenLimit", s.runTokenLimit)
            put("runCostLimitUsd", s.runCostLimitUsd)
            put("dailyCostLimitUsd", s.dailyCostLimitUsd)
            put("spentTodayUsd", runCatching { app.runs.spentToday() }.getOrDefault(0.0))
            put("usageToday", usageToday(null))
            put("bubbleEnabled", s.bubbleEnabled)
            putJsonObject("pc") { put("host", s.pcHost.removePrefix("http://")); put("name", s.pcName); put("paired", app.pc.paired); put("download", com.harnessmobile.app.pc.PcLink.DOWNLOAD) }
            put("mirrorRemote", s.mirrorRemote)
            put("cloudSignedIn", app.settings.cloudToken != null && s.cloudUrl.startsWith("https://"))
            put("bubbleColor", s.bubbleColor)
            put("bubbleSize", s.bubbleSize)
            putJsonArray("bubbleShows") { s.bubbleShows.forEach { add(JsonPrimitive(it)) } }
            put("autoOffInBanks", s.autoOffInBanks)
            put("localOnly", s.localOnly)
            put("autoMemory", s.autoMemory)
            put("autoFallback", s.autoFallback)
            put("economyMode", s.economyMode)
            put("keyboardEnabled", runCatching { com.harnessmobile.app.ime.DigitKeyboard.enabled(activity) }.getOrDefault(false))
            put("teaching", com.harnessmobile.app.device.HarnessAccessibilityService.instance?.teaching == true)
            putJsonArray("skills") {
                s.skills.forEach { k -> addJsonObject { put("id", k.id); put("name", k.name); put("description", k.description); put("body", k.body); put("enabled", k.enabled); put("source", k.source); put("approved", k.approved) } }
            }
            put("activeProjectId", s.activeProjectId)
            put("projects", com.harnessmobile.app.llm.LlmJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.data.Project.serializer()), s.projects))
            put("triggers", com.harnessmobile.app.llm.LlmJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.data.TriggerRule.serializer()), s.triggers))
            put("recordFrames", s.recordFrames)
            put("voiceMode", s.voiceMode)
            put("micGranted", activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            put("locationGranted", activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED)
            put("wakeWord", s.wakeWord)
            put("wakeSpeak", s.wakeSpeak)
            putJsonArray("carApps") { s.carApps.forEach { add(JsonPrimitive(it)) } }
            putJsonArray("hibernate") {
                s.hibernate.forEach { r ->
                    addJsonObject {
                        put("pkg", r.pkg); put("label", r.label); put("allowSync", r.allowSync); put("autoOnLeave", r.autoOnLeave)
                        put("preview", com.harnessmobile.app.hibernate.HibernateRules.preview(r))
                        put("adb", com.harnessmobile.app.hibernate.HibernateRules.adbCommand(r.pkg, r.allowSync)); put("adbUndo", com.harnessmobile.app.hibernate.HibernateRules.adbUndo(r.pkg))
                    }
                }
            }
            put("wakeWordAvailable", com.harnessmobile.app.voice.WakeWordService.available(activity))
            put("wakeWordRunning", com.harnessmobile.app.voice.WakeWordService.running)
            put("wakeWordStatus", com.harnessmobile.app.voice.WakeWordService.status)
            putJsonArray("routines") {
                s.routines.forEach { r ->
                    add(buildJsonObject {
                        put("id", r.id); put("name", r.name); put("enabled", r.enabled); put("lastRunAt", r.lastRunAt)
                        put("trigger", com.harnessmobile.app.llm.LlmJson.encodeToJsonElement(com.harnessmobile.app.routines.RoutineTrigger.serializer(), r.trigger))
                        put("actions", com.harnessmobile.app.llm.LlmJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.routines.RoutineAction.serializer()), r.actions))
                        put("when", com.harnessmobile.app.routines.RoutineRules.describeTrigger(r.trigger))
                        putJsonArray("preview") { com.harnessmobile.app.routines.RoutineRules.describe(r).forEach { add(JsonPrimitive(it)) } }
                        putJsonArray("problems") { com.harnessmobile.app.routines.RoutineRules.problems(r).forEach { add(JsonPrimitive(it)) } }
                        com.harnessmobile.app.routines.RoutineRules.nextTime(r.trigger, System.currentTimeMillis())?.takeIf { r.enabled }?.let { put("next", it) }
                    })
                }
            }
            put("notifAccess", com.harnessmobile.app.device.NotificationWatcher.isEnabled(activity))
            put("notifRules", com.harnessmobile.app.llm.LlmJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(com.harnessmobile.app.data.NotifRule.serializer()), s.notifRules))
            put("routerSimpleProviderId", s.routerSimpleProviderId)
            put("imageProviderId", s.imageProviderId)
            put("imageModel", s.imageModel)
            putJsonArray("trustedApps") { s.trustedApps.forEach { add(JsonPrimitive(it)) } }
            put("contextBudgetTokens", s.contextBudgetTokens)
            put("extraInstructions", s.extraInstructions)
            put("theme", s.theme.takeIf { it in setOf("escuro", "claro", "sistema") } ?: "escuro")
            put("systemDark", activity.isSystemDark())
            putJsonObject("permissions") {
                put("accessibility", isAccessibilityEnabled())
                put("accessibilityConnected", HarnessAccessibilityService.instance != null)
                put("notifications", notificationsAllowed())
                put("usage", runCatching { com.harnessmobile.app.hibernate.Hibernator.usageGranted(activity) }.getOrDefault(false))
                put("keyboardActive", Settings.Secure.getString(activity.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty().startsWith(activity.packageName + "/"))
                put("widgets", android.appwidget.AppWidgetManager.getInstance(activity).let { m ->
                    m.getAppWidgetIds(android.content.ComponentName(activity, DigitWidget::class.java)).size + m.getAppWidgetIds(android.content.ComponentName(activity, RoutinesWidget::class.java)).size
                })
            }
            put("version", BuildConfig.VERSION_NAME)
            put("voiceAvailable", activity.voiceAvailable())
            put("schedule", scheduleJson())
            put("exactAlarms", Scheduler.canScheduleExact(activity))
            putJsonObject("update") {
                val u = app.updater.state.value
                put("status", u.status); put("progress", u.progress); put("message", u.message)
                put("lastCheckAt", u.lastCheckAt)
                u.info?.let { i ->
                    putJsonObject("info") {
                        put("version", i.version); put("notes", i.notes); put("sizeMb", i.sizeBytes / 1_048_576.0)
                        put("sha256", i.sha256); put("url", i.url); put("fileName", i.url.substringAfterLast('/').ifBlank { "digit-${i.version}.apk" })
                    }
                }
            }
            putJsonObject("linux") {
                val l = app.linux.state.value
                put("supported", app.linux.supported()); put("installed", l.installed); put("busy", l.busy)
                put("message", l.message); put("version", com.harnessmobile.app.linux.LinuxEnvironment.ROOTFS_VERSION)
            }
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

    /** Before Android 13 notifications need no runtime permission; the user can still mute the app in system settings. */
    private fun notificationsAllowed(): Boolean {
        val permitted = Build.VERSION.SDK_INT < 33 ||
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return permitted && activity.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(activity.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val me = ComponentName(activity, HarnessAccessibilityService::class.java)
        val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(enabled) }
        return splitter.any { ComponentName.unflattenFromString(it) == me }
    }
}

private fun keyPreview(key: String): String? = when {
    key.isEmpty() -> null
    key.length <= 10 -> "${key.length} caracteres"
    else -> "${key.take(4)}…${key.takeLast(4)} · ${key.length} caracteres"
}

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.replace(',', '.')?.toDoubleOrNull()
