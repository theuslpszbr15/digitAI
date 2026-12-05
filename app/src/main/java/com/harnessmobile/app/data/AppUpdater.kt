package com.harnessmobile.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.harnessmobile.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A GitHub release that carries the app's APK. */
data class AppRelease(val tag: String, val version: String, val notes: String, val apkUrl: String, val size: Long, val sha256: String)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    /** [percent] is -1 while the size is unknown. */
    data class Downloading(val release: AppRelease, val percent: Int) : UpdateState
    data class Ready(val release: AppRelease) : UpdateState
    data class Error(val message: String) : UpdateState
}

/** Pure parsing and version maths, unit-tested off the phone. */
object AppReleases {
    const val REPOSITORY = "theuslpszbr15/digitAI"
    const val RELEASES_URL = "https://api.github.com/repos/$REPOSITORY/releases?per_page=15"

    private val json = Json { ignoreUnknownKeys = true }

    /** "v0.3.0-teste" → [0, 3, 0]; anything without digits is null. */
    fun versionOf(tag: String): List<Int>? =
        Regex("""\d+(\.\d+)*""").find(tag)?.value?.split('.')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.isNotEmpty() }

    fun isNewer(candidate: String, installed: String): Boolean {
        val a = versionOf(candidate) ?: return false
        val b = versionOf(installed) ?: return true
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /**
     * The newest published release (test builds included) with an APK and a sha256 digest.
     * Releases without a digest are skipped: nothing unchecked is ever installed.
     */
    fun newest(body: String): AppRelease? {
        val list = runCatching { json.parseToJsonElement(body) as? JsonArray }.getOrNull() ?: return null
        return list.mapNotNull { element ->
            val release = element as? JsonObject ?: return@mapNotNull null
            if (release.bool("draft") == true) return@mapNotNull null
            val tag = release.str("tag_name") ?: return@mapNotNull null
            val version = versionOf(tag)?.joinToString(".") ?: return@mapNotNull null
            val asset = (release["assets"] as? JsonArray).orEmpty().map { it.jsonObject }
                .firstOrNull { it.str("name")?.endsWith(".apk", ignoreCase = true) == true } ?: return@mapNotNull null
            val digest = asset.str("digest").orEmpty()
            val url = asset.str("browser_download_url").orEmpty()
            if (!digest.startsWith("sha256:") || digest.length != 7 + 64 || !url.startsWith("https://")) return@mapNotNull null
            AppRelease(tag, version, release.str("body").orEmpty(), url, (asset["size"] as? JsonPrimitive)?.longOrNull ?: 0, digest.substring(7).lowercase())
        }.reduceOrNull { best, next -> if (isNewer(next.version, best.version)) next else best }
    }

    fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
}

/**
 * In-app updates from GitHub releases (as in the Dynamic Island app): checks, downloads, verifies sha256,
 * package and signing key, then hands the APK to Android's installer. Conversations are kept.
 */
class AppUpdater(private val context: Context) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    @Volatile private var busy = false

    private val file get() = File(File(context.cacheDir, "update"), "Digit.apk")

    /** Quiet check on start, at most every few hours; failures stay silent. */
    fun checkInBackground() {
        val last = prefs.getLong("lastCheck", 0)
        if (System.currentTimeMillis() - last < 3 * 60 * 60 * 1000) return
        check(quiet = true)
    }

    fun check(quiet: Boolean = false) {
        if (busy) return
        busy = true
        if (!quiet) _state.value = UpdateState.Checking
        scope.launch {
            try {
                val release = fetchNewest()
                prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply()
                _state.value = when {
                    release == null -> if (quiet) _state.value else UpdateState.Error("Não encontrei nenhuma versão publicada.")
                    AppReleases.isNewer(release.version, BuildConfig.VERSION_NAME) -> UpdateState.Available(release)
                    else -> if (quiet) UpdateState.Idle else UpdateState.UpToDate
                }
            } catch (e: Exception) {
                if (!quiet) _state.value = UpdateState.Error(message(e))
            } finally {
                busy = false
            }
        }
    }

    fun download() {
        val release = (_state.value as? UpdateState.Available)?.release ?: return
        if (busy) return
        busy = true
        scope.launch {
            try {
                _state.value = fetch(release)
            } catch (e: Exception) {
                file.delete()
                _state.value = UpdateState.Error(message(e))
            } finally {
                busy = false
            }
        }
    }

    /** Opens Android's installer; without "install unknown apps" for Digit, opens that switch first. */
    fun install(): Boolean {
        if (_state.value !is UpdateState.Ready || !file.exists()) return false
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return true
    }

    private fun fetchNewest(): AppRelease? {
        val request = Request.Builder().url(AppReleases.RELEASES_URL)
            .header("Accept", "application/vnd.github+json").header("User-Agent", "Digit-Android").build()
        val body = http.newCall(request).execute().use { r ->
            if (r.code in listOf(401, 403, 404)) throw IOException("O GitHub não mostrou as versões (HTTP ${r.code}). Tente mais tarde.")
            if (!r.isSuccessful) throw IOException("O GitHub respondeu HTTP ${r.code}.")
            r.body?.string().orEmpty()
        }
        return AppReleases.newest(body)
    }

    private fun fetch(release: AppRelease): UpdateState {
        file.parentFile?.mkdirs()
        file.delete()
        val sum = MessageDigest.getInstance("SHA-256")
        _state.value = UpdateState.Downloading(release, -1)
        http.newCall(Request.Builder().url(release.apkUrl).header("User-Agent", "Digit-Android").build()).execute().use { r ->
            if (!r.isSuccessful) return UpdateState.Error("O download falhou (HTTP ${r.code}).")
            val total = r.body?.contentLength()?.takeIf { it > 0 } ?: release.size
            var done = 0L
            var shown = -1
            r.body!!.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        sum.update(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1
                        if (pct != shown) { shown = pct; _state.value = UpdateState.Downloading(release, pct) }
                    }
                }
            }
        }
        if (AppReleases.hex(sum.digest()) != release.sha256) {
            file.delete()
            return UpdateState.Error("O arquivo baixado não bate com a verificação da versão. Não instalei; tente de novo.")
        }
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val info = pm.getPackageArchiveInfo(file.path, flags)
        if (info == null || info.packageName != context.packageName) {
            file.delete()
            return UpdateState.Error("O arquivo baixado não é o Digit.")
        }
        val mine = pm.getPackageInfo(context.packageName, flags).signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()
        val theirs = info.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()
        if (mine != theirs) {
            file.delete()
            return UpdateState.Error(
                "A versão nova foi assinada com outra chave, então o Android não deixa instalar por cima. " +
                    "Desinstale o Digit e instale o novo pelo GitHub (as conversas só do aparelho se perdem; com a Conta, voltam ao entrar).",
            )
        }
        return UpdateState.Ready(release)
    }

    private fun message(e: Exception) = when (e) {
        is IOException -> e.message?.takeIf { it.startsWith("O GitHub") } ?: "Sem internet ou o GitHub não respondeu. Tente de novo."
        else -> "Não consegui atualizar: ${e.message ?: e.javaClass.simpleName}"
    }
}
