package com.harnessmobile.app.device

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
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
            if (intent.action == Intent.ACTION_POWER_CONNECTED) fire("charging")
        }
    }

    /**
     * Fone: wired, USB and Bluetooth (A2DP/LE) all arrive here; ACTION_HEADSET_PLUG only covers wired ones. Fires when
     * the first headset shows up, so a Bluetooth pair that registers several outputs at once counts as one connection.
     */
    private val audio = context.getSystemService(AudioManager::class.java)
    private val headsets = mutableSetOf<Int>()
    private val audioCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            val fresh = added.filter { isHeadset(it) && it.id !in headsets }
            if (fresh.isEmpty()) return
            val wasEmpty = headsets.isEmpty()
            fresh.forEach { headsets += it.id }
            if (wasEmpty) fire("headset")
        }

        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { removed.forEach { headsets -= it.id } }
    }

    private val wifi = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { if (!wifiUp) { wifiUp = true; fire("wifi") } }
        override fun onLost(network: Network) { wifiUp = false }
    }

    fun start() {
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_POWER_CONNECTED), Context.RECEIVER_NOT_EXPORTED)
        // Headsets already connected are not a new connection; the callback reports them again right after registering.
        headsets += audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter(::isHeadset).map { it.id }
        audio.registerAudioDeviceCallback(audioCallback, android.os.Handler(android.os.Looper.getMainLooper()))
        // The first callback reports the network that is already up: not a new connection.
        wifiUp = true
        runCatching {
            context.getSystemService(ConnectivityManager::class.java)
                .registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifi, android.os.Handler(android.os.Looper.getMainLooper()))
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ wifiUp = isWifi() }, 1_500)
    }

    private fun isWifi(): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)

    fun stop() {
        runCatching { context.unregisterReceiver(receiver) }
        runCatching { audio.unregisterAudioDeviceCallback(audioCallback) }
        headsets.clear()
        runCatching { context.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(wifi) }
    }

    private fun fire(event: String) {
        com.harnessmobile.app.routines.RoutineEngine.onEvent(context, event)
        val now = System.currentTimeMillis()
        if (now - (last[event] ?: 0) < 10 * 60_000) return
        val rule = app.settings.settings.value.triggers.firstOrNull { it.enabled && it.event == event && it.routine.isNotBlank() } ?: return
        if (app.session.running.value) return
        last[event] = now
        app.session.runScheduled("Gatilho: ${LABELS[event] ?: event}", rule.routine, kind = "gatilho")
    }

    companion object {
        val LABELS = mapOf("charging" to "começou a carregar", "headset" to "fone conectado", "wifi" to "Wi-Fi conectado")

        private val HEADSET_TYPES = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
        )

        fun isHeadset(d: AudioDeviceInfo) = d.isSink && d.type in HEADSET_TYPES
    }
}
