package com.harnessmobile.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.harnessmobile.app.BuildConfig
import com.harnessmobile.app.HarnessApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class UpdateState(
    /** idle | checking | uptodate | available | downloading | installing | error */
    val status: String = "idle",
    val info: UpdateInfo? = null,
    val progress: Int = 0,
    val message: String? = null,
    val lastCheckAt: Long = 0,
)

/**
 * Updates Digit from its own GitHub releases: finds a newer signed APK, downloads it, checks the SHA-256 GitHub publishes
 * for the asset, and hands it to Android's installer. Android itself refuses an APK signed with a different key,
 * so only builds from the same keystore can replace the installed app.
 */
class Updater(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val http = com.harnessmobile.app.net.CleartextGuard.install(OkHttpClient.Builder()).connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val prefs = context.getSharedPreferences("updater", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(UpdateState(lastCheckAt = prefs.getLong("lastCheckAt", 0)))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission() {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Looks at most every [minIntervalMs] (30 min) when the app comes to the front; the button always checks. */
    fun checkIfStale(minIntervalMs: Long = 30 * 60_000L) {
        if (System.currentTimeMillis() - _state.value.lastCheckAt < minIntervalMs) return
        check(silent = true)
    }

    fun check(silent: Boolean = false) {
        scope.launch {
            mutex.withLock {
                val busy = _state.value.status
                if (busy == "downloading" || busy == "installing") return@withLock
                if (!silent) _state.update { it.copy(status = "checking", message = null) }
                try {
                    val info = withContext(Dispatchers.IO) { latest() }
                    val now = System.currentTimeMillis()
                    prefs.edit().putLong("lastCheckAt", now).apply()
                    _state.value = if (info != null && UpdateRules.isNewer(info.version, BuildConfig.VERSION_NAME)) {
                        UpdateState("available", info, lastCheckAt = now)
                    } else {
                        UpdateState("uptodate", lastCheckAt = now)
                    }
                } catch (e: Exception) {
                    if (!silent) _state.update { it.copy(status = "error", message = "Não consegui verificar: ${e.message}") }
                }
            }
        }
    }

    private fun latest(): UpdateInfo? {
        val request = Request.Builder().url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json").build()
        http.newCall(request).execute().use { res ->
            if (res.code == 404) return null
            if (!res.isSuccessful) throw IOException("GitHub respondeu ${res.code}")
            val obj = Json.parseToJsonElement(res.body!!.string()).jsonObject
            return UpdateRules.parseRelease(obj)
        }
    }

    fun install() {
        val info = _state.value.info ?: return
        if (!canInstall()) {
            _state.update { it.copy(status = "error", message = "Permita \"Instalar apps desconhecidos\" para o Digit e toque em Atualizar de novo.") }
            openInstallPermission()
            return
        }
        scope.launch {
            mutex.withLock {
                try {
                    _state.update { it.copy(status = "downloading", progress = 0, message = null) }
                    val file = download(info)
                    _state.update { it.copy(status = "installing", progress = 100, message = "Confirme a instalação na tela do Android") }
                    commit(file)
                } catch (e: Exception) {
                    _state.update { it.copy(status = "error", message = e.message ?: e.toString()) }
                }
            }
        }
    }

    private fun download(info: UpdateInfo): File {
        if (!UpdateRules.isTrustedUrl(info.url)) throw IOException("Endereço de download não confiável")
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "digit-${info.version}.apk")
        http.newCall(Request.Builder().url(info.url).build()).execute().use { res ->
            if (!res.isSuccessful) throw IOException("Download falhou: HTTP ${res.code}")
            val total = res.body!!.contentLength().takeIf { it > 0 } ?: info.sizeBytes
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                val input = res.body!!.byteStream()
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    digest.update(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt().coerceIn(0, 99)
                        if (pct != _state.value.progress) _state.update { it.copy(progress = pct) }
                    }
                }
            }
            val got = digest.digest().joinToString("") { "%02x".format(it) }
            if (info.sha256 != null && got != info.sha256) {
                file.delete()
                throw IOException("O arquivo baixado não confere com o hash publicado")
            }
        }
        return file
    }

    private fun commit(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setSize(file.length())
            // After the first confirmation Android 12+ can update an app silently when the same installer did it before.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            file.inputStream().use { input -> session.openWrite("digit.apk", 0, file.length()).use { out -> input.copyTo(out); session.fsync(out) } }
            val pending = PendingIntent.getBroadcast(
                context, id, Intent(context, InstallResultReceiver::class.java).setAction(InstallResultReceiver.ACTION),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            session.commit(pending.intentSender)
        }
    }

    internal fun onInstallResult(status: Int, message: String?) {
        when (status) {
            PackageInstaller.STATUS_SUCCESS -> _state.value = UpdateState("uptodate", lastCheckAt = System.currentTimeMillis())
            PackageInstaller.STATUS_PENDING_USER_ACTION -> Unit
            else -> _state.update {
                it.copy(
                    status = "error",
                    message = (message ?: "Instalação recusada") +
                        if (status == PackageInstaller.STATUS_FAILURE_CONFLICT || message?.contains("INCOMPATIBLE", true) == true) {
                            ". A versão instalada foi assinada com outra chave: desinstale uma vez e instale a nova."
                        } else "",
                )
            }
        }
    }
}

/** Receives the installer's answer, and opens Android's confirmation screen when it asks for one. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { runCatching { context.startActivity(it) } }
        }
        (context.applicationContext as HarnessApp).updater.onInstallResult(status, message)
    }

    companion object {
        const val ACTION = "com.harnessmobile.app.INSTALL_RESULT"
    }
}
