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
}
