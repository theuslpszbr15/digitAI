package com.harnessmobile.app.hibernate

import kotlinx.serialization.Serializable

/** What the phone says about one app over the last day (Acesso ao uso). */
data class AppActivity(
    val pkg: String,
    val label: String,
    /** Time with a foreground service running (music, sync, location…), the closest thing to background work Android reports. */
    val serviceMillis: Long,
    val serviceStarts: Int,
    val foregroundMillis: Long,
    val lastUsed: Long,
    val system: Boolean = false,
    val launcher: Boolean = false,
)

/**
 * One app the user chose to hibernate. [allowSync]: only its background processes are ended, so its push messages keep
 * arriving; otherwise it is force-stopped and gets nothing until the user opens it. [autoOnLeave]: do it on leaving the app.
 */
@Serializable
data class HibernateRule(val pkg: String, val label: String, val allowSync: Boolean = false, val autoOnLeave: Boolean = false)

object HibernateRules {
    private val WHATSAPP = setOf("com.whatsapp", "com.whatsapp.w4b")
    private val CLOCKS = setOf(
        "com.google.android.deskclock", "com.android.deskclock", "com.sec.android.app.clockpackage", "com.android.alarmclock",
        "com.oneplus.deskclock", "com.coloros.alarmclock", "com.miui.clock", "com.huawei.deskclock", "com.motorola.timeweatherwidget",
    )

    /** Why [a] can never be hibernated; null when it can. */
    fun neverReason(a: AppActivity, digitPkg: String, isBank: (String) -> Boolean): String? = when {
        a.pkg == digitPkg -> "o próprio Digit"
        a.pkg in WHATSAPP -> "WhatsApp: mensagens atrasariam"
        isBank(a.pkg) -> "app de banco"
        a.pkg in CLOCKS || a.pkg.contains("clock", true) || a.pkg.contains("alarm", true) -> "alarme e relógio"
        a.launcher -> "tela inicial"
        a.system -> "app do sistema"
        else -> null
    }

    /** Apps that worked the most in the background, worst first; apps that did nothing are left out. */
    fun rank(all: List<AppActivity>): List<AppActivity> =
        all.filter { it.serviceMillis > 0 || it.serviceStarts > 0 }
            .sortedWith(compareByDescending<AppActivity> { it.serviceMillis }.thenByDescending { it.serviceStarts })

    /** What will happen, shown before the user confirms. */
    fun preview(rule: HibernateRule): String = if (rule.allowSync) {
        "${rule.label}: os processos em segundo plano param agora. As notificações continuam chegando (sincronizar permitido)."
    } else {
        "${rule.label}: o app é forçado a parar e não roda mais sozinho — sem notificações, alarmes ou sincronização — " +
            "até você abrir ele de novo. Abriu, volta ao normal."
    }

    /**
     * The adb alternative for a permanent restriction that survives restarts (Android's own "restricted background"),
     * to run once from a computer. Digit cannot run it by itself.
     */
    fun adbCommand(pkg: String, allowSync: Boolean): String =
        if (allowSync) "adb shell am kill $pkg" else "adb shell cmd appops set $pkg RUN_ANY_IN_BACKGROUND ignore"

    fun adbUndo(pkg: String) = "adb shell cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow"
}
