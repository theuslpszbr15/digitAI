package com.harnessmobile.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.text.TextUtils
import android.webkit.JavascriptInterface
import com.harnessmobile.app.BuildConfig
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.AgentSession
import com.harnessmobile.app.agent.UiItem
import com.harnessmobile.app.data.CloudClient
import com.harnessmobile.app.device.HarnessAccessibilityService
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.llm.ProviderKind
import com.harnessmobile.app.llm.ProviderPresets
import com.harnessmobile.app.llm.createClient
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
            "send" -> session.send(a.s("text").orEmpty())
            "stop" -> session.stop()
            "newConversation", "clear" -> session.newConversation()
            "openConversation" -> session.open(a.s("id").orEmpty())
            "renameConversation" -> session.rename(a.s("id").orEmpty(), a.s("title").orEmpty())
            "deleteConversation" -> session.delete(a.s("id").orEmpty())
            "cloudAuth" -> cloudAuth(a.s("url").orEmpty(), a.s("email").orEmpty(), a.s("password").orEmpty(), a.b("create") == true)
            "cloudLogout" -> cloudLogout()
            "cloudSync" -> scope.launch { session.syncNow() }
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
            "testProvider" -> testProvider(a.s("id").orEmpty())
            "saveIntegration" -> app.settings.saveIntegration(a.s("name").orEmpty().trim(), a.s("token").orEmpty().trim())
            "deleteIntegration" -> app.settings.deleteIntegration(a.s("name").orEmpty())
            "updateAgent" -> app.settings.update { s ->
                s.copy(
                    maxSteps = a.i("maxSteps")?.coerceIn(1, 200) ?: s.maxSteps,
                    confirmSensitive = a.b("confirmSensitive") ?: s.confirmSensitive,
                    extraInstructions = a.s("extraInstructions") ?: s.extraInstructions,
                    theme = a.s("theme") ?: s.theme,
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

    private fun testProvider(id: String) {
        val provider = app.settings.settings.value.providers.firstOrNull { it.id == id } ?: throw IllegalArgumentException("Provedor não existe")
        scope.launch {
            val payload = try {
                val reply = provider.createClient(app.settings.apiKey(id))
                    .complete("Responda apenas: OK", listOf(ChatMessage.User("ping")), emptyList())
                buildJsonObject { put("id", id); put("ok", true); put("message", "Conectado! Resposta: ${reply.text?.take(80) ?: "(vazia)"}") }
            } catch (e: Exception) {
                buildJsonObject { put("id", id); put("ok", false); put("message", e.message ?: e.toString()) }
            }
            push("providerTest", payload)
        }
    }

    fun stateJson(): JsonObject = buildJsonObject {
        put("running", session.running.value)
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
        val approval = session.pendingApproval.value
        if (approval == null) put("approval", JsonNull) else putJsonObject("approval") {
            put("id", approval.id); put("tool", approval.toolName); put("summary", approval.summary)
        }
        putJsonArray("items") {
            session.items.value.forEach { item ->
                addJsonObject {
                    put("id", item.id)
                    when (item) {
                        is UiItem.User -> { put("kind", "user"); put("text", item.text) }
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
                    }
                }
            }
            put("activeProviderId", s.activeProvider?.id)
            putJsonArray("integrations") { s.integrations.forEach { add(JsonPrimitive(it)) } }
            put("maxSteps", s.maxSteps)
            put("confirmSensitive", s.confirmSensitive)
            put("extraInstructions", s.extraInstructions)
            put("theme", s.theme.takeIf { it in setOf("escuro", "claro", "sistema") } ?: "escuro")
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

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.i(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
