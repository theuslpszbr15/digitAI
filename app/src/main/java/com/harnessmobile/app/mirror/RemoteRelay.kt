package com.harnessmobile.app.mirror

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

/**
 * "Fora de casa": the phone's end of the cloud relay (cloud/src/relay.js). Keeps one WebSocket to the account's relay
 * and reconnects with a growing pause. A browser only gets frames after [onHello] led to Permitir on the phone.
 */
class RemoteRelay(
    private val cloudUrl: String,
    private val token: String,
    private val onHello: (id: String, where: String) -> Unit,
    private val onBye: (id: String) -> Unit,
    private val onInput: (JsonObject) -> String,
    private val onAsk: (String) -> String,
    private val onConnected: (Boolean) -> Unit,
) {
    @Volatile var viewers = 0; private set
    @Volatile var connected = false; private set
    @Volatile private var ws: WebSocket? = null
    @Volatile private var stopped = false
    private var failures = 0
    private val timer = java.util.Timer("digit-relay", true)

    fun start() { stopped = false; open() }

    fun stop() {
        stopped = true
        runCatching { ws?.send("""{"t":"stopall"}""") }
        runCatching { ws?.close(1000, "parou") }
        ws = null; connected = false; viewers = 0
        timer.cancel()
    }

    fun decide(id: String, allow: Boolean) { ws?.send(buildJsonObject { put("t", "decide"); put("id", id); put("allow", allow) }.toString()) }
    fun sendFrame(jpeg: ByteArray) { if (viewers > 0) ws?.send(jpeg.toByteString()) }
    fun sendState(json: String) { if (viewers > 0) ws?.send("""{"t":"state",""" + json.trimStart('{')) }

    private fun open() {
        if (stopped) return
        val url = relayUrl(cloudUrl) ?: return onConnected(false)
        ws = client.newWebSocket(Request.Builder().url(url).header("Authorization", "Bearer $token").build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { failures = 0; connected = true; onConnected(true) }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val m = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                fun s(k: String) = (m[k] as? JsonPrimitive)?.contentOrNull
                when (s("t")) {
                    "hello" -> if (s("approved") != "true") onHello(s("id") ?: return, "pela internet" + (s("ip")?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""))
                    "bye" -> s("id")?.let(onBye)
                    "viewers" -> viewers = (m["n"] as? JsonPrimitive)?.intOrNull ?: 0
                    "input" -> (m["input"] as? JsonObject)?.let { webSocket.send(buildJsonObject { put("t", "result"); put("text", runCatching { onInput(it) }.getOrElse { e -> "erro: ${e.message}" }) }.toString()) }
                    "ask" -> s("text")?.takeIf { it.isNotBlank() }?.let { webSocket.send(buildJsonObject { put("t", "result"); put("text", onAsk(it.take(4_000))) }.toString()) }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket, code == 4000)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // 401: the cloud session is gone; trying again would not help.
                if (response?.code == 401) { stopped = true; connected = false; onConnected(false); return }
                lost(webSocket, false)
            }
        })
    }

    private fun lost(socket: WebSocket, replaced: Boolean) {
        if (socket !== ws) return
        connected = false; viewers = 0; onConnected(false)
        if (stopped || replaced) return
        failures++
        val wait = minOf(60_000L, 2_000L * failures * failures)
        runCatching { timer.schedule(object : java.util.TimerTask() { override fun run() = open() }, wait) }
    }

    companion object {
        private val client by lazy { OkHttpClient.Builder().pingInterval(25, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build() }

        /** https://… → wss://…/v1/relay/phone; only HTTPS servers (the relay carries the screen). */
        fun relayUrl(cloudUrl: String): String? {
            val base = cloudUrl.trim().trimEnd('/')
            return if (base.startsWith("https://")) "wss://" + base.removePrefix("https://") + "/v1/relay/phone" else null
        }

        fun pageUrl(cloudUrl: String) = cloudUrl.trim().trimEnd('/') + "/pc"
    }
}
