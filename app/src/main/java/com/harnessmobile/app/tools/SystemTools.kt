package com.harnessmobile.app.tools

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import com.harnessmobile.app.device.HarnessAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** App launching and device-level tools (no accessibility needed, but it is used when available). */
fun systemTools(context: Context): List<Tool> =
    listOf(ListApps(context), OpenApp(context), OpenUrl(context), DeviceInfo(context), Wait)

internal data class AppEntry(val label: String, val packageName: String)

internal fun launchableApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    // ResolveInfoFlags only exists from Android 13; Android 11 and 12 take a plain int.
    val resolved = if (Build.VERSION.SDK_INT >= 33) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(intent, 0)
    }
    return resolved
        .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
        .distinctBy { it.packageName }
        .sortedBy { it.label.lowercase() }
}

/** Starting activities from the background is allowed for apps with a bound accessibility service. */
private fun launcherContext(context: Context): Context = HarnessAccessibilityService.instance ?: context

private class ListApps(private val context: Context) : Tool {
    override val name = "list_apps"
    override val description = "Lista apps instalados (nome e pacote). Use 'filter' para buscar."
    override val parameters = schema { string("filter", "Trecho do nome ou pacote") }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val filter = args.str("filter")?.lowercase()
        val apps = launchableApps(context).filter {
            filter == null || it.label.lowercase().contains(filter) || it.packageName.lowercase().contains(filter)
        }
        return ToolOutput(if (apps.isEmpty()) "Nenhum app encontrado." else apps.joinToString("\n") { "${it.label} — ${it.packageName}" })
    }
}

private class OpenApp(private val context: Context) : Tool {
    override val name = "open_app"
    override val description = "Abre um app pelo nome (ex: \"WhatsApp\") ou pacote (ex: com.whatsapp)."
    override val parameters = schema { string("app", "Nome ou pacote do app", required = true) }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val query = args.reqStr("app").trim()
        val apps = launchableApps(context)
        val match = apps.firstOrNull { it.packageName.equals(query, true) }
            ?: apps.firstOrNull { it.label.equals(query, true) }
            ?: apps.firstOrNull { it.label.contains(query, true) }
            ?: throw ToolException("App \"$query\" não encontrado. Use list_apps.")
        val intent = context.packageManager.getLaunchIntentForPackage(match.packageName)
            ?: throw ToolException("${match.label} não pode ser aberto.")
        // Already in front: opening again would waste time and, in some apps, go back to their home screen.
        if (com.harnessmobile.app.device.HarnessAccessibilityService.instance?.foregroundPackage() == match.packageName) {
            return ToolOutput("${match.label} já está aberto na frente, onde estava. Use read_screen para ver a tela.")
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        launcherContext(context).startActivity(intent)
        // Wait for the app to come up instead of a fixed pause; most apps are in front in well under a second.
        val until = System.currentTimeMillis() + 2_500
        while (System.currentTimeMillis() < until &&
            com.harnessmobile.app.device.HarnessAccessibilityService.instance?.foregroundPackage() != match.packageName) delay(150)
        delay(350)
        return ToolOutput("${match.label} aberto. Use read_screen para ver a tela.")
    }
}

private class OpenUrl(private val context: Context) : Tool {
    override val name = "open_url"
    override val description =
        "Abre um link/URI com o app padrão: sites (https://), tel:, mailto:, geo:, whatsapp://send?phone=..&text=.., market://details?id=.."
    override val parameters = schema { string("url", "URL ou URI", required = true) }
    override fun mustApprove(args: JsonObject) = (args.str("url")?.trim()?.lowercase().orEmpty()).let {
        it.startsWith("tel:") || it.startsWith("sms:") || it.startsWith("smsto:") || it.startsWith("mms:")
    }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val url = args.reqStr("url")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            launcherContext(context).startActivity(intent)
        } catch (e: Exception) {
            throw ToolException("Nenhum app consegue abrir: $url")
        }
        delay(1500)
        return ToolOutput("Aberto: $url")
    }
}

private class DeviceInfo(private val context: Context) : Tool {
    override val name = "device_info"
    override val description = "Data/hora, modelo, versão do Android, bateria e tamanho de tela."
    override val parameters = schema {}
    override suspend fun execute(args: JsonObject): ToolOutput {
        val battery = context.getSystemService(BatteryManager::class.java)
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val screen = HarnessAccessibilityService.instance?.screenSize()?.let { "${it.first}x${it.second}" } ?: "desconhecido"
        val now = SimpleDateFormat("EEEE, dd/MM/yyyy HH:mm", Locale("pt", "BR")).format(Date())
        return ToolOutput(
            "Agora: $now\nAparelho: ${Build.MANUFACTURER} ${Build.MODEL}\nAndroid ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
                "Bateria: $level%${if (battery.isCharging) " (carregando)" else ""}\nTela: $screen\nNavegação: ${navigationMode(context)}",
        )
    }
}

private object Wait : Tool {
    override val name = "wait"
    override val description = "Espera N segundos (carregamentos, animações). Máx 30."
    override val parameters = schema { integer("seconds", "Segundos", required = true) }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val seconds = args.reqInt("seconds").coerceIn(1, 30)
        delay(seconds * 1000L)
        return ToolOutput("Esperou ${seconds}s.")
    }
}

/** Gesture navigation hides the back/home/recents buttons, so the agent must be told which mode is active. */
fun navigationMode(context: Context): String = when (Settings.Secure.getInt(context.contentResolver, "navigation_mode", 0)) {
    2 -> "por gestos (sem botões na tela; use press_key back/home/recents)"
    1 -> "2 botões"
    else -> "3 botões"
}
