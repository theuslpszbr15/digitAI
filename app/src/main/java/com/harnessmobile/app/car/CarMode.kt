package com.harnessmobile.app.car

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import com.harnessmobile.app.HarnessApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Modo carro: while on, notifications from the apps the user allowed are queued for [CarActivity] to read aloud.
 * Replies go through the notification's own reply action (RemoteInput), only after a spoken "sim".
 */
object CarMode {
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active
    private val _queue = MutableStateFlow<List<CarMessage>>(emptyList())
    val queue: StateFlow<List<CarMessage>> = _queue
    private val replies = mutableMapOf<String, Pair<PendingIntent, RemoteInput>>()

    fun setActive(on: Boolean) {
        _active.value = on
        if (!on) { _queue.value = emptyList(); synchronized(replies) { replies.clear() } }
    }

    fun take(): CarMessage? = _queue.value.firstOrNull()?.also { m -> _queue.value = _queue.value.drop(1) }

    /** Called by the notification listener for every new notification. */
    fun onNotification(context: Context, sbn: StatusBarNotification, label: String, title: String, text: String) {
        if (!_active.value) return
        val allowed = (context.applicationContext as HarnessApp).settings.settings.value.carApps
        if (allowed.none { it.equals(sbn.packageName, true) }) return
        val reply = sbn.notification.actions?.firstNotNullOfOrNull { a ->
            a.remoteInputs?.firstOrNull { it.allowFreeFormInput }?.let { a.actionIntent to it }
        }
        val m = CarMessage(sbn.key, label, title.ifBlank { label }, com.harnessmobile.app.tools.SensitiveData.mask(text), reply != null)
        synchronized(replies) { if (reply != null) replies[sbn.key] = reply }
        // The same conversation updating replaces its earlier message instead of piling up.
        _queue.value = (_queue.value.filterNot { it.key == m.key } + m).takeLast(20)
    }

    /** Sends [text] through the notification's reply action; false when the app no longer offers one. */
    fun send(context: Context, key: String, text: String): Boolean {
        val (pi, input) = synchronized(replies) { replies.remove(key) } ?: return false
        val intent = Intent()
        RemoteInput.addResultsToIntent(arrayOf(input), intent, Bundle().apply { putCharSequence(input.resultKey, text) })
        return runCatching { pi.send(context, 0, intent); true }.getOrDefault(false)
    }
}
