package com.harnessmobile.app.net

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress

/**
 * The manifest allows plain HTTP only so Ollama / LM Studio / a home server on the local network keep working
 * (Android's network security config cannot allow "any private IP"). This guard narrows that in code: HTTP is accepted
 * only for loopback, private-network and `.local` hosts. Everything else, including redirects from HTTPS to HTTP,
 * must use TLS, so API keys and conversations never cross the internet in clear text.
 */
object CleartextGuard {
    fun isLocalHost(host: String): Boolean {
        val h = host.trim('[', ']').lowercase()
        if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")) return true
        // A bare name such as "meu-pc" only resolves inside a LAN.
        if (!h.contains('.') && !h.contains(':')) return true
        val bytes = literalAddress(h) ?: return false
        return when (bytes.size) {
            4 -> {
                val a = bytes[0].toInt() and 0xff
                val b = bytes[1].toInt() and 0xff
                a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                    (a == 169 && b == 254) || (a == 100 && b in 64..127) // 100.64/10: CGNAT and Tailscale
            }
            16 -> {
                val first = bytes[0].toInt() and 0xff
                val second = bytes[1].toInt() and 0xff
                val loopback = bytes.take(15).all { it.toInt() == 0 } && bytes[15].toInt() == 1
                loopback || (first and 0xfe) == 0xfc || (first == 0xfe && (second and 0xc0) == 0x80) // fc00::/7, fe80::/10
            }
            else -> false
        }
    }

    /** Parses IPv4/IPv6 literals only, never touching DNS. */
    private fun literalAddress(host: String): ByteArray? {
        val ipv4 = Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(host)
        if (!ipv4 && !host.contains(':')) return null
        return runCatching { InetAddress.getByName(host).address }.getOrNull()
    }

    fun check(url: okhttp3.HttpUrl) {
        if (url.isHttps || isLocalHost(url.host)) return
        throw IOException(
            "Conexão sem criptografia (http://) bloqueada para ${url.host}: use https://. " +
                "HTTP só é aceito para a rede local (localhost, 192.168.x.x, 10.x.x.x, nome.local).",
        )
    }

    private val interceptor = Interceptor { chain ->
        check(chain.request().url)
        chain.proceed(chain.request())
    }

    /** Applied twice on purpose: once before connecting, and once per hop so an https -> http redirect is also refused. */
    fun install(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        builder.addInterceptor(interceptor).addNetworkInterceptor(interceptor)
}
