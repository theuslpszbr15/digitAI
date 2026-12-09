package com.harnessmobile.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.harnessmobile.app.BuildConfig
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
import java.io.IOException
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
 * Updates Digit from its own GitHub releases: finds a newer signed APK and opens it in the browser, so Android's own installer handles it. Android itself refuses an APK signed with a different key,
 * so only builds from the same keystore can replace the installed app.
 */
class Updater(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val http = com.harnessmobile.app.net.CleartextGuard.install(OkHttpClient.Builder()).connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val prefs = context.getSharedPreferences("updater", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(UpdateState(lastCheckAt = prefs.getLong("lastCheckAt", 0)))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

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

    /**
     * Opens the release APK in the browser: Android's own download and installer take it from there. Digit does not
     * hold REQUEST_INSTALL_PACKAGES: an app with Accessibility that installs APKs by itself looks like a banking
     * trojan to Play Protect and to banks, so installing stays a decision the user makes outside the app.
     */
    fun install() {
        val info = _state.value.info ?: return
        if (!UpdateRules.isTrustedUrl(info.url)) {
            _state.update { it.copy(status = "error", message = "Endereço de download não confiável") }
            return
        }
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onSuccess {
            _state.update { it.copy(status = "available", message = "Baixando pelo navegador. Ao terminar, abra o arquivo e toque em Atualizar.") }
        }.onFailure { e ->
            _state.update { it.copy(status = "error", message = "Nenhum navegador abriu o link: ${e.message}") }
        }
    }
}
