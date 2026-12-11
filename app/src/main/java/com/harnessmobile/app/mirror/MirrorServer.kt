package com.harnessmobile.app.mirror

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * Tiny HTTP server for "Tela espelhada no PC". Listens only on the phone's local-network address and drops any
 * connection from outside the local network. Every route except the page and pairing needs a token from [MirrorAuth].
 */
class MirrorServer(
    private val auth: MirrorAuth,
    private val page: () -> ByteArray,
    private val frame: () -> ByteArray?,
    private val state: () -> String,
    private val input: (JsonObject) -> String,
    private val onPairRequest: (id: String, ip: String) -> Unit,
    /** A request typed on the computer for the agent. */
    private val ask: (String) -> String = { "indisponível" },
    /** Files the phone offers to the computer (name, bytes). */
    private val files: () -> List<Pair<String, Long>> = { emptyList() },
    private val openFile: (String) -> java.io.File? = { null },
    /** A file sent by the computer: name, its bytes and their length; returns where it went. */
    private val receive: (String, java.io.InputStream, Long) -> String = { _, _, _ -> "indisponível" },
) {
    private var server: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(6)
    @Volatile var address: String? = null; private set

    fun start(port: Int = PORT, bindTo: InetAddress? = null): String {
        val bind = bindTo ?: localAddress() ?: throw IllegalStateException("Conecte o celular a uma rede Wi-Fi para espelhar a tela")
        val s = ServerSocket(port, 20, bind)
        server = s
        address = "http://${bind.hostAddress}:$port"
        Thread({
            while (!s.isClosed) {
                val client = runCatching { s.accept() }.getOrNull() ?: break
                pool.execute { runCatching { handle(client) }; runCatching { client.close() } }
            }
        }, "digit-mirror").apply { isDaemon = true }.start()
        return address!!
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        auth.revokeAll()
        pool.shutdownNow()
    }

    private fun handle(socket: Socket) {
        socket.soTimeout = 15_000
        val ip = socket.inetAddress
        if (!MirrorAuth.isLocalNetwork(ip)) return // outside the local network: no answer at all
        val ipText = ip.hostAddress.orEmpty()
        val input = BufferedInputStream(socket.getInputStream())
        val head = readHead(input) ?: return
        val lines = head.split("\r\n")
        val (method, target) = lines.first().split(" ").let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "/") }
        val headers = lines.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { URLDecoder.decode(it[0], "UTF-8") to URLDecoder.decode(it[1], "UTF-8") } }.toMap()
        val token = headers["x-digit-token"] ?: query["t"]
        val out = socket.getOutputStream()
        // Uploads stream straight to storage and are never held in memory; everything else has a small JSON body.
        if (method == "POST" && path == "/upload") {
            if (!auth.allowed(token, ipText)) return json(out, """{"error":"pareie de novo"}""", 401)
            val size = headers["content-length"]?.toLongOrNull() ?: return json(out, """{"error":"tamanho ausente"}""", 400)
            if (size <= 0 || size > MAX_UPLOAD) return json(out, """{"error":"arquivo vazio ou maior que 500 MB"}""", 400)
            val name = safeName(query["name"].orEmpty()) ?: return json(out, """{"error":"nome inválido"}""", 400)
            socket.soTimeout = 120_000
            val where = runCatching { receive(name, LimitedInput(input, size), size) }.getOrElse { "erro: ${it.message}" }
            return json(out, buildJsonObject { put("result", where) }.toString())
        }
        val length = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 64_000) ?: 0
        val body = if (length > 0) ByteArray(length).also { buf -> var n = 0; while (n < length) { val r = input.read(buf, n, length - n); if (r < 0) break; n += r } }.decodeToString() else ""
        when {
            method == "GET" && path == "/" -> send(out, 200, "text/html; charset=utf-8", page())
            method == "POST" && path == "/pair" -> {
                val code = runCatching { (Json.parseToJsonElement(body).jsonObject["code"] as? JsonPrimitive)?.contentOrNull }.getOrNull().orEmpty()
                val (result, id) = auth.submitCode(ipText, code)
                if (result == MirrorAuth.Pairing.WAITING && id != null) onPairRequest(id, ipText)
                json(out, buildJsonObject { put("state", result.name.lowercase()); id?.let { put("id", it) } }.toString())
            }
            method == "GET" && path.startsWith("/pair/") -> {
                val (result, t) = auth.poll(path.removePrefix("/pair/"), ipText)
                json(out, buildJsonObject { put("state", result.name.lowercase()); t?.let { put("token", it) } }.toString())
            }
            !auth.allowed(token, ipText) -> json(out, """{"error":"pareie de novo"}""", 401)
            method == "GET" && path == "/frame.jpg" -> frame()?.let { send(out, 200, "image/jpeg", it) } ?: send(out, 204, "text/plain", ByteArray(0))
            method == "GET" && path == "/state" -> json(out, state())
            method == "POST" && path == "/input" -> json(out, buildJsonObject {
                put("result", runCatching { input(Json.parseToJsonElement(body).jsonObject) }.getOrElse { "erro: ${it.message}" })
            }.toString())
            method == "POST" && path == "/ask" -> json(out, buildJsonObject {
                val text = runCatching { (Json.parseToJsonElement(body).jsonObject["text"] as? JsonPrimitive)?.contentOrNull }.getOrNull().orEmpty().trim().take(4_000)
                put("result", if (text.isEmpty()) "pedido vazio" else runCatching { ask(text) }.getOrElse { "erro: ${it.message}" })
            }.toString())
            method == "GET" && path == "/files" -> json(out, kotlinx.serialization.json.buildJsonArray {
                files().forEach { (n, s) -> add(buildJsonObject { put("name", n); put("size", s) }) }
            }.toString())
            method == "GET" && path == "/file" -> {
                val f = safeName(query["name"].orEmpty())?.let(openFile)
                if (f == null || !f.isFile) send(out, 404, "text/plain", "não encontrado".toByteArray()) else sendFile(out, f)
            }
            else -> send(out, 404, "text/plain", "não encontrado".toByteArray())
        }
    }

    private fun readHead(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (sb.length < 16_000) {
            val c = input.read()
            if (c < 0) return null
            sb.append(c.toChar())
            if (sb.endsWith("\r\n\r\n")) return sb.removeSuffix("\r\n\r\n").toString()
        }
        return null
    }

    private fun json(out: OutputStream, text: String, code: Int = 200) = send(out, code, "application/json; charset=utf-8", text.toByteArray())

    private fun send(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val reason = when (code) { 200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; else -> "Not Found" }
        out.write(("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\n" +
            "X-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n").toByteArray())
        out.write(body)
        out.flush()
    }

    private fun sendFile(out: OutputStream, f: java.io.File) {
        val encoded = java.net.URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")
        out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${f.length()}\r\nCache-Control: no-store\r\n" +
            "Content-Disposition: attachment; filename*=UTF-8''$encoded\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n").toByteArray())
        f.inputStream().use { it.copyTo(out) }
        out.flush()
    }

    /** Reads at most [limit] bytes of the request body, so a file never swallows the next request. */
    private class LimitedInput(private val inner: java.io.InputStream, private var left: Long) : java.io.InputStream() {
        override fun read(): Int = if (left <= 0) -1 else inner.read().also { if (it >= 0) left-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = inner.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }

    companion object {
        const val PORT = 8765
        const val MAX_UPLOAD = 500L * 1024 * 1024

        /** Just the file name: no folders, no control characters, no hidden files; null when nothing usable is left. */
        fun safeName(raw: String): String? {
            val base = raw.replace('\\', '/').substringAfterLast('/').replace(Regex("[\\p{Cntrl}<>:\"|?*]"), "").trim().trimStart('.')
            return base.take(120).takeIf { it.isNotEmpty() && it != "." && it != ".." }
        }

        /** The phone's IPv4 address on Wi-Fi (or another private network); never a public one. */
        fun localAddress(): InetAddress? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedByDescending { it.name.startsWith("wlan") }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
        }.getOrNull()
    }
}
