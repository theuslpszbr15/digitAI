package com.harnessmobile.app.compat

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.text.TextUtils
import com.harnessmobile.app.device.HarnessAccessibilityService

/**
 * Some systems switch an accessibility service off after an app update or when they kill it. If the user granted
 * WRITE_SECURE_SETTINGS (`adb shell pm grant ... WRITE_SECURE_SETTINGS`, an explicit opt-in), Digit turns its own
 * service back on, but only if it had been connected before, so it never enables itself uninvited.
 */
object AccessibilityGuard {
    private const val PREFS = "a11y"
    private const val KEY_WANTED = "wanted"

    fun markConnected(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_WANTED, true).apply()
    }

    fun canSelfEnable(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun ensure(context: Context): Boolean {
        if (!canSelfEnable(context)) return false
        if (!context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_WANTED, false)) return false
        val me = ComponentName(context, HarnessAccessibilityService::class.java).flattenToString()
        val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(current) }
        if (splitter.any { it.equals(me, ignoreCase = true) }) return false
        val next = if (current.isBlank()) me else "$current:$me"
        return try {
            Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next)
            Settings.Secure.putInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            true
        } catch (e: SecurityException) {
            false
        }
    }
}
