package com.harnessmobile.app.mirror

import java.net.InetAddress
import java.security.SecureRandom

/**
 * Who may see and touch the phone from a PC. A computer must (1) be on the local network, (2) type the 6-digit code
 * shown on the phone and (3) be approved on the phone. Only then it gets a token; stopping the mirror forgets all.
 */
class MirrorAuth(private val clock: () -> Long = System::currentTimeMillis, private val random: SecureRandom = SecureRandom()) {
    enum class Pairing { APPROVED, WAITING, DENIED, WRONG_CODE, LOCKED }

    val code: String = (random.nextInt(900_000) + 100_000).toString()

    private val tokens = mutableMapOf<String, String>() // token -> client ip
    private val pending = mutableMapOf<String, String>() // pairing id -> ip
    private val decided = mutableMapOf<String, Boolean>() // pairing id -> approved?
    private val failures = mutableMapOf<String, MutableList<Long>>()

    /** A wrong code 5 times in 10 minutes locks that address out for the rest of the 10 minutes. */
    @Synchronized fun submitCode(ip: String, typed: String): Pair<Pairing, String?> {
        val now = clock()
        val recent = failures.getOrPut(ip) { mutableListOf() }.apply { removeAll { now - it > 600_000 } }
        if (recent.size >= 5) return Pairing.LOCKED to null
        if (typed.trim() != code) { recent += now; return Pairing.WRONG_CODE to null }
        val id = newToken()
        pending[id] = ip
        return Pairing.WAITING to id
    }

    /** The phone's Permitir / Negar for pairing [id]. */
    @Synchronized fun decide(id: String, allow: Boolean) { if (id in pending) decided[id] = allow }

    /** Polled by the browser after a correct code: a token once the phone allowed, DENIED if not. */
    @Synchronized fun poll(id: String, ip: String): Pair<Pairing, String?> {
        if (pending[id] != ip) return Pairing.DENIED to null
        return when (decided[id]) {
            null -> Pairing.WAITING to null
            false -> { pending.remove(id); decided.remove(id); Pairing.DENIED to null }
            true -> { pending.remove(id); decided.remove(id); val t = newToken(); tokens[t] = ip; Pairing.APPROVED to t }
        }
    }

    @Synchronized fun pendingIp(id: String) = pending[id]

    /** A token is only good from the address it was issued to. */
    @Synchronized fun allowed(token: String?, ip: String) = token != null && tokens[token] == ip

    @Synchronized fun clients(): List<String> = tokens.values.distinct()

    @Synchronized fun revokeAll() { tokens.clear(); pending.clear(); decided.clear() }

    private fun newToken(): String = ByteArray(18).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    companion object {
        /** Loopback, 10/8, 172.16/12, 192.168/16, link-local and IPv6 unique-local: anything else is not "this network". */
        fun isLocalNetwork(address: InetAddress): Boolean =
            address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress ||
                (address.address.size == 16 && (address.address[0].toInt() and 0xfe) == 0xfc)
    }
}
