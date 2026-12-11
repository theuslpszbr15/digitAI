package com.harnessmobile.app.mirror

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

class MirrorTest {
    @Test
    fun `a computer needs the code and the phone's approval, and the token is tied to its address`() {
        val auth = MirrorAuth()
        assertEquals(MirrorAuth.Pairing.WRONG_CODE, auth.submitCode("192.168.0.10", "000000").first)
        val (state, id) = auth.submitCode("192.168.0.10", auth.code)
        assertEquals(MirrorAuth.Pairing.WAITING, state)
        assertEquals(MirrorAuth.Pairing.WAITING, auth.poll(id!!, "192.168.0.10").first)
        assertEquals(MirrorAuth.Pairing.DENIED, auth.poll(id, "192.168.0.99").first) // someone else polling the id
        auth.decide(id, true)
        val (ok, token) = auth.poll(id, "192.168.0.10")
        assertEquals(MirrorAuth.Pairing.APPROVED, ok)
        assertTrue(auth.allowed(token, "192.168.0.10"))
        assertFalse(auth.allowed(token, "192.168.0.11"))
        auth.revokeAll()
        assertFalse(auth.allowed(token, "192.168.0.10"))
    }

    @Test
    fun `denied on the phone means no token, and five wrong codes lock the address`() {
        val auth = MirrorAuth()
        val id = auth.submitCode("10.0.0.5", auth.code).second!!
        auth.decide(id, false)
        assertEquals(MirrorAuth.Pairing.DENIED, auth.poll(id, "10.0.0.5").first)
        repeat(5) { auth.submitCode("10.0.0.6", "111111") }
        assertEquals(MirrorAuth.Pairing.LOCKED, auth.submitCode("10.0.0.6", auth.code).first)
    }

    @Test
    fun `only local network addresses count as local`() {
        assertTrue(MirrorAuth.isLocalNetwork(InetAddress.getByName("192.168.1.20")))
        assertTrue(MirrorAuth.isLocalNetwork(InetAddress.getByName("10.1.2.3")))
        assertTrue(MirrorAuth.isLocalNetwork(InetAddress.getByName("172.20.0.1")))
        assertFalse(MirrorAuth.isLocalNetwork(InetAddress.getByName("8.8.8.8")))
        assertFalse(MirrorAuth.isLocalNetwork(InetAddress.getByName("172.32.0.1")))
    }

    private fun http(url: String, body: String? = null, token: String? = null): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        token?.let { c.setRequestProperty("X-Digit-Token", it) }
        if (body != null) { c.requestMethod = "POST"; c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
        val code = c.responseCode
        val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
        return code to text
    }

    @Test
    fun `server pairs, refuses without a token and serves frames and taps`() {
        val auth = MirrorAuth()
        val taps = mutableListOf<String>()
        var pairId: String? = null
        val server = MirrorServer(auth, { "<html>ok</html>".toByteArray() }, { byteArrayOf(1, 2, 3) }, { """{"running":false}""" },
            { taps += it.toString(); "ok" }, { id, _ -> pairId = id })
        val base = server.start(port = 0.let { java.net.ServerSocket(0).use { s -> s.localPort } }, bindTo = InetAddress.getLoopbackAddress())
        try {
            assertEquals(200, http("$base/").first)
            assertEquals(401, http("$base/state").first)
            assertTrue(http("$base/pair", """{"code":"${auth.code}"}""").second.contains("waiting"))
            assertNotNull(pairId)
            auth.decide(pairId!!, true)
            val token = Regex("\"token\":\"(\\w+)\"").find(http("$base/pair/$pairId").second)!!.groupValues[1]
            assertEquals(200, http("$base/state", token = token).first)
            assertEquals(200, http("$base/frame.jpg?t=$token").first)
            assertTrue(http("$base/input", """{"type":"tap","x":0.5,"y":0.5}""", token).second.contains("ok"))
            assertEquals(1, taps.size)
        } finally { server.stop() }
    }

    @Test
    fun `the computer sends requests and files, and downloads only from the outbox, all behind the token`() {
        val auth = MirrorAuth()
        val asked = mutableListOf<String>()
        val received = mutableMapOf<String, ByteArray>()
        val outbox = java.nio.file.Files.createTempDirectory("outbox").toFile()
        java.io.File(outbox, "foto.jpg").writeBytes(ByteArray(3000) { (it % 256).toByte() })
        var pairId: String? = null
        val server = MirrorServer(
            auth, { ByteArray(0) }, { null }, { "{}" }, { "ok" }, { id, _ -> pairId = id },
            ask = { asked += it; "Pedido enviado ao agente" },
            files = { outbox.listFiles()!!.map { it.name to it.length() } },
            openFile = { java.io.File(outbox, it).takeIf { f -> f.parentFile == outbox } },
            receive = { name, data, _ -> received[name] = data.readBytes(); "Salvo" },
        )
        val base = server.start(port = java.net.ServerSocket(0).use { it.localPort }, bindTo = InetAddress.getLoopbackAddress())
        try {
            assertEquals(401, http("$base/ask", """{"text":"abre o spotify"}""").first)
            assertEquals(401, http("$base/files").first)
            http("$base/pair", """{"code":"${auth.code}"}""")
            auth.decide(pairId!!, true)
            val token = Regex("\"token\":\"(\\w+)\"").find(http("$base/pair/$pairId").second)!!.groupValues[1]

            assertTrue(http("$base/ask", """{"text":"abre o spotify"}""", token).second.contains("Pedido enviado"))
            assertEquals(listOf("abre o spotify"), asked)
            assertTrue(http("$base/files", token = token).second.contains("\"foto.jpg\""))

            val download = URL("$base/file?name=foto.jpg&t=$token").openConnection() as HttpURLConnection
            assertEquals(3000, download.inputStream.use { it.readBytes() }.size)
            assertTrue(download.getHeaderField("Content-Disposition").contains("foto.jpg"))
            // A path that tries to leave the folder only ever names a file inside it.
            assertEquals(404, http("$base/file?name=..%2F..%2Fsecret.txt&t=$token").first)

            val body = ByteArray(200_000) { 7 }
            val up = URL("$base/upload?name=..%2Fnotas%20do%20pc.pdf").openConnection() as HttpURLConnection
            up.requestMethod = "POST"; up.doOutput = true; up.setFixedLengthStreamingMode(body.size); up.setRequestProperty("X-Digit-Token", token)
            up.outputStream.use { it.write(body) }
            assertEquals(200, up.responseCode)
            assertEquals(body.size, received["notas do pc.pdf"]?.size)
        } finally { server.stop(); outbox.deleteRecursively() }
    }

    @Test
    fun `file names lose folders, control characters and leading dots`() {
        assertEquals("a.txt", MirrorServer.safeName("../../a.txt"))
        assertEquals("b.png", MirrorServer.safeName("C:\\Users\\x\\b.png"))
        assertEquals("bashrc", MirrorServer.safeName(".bashrc"))
        assertEquals(null, MirrorServer.safeName("../.."))
        assertEquals(null, MirrorServer.safeName(""))
    }
}
