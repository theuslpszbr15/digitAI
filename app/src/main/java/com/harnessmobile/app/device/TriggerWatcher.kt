package com.harnessmobile.app.device

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.harnessmobile.app.HarnessApp

/**
 * Gatilhos: listens for charging, headset and Wi-Fi while Digit's accessibility service runs, and starts the routine
 * the user tied to that event, unattended (like a scheduled task: anything that would ask is refused). Each event
 * fires at most once every 10 minutes, and never while another task is running.
 */
class TriggerWatcher(private val context: Context) {
    private val app = context.applicationContext as HarnessApp
    private val last = mutableMapOf<String, Long>()
    private var wifiUp = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> fire("charging")
                Intent.ACTION_HEADSET_PLUG -> if (intent.getIntExtra("state", 0) == 1 && !isInitialStickyBroadcast) fire("headset")
            }
        }
    }

    private val wifi = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { if (!wifiUp) { wifiUp = true; fire("wifi") } }
        override fun onLost(network: Network) { wifiUp = false }
    }

    fun start() {
        context.registerReceiver(receiver, IntentFilter().apply { addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_HEADSET_PLUG) }, Context.RECEIVER_NOT_EXPORTED)
        // The first callback reports the network that is already up: not a new connection.
        wifiUp = true
        runCatching {
            context.getSystemService(ConnectivityManager::class.java)
                .registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifi)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ wifiUp = isWifi() }, 1_500)
    }

    private fun isWifi(): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)

    fun stop() {
        runCatching { context.unregisterReceiver(receiver) }
        runCatching { context.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wifi) }
    }

    private fun fire(event: String) {
        com.harnessmobile.app.routines.RoutineEngine.onEvent(context, event)
        val now = System.currentTimeMillis()
        if (now - (last[event] ?: 0) < 10 * 60_000) return
        val rule = app.settings.settings.value.triggers.firstOrNull { it.enabled && it.event == event && it.routine.isNotBlank() } ?: return
        if (app.session.running.value) return
        last[event] = now
        app.session.runScheduled("Gatilho: ${LABELS[event] ?: event}", rule.routine)
    }

    companion object {
        val LABELS = mapOf("charging" to "começou a carregar", "headset" to "fone conectado", "wifi" to "Wi-Fi conectado")
    }
}
