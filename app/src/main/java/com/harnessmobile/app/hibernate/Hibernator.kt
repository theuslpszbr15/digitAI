package com.harnessmobile.app.hibernate

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.AgentService
import com.harnessmobile.app.agent.SensitiveApps
import com.harnessmobile.app.device.HarnessAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Hibernar apps (Brevent-style, without adb): lists what worked most in the background (from Acesso ao uso), and for
 * the apps the user picked either ends their background processes (sync allowed) or force-stops them through the
 * system's own app page, using Digit's accessibility. Nothing is touched without the user choosing the app.
 */
object Hibernator {
    private val scope = CoroutineScope(Dispatchers.Main)
    private val lock = Mutex()
    private var pendingLeave: Job? = null
    private var lastForeground: String? = null

    private val FORCE_STOP = listOf("Forçar parada", "Forçar interrupção", "Forçar encerramento", "Forçar fechamento", "Force stop", "Forzar detención", "Finalizar")
    private val CONFIRM = listOf("OK", "Ok", "Forçar parada", "Forçar interrupção", "Confirmar", "Force stop", "Aceitar")

    fun usageGranted(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }

    fun openUsageAccess(context: Context) =
        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /** The last 24 h of usage events, folded per app. */
    fun activity(context: Context): List<AppActivity> {
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val pm = context.packageManager
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(now - 86_400_000L, now)
        val service = mutableMapOf<String, Long>(); val starts = mutableMapOf<String, Int>(); val fgs = mutableMapOf<String, Long>()
        val fg = mutableMapOf<String, Long>(); val resumed = mutableMapOf<String, Long>(); val last = mutableMapOf<String, Long>()
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            val p = e.packageName ?: continue
            when (e.eventType) {
                FGS_START -> { fgs[p] = e.timeStamp; starts[p] = (starts[p] ?: 0) + 1 }
                FGS_STOP -> fgs.remove(p)?.let { service[p] = (service[p] ?: 0) + (e.timeStamp - it) }
                UsageEvents.Event.ACTIVITY_RESUMED -> { resumed[p] = e.timeStamp; last[p] = e.timeStamp }
                UsageEvents.Event.ACTIVITY_PAUSED -> resumed.remove(p)?.let { fg[p] = (fg[p] ?: 0) + (e.timeStamp - it) }
            }
        }
        fgs.forEach { (p, t) -> service[p] = (service[p] ?: 0) + (now - t) }
        val home = runCatching { pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName }.getOrNull()
        return (service.keys + starts.keys).distinct().mapNotNull { p ->
            val info = runCatching { pm.getApplicationInfo(p, 0) }.getOrNull() ?: return@mapNotNull null
            AppActivity(
                p, pm.getApplicationLabel(info).toString(), service[p] ?: 0, starts[p] ?: 0, fg[p] ?: 0, last[p] ?: 0,
                system = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 && (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0,
                launcher = p == home,
            )
        }
    }

    fun neverReason(context: Context, a: AppActivity) = HibernateRules.neverReason(a, context.packageName) { SensitiveApps.isBank(it) }

    /** Hibernates one app; returns what happened, in words. */
    suspend fun hibernate(context: Context, rule: HibernateRule): String = lock.withLock {
        val am = context.getSystemService(ActivityManager::class.java)
        if (rule.allowSync) {
            am.killBackgroundProcesses(rule.pkg)
            return@withLock "${rule.label}: processos em segundo plano encerrados; notificações continuam."
        }
        val service = HarnessAccessibilityService.instance ?: return@withLock "${rule.label}: ligue a Acessibilidade do Digit para forçar a parada."
        if (service.foregroundPackage() == rule.pkg) { service.globalKey("home"); delay(700) }
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${rule.pkg}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_HISTORY))
        var button: Pair<android.view.accessibility.AccessibilityNodeInfo, Boolean>? = null
        repeat(12) { if (button == null) { delay(250); button = service.findButton(FORCE_STOP) } }
        val (node, enabled) = button ?: run { service.globalKey("back"); return@withLock "${rule.label}: não achei “Forçar parada” nesta versão do Android; nada foi feito." }
        if (!enabled) { service.globalKey("back"); return@withLock "${rule.label}: já estava parado." }
        service.click(node)
        var confirm: Pair<android.view.accessibility.AccessibilityNodeInfo, Boolean>? = null
        repeat(8) { if (confirm == null) { delay(250); confirm = service.findButton(CONFIRM) } }
        confirm?.first?.let { service.click(it) }
        delay(400)
        service.globalKey("back")
        "${rule.label}: hibernado. Só volta a rodar quando você abrir."
    }

    /** Accessibility: the app in front changed. A rule with "ao sair" hibernates its app 20 s after the user leaves it. */
    fun onForeground(context: Context, pkg: String) {
        if (pkg == "com.android.systemui" || pkg == context.packageName || pkg == "com.android.settings") return
        val prev = lastForeground
        lastForeground = pkg
        if (prev == null || prev == pkg) return
        val app = context.applicationContext as HarnessApp
        val rule = app.settings.settings.value.hibernate.firstOrNull { it.pkg == prev && it.autoOnLeave } ?: return
        pendingLeave?.cancel()
        pendingLeave = scope.launch {
            delay(20_000)
            val service = HarnessAccessibilityService.instance ?: return@launch
            val screenOn = context.getSystemService(PowerManager::class.java).isInteractive
            // Never while the agent works, the user went back to the app, or the screen is off/locked.
            if (app.session.running.value || service.foregroundPackage() == rule.pkg || !screenOn) return@launch
            val result = hibernate(context, rule)
            if (!rule.allowSync) AgentService.postMessage(context, "Hibernar", result)
        }
    }

    /** After a restart: automatic rules need Digit's accessibility running again; say so if it is not. */
    fun afterBoot(context: Context) {
        val rules = (context.applicationContext as HarnessApp).settings.settings.value.hibernate
        if (rules.none { it.autoOnLeave }) return
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().contains(context.packageName)
        if (!enabled) AgentService.postMessage(context, "Hibernar apps pausado", "Depois de reiniciar, ligue de novo a Acessibilidade do Digit para a hibernação automática voltar.")
    }

    private const val FGS_START = 19 // UsageEvents.Event.FOREGROUND_SERVICE_START (API 29)
    private const val FGS_STOP = 20
}
