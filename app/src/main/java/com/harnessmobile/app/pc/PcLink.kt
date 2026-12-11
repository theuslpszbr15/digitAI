package com.harnessmobile.app.pc

import com.harnessmobile.app.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** A frame of the PC screen: JPEG bytes and the real screen size it stands for. */
class PcFrame(val jpeg: ByteArray, val width: Int, val height: Int)

class PcException(message: String) : Exception(message)

/**
 * Talks to Digit PC (pc/DigitPC.ps1) on a computer of the local network. The address and the computer's name live in
 * the settings; the token from pairing lives in the encrypted store and is never synced.
 */
class PcLink(private val settings: SettingsRepository, private val http: OkHttpClient = defaultClient) {
    val host: String? get() = settings.settings.value.pcHost.takeIf { it.isNotBlank() }
    val name: String get() = settings.settings.value.pcName
    private val token: String? get() = settings.secure.get(TOKEN_KEY)
    val paired: Boolean get() = host != null && token != null && settings.settings.value.pcPairedAt > 0

    enum class Pairing { APPROVED, WRONG_CODE, LOCKED, DENIED }

    /** Asks the PC to let this phone in: right code, then a person says Sim on the PC (up to 90 s). */
    suspend fun pair(address: String, code: String, device: String): Pairing = withContext(Dispatchers.IO) {
        val base = normalize(address) ?: throw PcException("Endereço inválido. Use o que aparece na janela do Digit PC, ex.: 192.168.0.10:8766")
        val body = buildJsonObject { put("code", code.trim()); put("device", device) }.toString()
        val res = runCatching {
            http.newBuilder().readTimeout(95, TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url("$base/pair").post(body.toRequestBody(JSON)).build()).execute()
        }.getOrElse { throw PcException("Não achei o Digit PC em ${base.removePrefix("http://")}. Confira se a janela está aberta e se o celular está no mesmo Wi-Fi") }
        val obj = res.use { r -> runCatching { Json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject }.getOrNull() } ?: throw PcException("Resposta estranha do PC")
        when ((obj["state"] as? JsonPrimitive)?.contentOrNull) {
            "approved" -> {
                settings.secure.put(TOKEN_KEY, (obj["token"] as JsonPrimitive).content)
                val pcName = (obj["name"] as? JsonPrimitive)?.contentOrNull ?: base.removePrefix("http://")
                settings.update { it.copy(pcHost = base, pcName = pcName, pcPairedAt = System.currentTimeMillis()) }
                Pairing.APPROVED
            }
            "wrong_code" -> Pairing.WRONG_CODE
            "locked" -> Pairing.LOCKED
            else -> Pairing.DENIED
        }
    }

    /** The screen now, or null while Windows hides it (lock screen, admin prompt). */
    suspend fun frame(): PcFrame? = withContext(Dispatchers.IO) {
        val (base, t) = auth()
        val res = runCatching { http.newCall(Request.Builder().url("$base/frame.jpg").header("X-Digit-Token", t).build()).execute() }
            .getOrElse { throw PcException("O PC não respondeu. A janela do Digit PC ainda está aberta?") }
        res.use { r ->
            if (r.code == 401) { forget(); throw PcException("O PC cortou o acesso. Conecte de novo") }
            if (r.code == 204) return@withContext null
            if (!r.isSuccessful) throw PcException("O PC respondeu ${r.code}")
            PcFrame(r.body!!.bytes(), r.header("X-Screen-Width")?.toIntOrNull() ?: 0, r.header("X-Screen-Height")?.toIntOrNull() ?: 0)
        }
    }

    /** One action, coordinates as fractions of the screen (0..1). Returns the PC's answer ("ok" or an error). */
    suspend fun input(action: JsonObject): String = withContext(Dispatchers.IO) {
        val (base, t) = auth()
        val res = runCatching {
            http.newCall(Request.Builder().url("$base/input").header("X-Digit-Token", t).post(action.toString().toRequestBody(JSON)).build()).execute()
        }.getOrElse { throw PcException("O PC não respondeu. A janela do Digit PC ainda está aberta?") }
        res.use { r ->
            if (r.code == 401) { forget(); throw PcException("O PC cortou o acesso. Conecte de novo") }
            runCatching { (Json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject["result"] as? JsonPrimitive)?.contentOrNull }.getOrNull() ?: "ok"
        }
    }

    suspend fun disconnect() {
        val b = host; val t = token
        forget()
        if (b != null && t != null) withContext(Dispatchers.IO) {
            runCatching { http.newCall(Request.Builder().url("$b/bye").header("X-Digit-Token", t).post(ByteArray(0).toRequestBody(JSON)).build()).execute().close() }
        }
    }

    private fun forget() {
        settings.secure.put(TOKEN_KEY, null)
        if (settings.settings.value.pcPairedAt != 0L) settings.update { it.copy(pcPairedAt = 0) }
    }

    private fun auth(): Pair<String, String> {
        val b = host ?: throw PcException("Nenhum PC conectado. Abra Configurações › Controlar o PC")
        val t = token ?: throw PcException("Nenhum PC conectado. Abra Configurações › Controlar o PC")
        return b to t
    }

    companion object {
        const val PORT = 8766
        const val DOWNLOAD = "https://github.com/theuslpszbr15/digitAI/releases/latest/download/DigitPC.zip"
        private const val TOKEN_KEY = "pc:token"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val defaultClient by lazy {
            com.harnessmobile.app.net.CleartextGuard.install(OkHttpClient.Builder()).connectTimeout(5, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
        }

        /** "192.168.0.10", "192.168.0.10:8766" or "http://…" → "http://192.168.0.10:8766"; only local-network addresses. */
        fun normalize(address: String): String? {
            val a = address.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
            val m = Regex("""^(\d{1,3}(?:\.\d{1,3}){3})(?::(\d{1,5}))?$""").matchEntire(a) ?: return null
            val ip = m.groupValues[1]
            val parts = ip.split('.').map { it.toInt() }
            if (parts.any { it > 255 }) return null
            val local = parts[0] == 10 || (parts[0] == 172 && parts[1] in 16..31) || (parts[0] == 192 && parts[1] == 168)
            if (!local) return null
            val port = m.groupValues[2].toIntOrNull() ?: PORT
            if (port !in 1..65535) return null
            return "http://$ip:$port"
        }

        /** Pixel coordinates on an image of [imageW]x[imageH] → fractions of the screen. */
        fun fraction(x: Int, y: Int, imageW: Int, imageH: Int): Pair<Double, Double> =
            (x.toDouble() / maxOf(1, imageW - 1)).coerceIn(0.0, 1.0) to (y.toDouble() / maxOf(1, imageH - 1)).coerceIn(0.0, 1.0)
    }
}
