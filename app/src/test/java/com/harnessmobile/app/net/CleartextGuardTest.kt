package com.harnessmobile.app.net

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class CleartextGuardTest {
    @Test
    fun `local network hosts may use http`() {
        listOf(
            "localhost", "127.0.0.1", "10.0.2.2", "192.168.0.10", "172.16.5.4", "172.31.255.1", "169.254.1.1",
            "100.100.1.1", "[::1]", "fd00::1", "meu-pc", "casa.local",
        ).forEach { assertTrue(it, CleartextGuard.isLocalHost(it)) }
    }

    @Test
    fun `public hosts must use https`() {
        listOf("example.com", "api.openai.com", "8.8.8.8", "172.32.0.1", "172.15.0.1", "100.128.0.1", "2001:db8::1", "192.169.0.1")
            .forEach { assertFalse(it, CleartextGuard.isLocalHost(it)) }
    }

    @Test
    fun `the client refuses http to a public host before connecting`() {
        val client = CleartextGuard.install(OkHttpClient.Builder()).build()
        try {
            client.newCall(Request.Builder().url("http://example.com/").build()).execute()
            fail("deveria bloquear")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("https://"))
        }
    }

    @Test
    fun `the client still reaches a loopback server over http`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            val client = CleartextGuard.install(OkHttpClient.Builder()).build()
            val body = client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.body!!.string() }
            assertEquals("ok", body)
        }
    }
}
