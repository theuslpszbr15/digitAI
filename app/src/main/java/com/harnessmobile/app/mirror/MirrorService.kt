package com.harnessmobile.app.mirror

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.R
import com.harnessmobile.app.agent.AgentService
import com.harnessmobile.app.agent.SensitiveApps
import com.harnessmobile.app.agent.UiItem
import com.harnessmobile.app.device.HarnessAccessibilityService
import com.harnessmobile.app.tools.SensitiveData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.ByteArrayOutputStream

/**
 * Tela espelhada no PC. Started only from the app (the user taps Espelhar and confirms); shows the address and code in
 * a notification, asks on the phone before each computer gets in, streams frames only while someone is watching,
 * and hides the screen whenever a bank or sensitive app is in front.
 */
class MirrorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var auth: MirrorAuth
    private var server: MirrorServer? = null
    @Volatile private var lastFrame: ByteArray? = null
    @Volatile private var hiddenReason: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        if (server != null) return START_NOT_STICKY
        AgentService.createChannels(this)
        auth = MirrorAuth()
        val notification = baseNotification("Iniciando…")
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(NOTIF, notification)
        val app = application as HarnessApp
        val s = MirrorServer(
            auth = auth,
            page = { resources.openRawResource(R.raw.mirror).use { it.readBytes() } },
            frame = { lastFrame },
            state = { stateJson(app) },
            input = { handleInput(it) },
            onPairRequest = { id, ip -> askOnPhone(id, ip) },
            ask = { text -> askAgent(app, text) },
            files = { outbox(app).listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.lastModified() }.take(200).map { it.name to it.length() } },
            openFile = { name -> java.io.File(outbox(app), name).takeIf { it.parentFile == outbox(app) } },
            receive = { name, data, size -> receiveFile(app, name, data, size) },
        )
        val address = try { s.start() } catch (e: Exception) {
            _status.value = Status(error = e.message ?: "Não consegui abrir a porta")
            stopSelf(); return START_NOT_STICKY
        }
        server = s
        current = this
        _status.value = Status(running = true, address = address, code = auth.code)
        notifyStatus()
        scope.launch { frames() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        server?.stop(); server = null
        scope.cancel()
        if (current === this) current = null
        _status.value = Status()
        getSystemService(NotificationManager::class.java).cancel(NOTIF_PAIR)
        super.onDestroy()
    }

    /** Captures only while a paired computer is watching, about 2–3 frames a second. */
    private suspend fun frames() {
        while (scope.isActive) {
            if (auth.clients().isEmpty()) { delay(500); continue }
            val service = HarnessAccessibilityService.instance
            if (service == null) { hiddenReason = "Acessibilidade do Digit desligada no celular"; lastFrame = null; delay(1_000); continue }
            val pkg = service.foregroundPackage()
            if (SensitiveApps.isBank(pkg) || SensitiveApps.isSensitive(pkg)) {
                hiddenReason = "App sensível na frente: a tela fica escondida no PC"; lastFrame = null; delay(700); continue
            }
            hiddenReason = null
            runCatching {
                val bmp = service.captureMasked(hideBubble = false)
                val scale = minOf(1f, 720f / maxOf(bmp.width, bmp.height))
                val small = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
                lastFrame = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 60, it) }.toByteArray()
            }
            delay(350)
        }
    }

    private fun stateJson(app: HarnessApp): String {
        val session = app.session
        val service = HarnessAccessibilityService.instance
        val (w, h) = service?.screenSize() ?: (0 to 0)
        return buildJsonObject {
            put("running", session.running.value)
            put("status", session.status.value)
            put("intent", session.intent.value)
            put("hidden", hiddenReason)
            put("width", w); put("height", h)
            putJsonArray("items") {
                session.items.value.takeLast(60).forEach { item ->
                    when (item) {
                        is UiItem.User -> addJsonObject { put("kind", "user"); put("text", item.text.take(400)) }
                        is UiItem.Assistant -> addJsonObject { put("kind", "assistant"); put("text", item.text.take(800)) }
                        is UiItem.Info -> addJsonObject { put("kind", "info"); put("text", item.text.take(300)); put("error", item.isError) }
                        is UiItem.Tool -> addJsonObject {
                            put("kind", "tool"); put("name", item.name); put("args", SensitiveData.mask(item.args).take(200))
                            put("output", item.output?.let { SensitiveData.mask(it).take(300) }); put("error", item.isError); put("done", item.output != null)
                        }
                        else -> Unit
                    }
                }
            }
        }.toString()
    }

    /** Touches from the PC, in fractions of the screen (0..1) so they work at any window size. */
    private fun handleInput(o: JsonObject): String {
        val service = HarnessAccessibilityService.instance ?: return "Acessibilidade do Digit desligada"
        if (hiddenReason != null) return "Tela escondida: app sensível na frente"
        fun d(k: String) = (o[k] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        val (w, h) = service.screenSize()
        return runBlocking {
            when ((o["type"] as? JsonPrimitive)?.contentOrNull) {
                "tap" -> { service.tap((d("x") * w).toInt(), (d("y") * h).toInt(), if ((o["long"] as? JsonPrimitive)?.contentOrNull == "true") 700 else 60); "ok" }
                "swipe" -> { service.swipe((d("x1") * w).toInt(), (d("y1") * h).toInt(), (d("x2") * w).toInt(), (d("y2") * h).toInt(), 300); "ok" }
                "key" -> {
                    val action = when ((o["key"] as? JsonPrimitive)?.contentOrNull) {
                        "back" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
                        "home" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME
                        "recents" -> android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS
                        else -> return@runBlocking "tecla desconhecida"
                    }
                    service.performGlobalAction(action); "ok"
                }
                "text" -> service.typeText((o["text"] as? JsonPrimitive)?.contentOrNull.orEmpty().take(2_000), null, append = true)
                "stop" -> { (application as HarnessApp).session.stop(); "ok" }
                else -> "comando desconhecido"
            }
        }
    }

    /** A request typed on the computer: a new task, or a correction when the agent is already working. */
    private fun askAgent(app: HarnessApp, text: String): String {
        val running = app.session.running.value
        android.os.Handler(mainLooper).post { app.session.send(text) }
        return if (running) "Correção enviada para a tarefa em andamento" else "Pedido enviado ao agente"
    }

    /**
     * A file from the computer goes to Downloads/Digit (visible in the Files app). Files up to 20 MB are also copied
     * into the agent's workspace (do-pc/), so "usa o arquivo que eu mandei" works. A transfer that stops halfway is thrown away.
     */
    private fun receiveFile(app: HarnessApp, name: String, data: java.io.InputStream, size: Long): String {
        val tmp = java.io.File(cacheDir, "pc-upload-${System.nanoTime()}")
        try {
            val copied = tmp.outputStream().use { data.copyTo(it) }
            if (copied != size) return "Transferência interrompida; nada foi salvo"
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/Digit")
                put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val resolver = contentResolver
            val uri = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return "Não consegui criar o arquivo em Downloads"
            runCatching {
                resolver.openOutputStream(uri)!!.use { out -> tmp.inputStream().use { it.copyTo(out) } }
                resolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }.onFailure { resolver.delete(uri, null, null); throw it }
            if (size <= 20L * 1024 * 1024) runCatching {
                val dir = java.io.File(app.session.workspace, "do-pc").apply { mkdirs() }
                tmp.copyTo(java.io.File(dir, name), overwrite = true)
            }
            AgentService.postMessage(this, "Arquivo do computador", "$name está em Downloads/Digit")
            return "Salvo no celular em Downloads/Digit/$name"
        } finally {
            tmp.delete()
        }
    }
    private fun askOnPhone(id: String, ip: String) {
        fun action(allow: Boolean, rc: Int) = PendingIntent.getBroadcast(
            this, rc, Intent(this, MirrorReceiver::class.java).setAction(if (allow) ACTION_ALLOW else ACTION_DENY).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = Notification.Builder(this, AgentService.CHANNEL_APPROVAL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Mostrar a tela para o computador $ip?")
            .setContentText("Ele vai ver a tela e poder tocar nela pelo navegador")
            .setCategory(Notification.CATEGORY_CALL)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Permitir", action(true, 41)).build())
            .addAction(Notification.Action.Builder(null, "Negar", action(false, 42)).build())
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIF_PAIR, n)
        _status.value = _status.value.copy(pendingIp = ip, pendingId = id)
    }

    fun decide(id: String, allow: Boolean) {
        auth.decide(id, allow)
        getSystemService(NotificationManager::class.java).cancel(NOTIF_PAIR)
        _status.value = _status.value.copy(pendingIp = null, pendingId = null, clients = if (allow) (_status.value.clients + (auth.pendingIp(id) ?: "")).filter { it.isNotEmpty() }.distinct() else _status.value.clients)
        notifyStatus()
    }

    private fun notifyStatus() {
        val st = _status.value
        getSystemService(NotificationManager::class.java).notify(NOTIF, baseNotification(
            "${st.address} · código ${st.code}" + if (st.clients.isNotEmpty()) " · vendo: ${st.clients.joinToString()}" else "",
        ))
    }

    private fun baseNotification(text: String): Notification {
        val stop = PendingIntent.getService(this, 40, Intent(this, MirrorService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, AgentService.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Tela espelhada no PC")
            .setContentText(text)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Parar", stop).build())
            .build()
    }

    data class Status(
        val running: Boolean = false, val address: String? = null, val code: String? = null, val clients: List<String> = emptyList(),
        val pendingIp: String? = null, val pendingId: String? = null, val error: String? = null,
    )

    companion object {
        const val NOTIF = 60
        const val NOTIF_PAIR = 61
        const val ACTION_STOP = "com.harnessmobile.app.MIRROR_STOP"
        const val ACTION_ALLOW = "com.harnessmobile.app.MIRROR_ALLOW"
        const val ACTION_DENY = "com.harnessmobile.app.MIRROR_DENY"
        const val EXTRA_ID = "id"
        @Volatile var current: MirrorService? = null; private set
        private val _status = MutableStateFlow(Status())
        val status: StateFlow<Status> = _status

        fun start(context: Context) { context.startForegroundService(Intent(context, MirrorService::class.java)) }
        fun stop(context: Context) { context.stopService(Intent(context, MirrorService::class.java)) }

        /** Files the phone offers to the computer: workspace/para-o-pc (the app's "Mandar para o PC" and the agent both write here). */
        fun outbox(app: HarnessApp) = java.io.File(app.session.workspace, "para-o-pc").apply { mkdirs() }
    }
}

class MirrorReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(MirrorService.EXTRA_ID) ?: return
        MirrorService.current?.decide(id, intent.action == MirrorService.ACTION_ALLOW)
    }
}
