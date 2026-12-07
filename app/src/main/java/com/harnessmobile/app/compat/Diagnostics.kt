package com.harnessmobile.app.compat

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.webkit.WebView
import com.harnessmobile.app.BuildConfig
import com.harnessmobile.app.device.HarnessAccessibilityService
import com.harnessmobile.app.tools.navigationMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

/** Device profile and self-checks. The report carries no keys, tokens, chat content or personal data. */
object Diagnostics {
    data class Check(val id: String, val title: String, val ok: Boolean, val detail: String, val action: String? = null)

    fun checks(context: Context, accessibilityEnabled: Boolean, notificationsAllowed: Boolean): List<Check> {
        val power = context.getSystemService(PowerManager::class.java)
        val batteryOk = power.isIgnoringBatteryOptimizations(context.packageName)
        val webView = webViewVersion()
        return listOf(
            Check(
                "accessibility", "Controle da tela",
                accessibilityEnabled && HarnessAccessibilityService.instance != null,
                if (accessibilityEnabled && HarnessAccessibilityService.instance == null) "Ligado, mas o serviço não está conectado: reative-o" else "Acessibilidade › Apps instalados › Digit",
                "openAccessibility",
            ),
            Check("notifications", "Notificações", notificationsAllowed, "Permitir/Negar e progresso fora do app", "requestNotifications"),
            Check(
                "battery", "Bateria sem restrição", batteryOk,
                if (batteryOk) "Sem otimização" else "O sistema pode congelar o Digit com a tela apagada",
                "openBatterySettings",
            ),
            Check("webview", "WebView do sistema", webView != null, webView ?: "Ausente ou desativado: a interface não abre"),
        )
    }

    fun profile(context: Context): Map<String, String> {
        val metrics = context.resources.displayMetrics
        return linkedMapOf(
            "App" to "Digit ${BuildConfig.VERSION_NAME}",
            "Aparelho" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.BRAND})",
            "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "Versão do sistema" to Build.DISPLAY.take(60),
            "Patch de segurança" to (Build.VERSION.SECURITY_PATCH.takeIf { it.isNotBlank() } ?: "—"),
            "Idioma" to Locale.getDefault().toLanguageTag(),
            "Tela" to "${metrics.widthPixels}x${metrics.heightPixels} @ ${metrics.densityDpi}dpi",
            "Navegação" to navigationMode(context),
            "WebView" to (webViewVersion() ?: "indisponível"),
        )
    }

    fun json(context: Context, accessibilityEnabled: Boolean, notificationsAllowed: Boolean): JsonObject {
        val guide = OemGuides.forDevice(Build.MANUFACTURER, Build.BRAND)
        val checks = checks(context, accessibilityEnabled, notificationsAllowed)
        val profile = profile(context)
        return buildJsonObject {
            put("profile", buildJsonObject { profile.forEach { (k, v) -> put(k, v) } })
            put("checks", JsonArray(checks.map {
                buildJsonObject {
                    put("id", it.id); put("title", it.title); put("ok", it.ok); put("detail", it.detail)
                    it.action?.let { a -> put("action", a) }
                }
            }))
            put("oem", buildJsonObject {
                put("family", guide.family)
                put("steps", buildJsonArray { guide.steps.forEach { add(JsonPrimitive(it)) } })
                put("canOpen", guide.screens.isNotEmpty())
            })
            put("report", report(profile, checks, guide))
        }
    }

    fun report(profile: Map<String, String>, checks: List<Check>, guide: OemGuide): String = buildString {
        appendLine("Relatório de compatibilidade do Digit")
        profile.forEach { (k, v) -> appendLine("$k: $v") }
        appendLine()
        checks.forEach { appendLine("[${if (it.ok) "ok" else "falta"}] ${it.title}: ${it.detail}") }
        appendLine()
        appendLine("Guia: ${guide.family}")
        guide.steps.forEach { appendLine("- $it") }
    }.trim()

    /** Opens the vendor's autostart/battery screen when it exists, otherwise the standard battery settings. */
    fun openBatterySettings(context: Context): String {
        val guide = OemGuides.forDevice(Build.MANUFACTURER, Build.BRAND)
        for ((pkg, cls) in guide.screens) {
            if (tryStart(context, Intent().setComponent(ComponentName(pkg, cls)))) return "vendor"
        }
        val standard = listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
        )
        standard.forEach { if (tryStart(context, it)) return "standard" }
        return "none"
    }

    private fun tryStart(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        false
    }

    private fun webViewVersion(): String? = try {
        WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" }
    } catch (e: Throwable) {
        null
    }
}
