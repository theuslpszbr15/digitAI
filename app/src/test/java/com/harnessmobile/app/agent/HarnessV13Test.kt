package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.BalanceCheck
import com.harnessmobile.app.llm.CapabilityProbe
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.LlmException
import com.harnessmobile.app.llm.LlmReply
import com.harnessmobile.app.llm.QuotaCap
import com.harnessmobile.app.llm.QuotaMeter
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.ToolSpec
import com.harnessmobile.app.llm.usageOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class HarnessV13Test {
    private val beaver = """HTTP 429: {"error":{"message":"Daily prompt token cap reached: 261k of 256k. Visit https://net.beaverai.org/account and pass the check there. Resets at midnight UTC.","type":"rate_limit_error","code":"visit_required","used":260536,"limit":256000,"resets_at":"2026-12-10T00:00:00.000Z","visit":"https://net.beaverai.org/account"}}"""

    @Test
    fun `a daily cap is not retried and says when it opens in local time`() {
        assertTrue(QuotaCap.isLongCap(beaver))
        assertFalse(QuotaCap.isLongCap("HTTP 429: Rate limit reached for requests per minute, try again in 2s"))
        val now = java.time.Instant.parse("2026-12-09T15:00:00Z").toEpochMilli()
        assertEquals("hoje às 21:00", QuotaCap.resetText(beaver, now, ZoneId.of("America/Sao_Paulo")))
        assertEquals("https://net.beaverai.org/account", QuotaCap.link(beaver))
        assertEquals(260536L to 256000L, QuotaMeter.parseCap(beaver))
        assertTrue(com.harnessmobile.app.llm.ErrorHints.hintFor(429, beaver)!!.contains("limite diário"))
    }

    @Test
    fun `release notes drop the repeated install sections`() {
        val body = "- Novo A\r\n- Novo B\r\n\r\n## Instalar\r\n1. adb install\r\n## Conferir\r\n- hash"
        assertEquals("- Novo A\n- Novo B", com.harnessmobile.app.update.UpdateRules.releaseNotes(body))
    }

    @Test
    fun `only the newest screen reads stay whole`() {
        val big = "x".repeat(5_000)
        val h = (1..4).flatMap { listOf<ChatMessage>(ChatMessage.ToolResult("c$it", "read_screen", big), ChatMessage.ToolResult("t$it", "tap", "ok")) }
        val out = Compaction.dropStaleScreens(h)
        val sizes = out.filterIsInstance<ChatMessage.ToolResult>().filter { it.name == "read_screen" }.map { it.content.length }
        assertTrue(sizes[0] < 400 && sizes[1] < 400)
        assertEquals(5_000, sizes[2]); assertEquals(5_000, sizes[3])
        assertTrue(Compaction.dropStaleScreens(h.take(4)) === h.take(4) || Compaction.dropStaleScreens(h.take(4)) == h.take(4))
    }

    @Test
    fun `router v2 scores real complexity and gets strict after failures`() {
        assertEquals(0, ModelRouter.complexity("Ligue a lanterna", false, false))
        assertTrue(ModelRouter.complexity("Abra o Alight Motion, crie um projeto e desenhe uma paisagem com estrelas e lua", false, false) > ModelRouter.DEFAULT_BAR)
        val bad = (1..5).map { RunSummary("r$it", "x", "P", "cheap", it.toLong(), 1, 1, 1, if (it <= 2) "error" else "done", null, route = "roteador: pedido simples") }
        assertEquals(0, ModelRouter.bar(bad, "cheap"))
        assertEquals(ModelRouter.DEFAULT_BAR, ModelRouter.bar(bad, "other"))
    }

    private class Fake(val tools: Boolean, val sees: Boolean, val error: LlmException? = null) : LlmClient {
        override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply {
            error?.let { throw it }
            return if (tools.isNotEmpty()) LlmReply(null, if (this.tools) listOf(ToolCall("1", "ping", JsonObject(emptyMap()))) else emptyList())
            else LlmReply(if (sees) "Vermelho" else "Azul", emptyList())
        }
    }

    @Test
    fun `capability probe tells tools and vision apart`() = runTest {
        val good = CapabilityProbe.probe(Fake(tools = true, sees = true))
        assertEquals(true, good.tools); assertEquals(true, good.vision); assertNull(good.error)
        val blind = CapabilityProbe.probe(Fake(tools = false, sees = false))
        assertEquals(false, blind.tools); assertEquals(false, blind.vision)
        val broke = CapabilityProbe.probe(Fake(true, true, LlmException("HTTP 401: bad key", 401)))
        assertNull(broke.tools); assertNull(broke.vision); assertTrue(broke.error!!.isNotBlank())
    }

    @Test
    fun `balances and real usage are read from provider replies`() {
        val ds = Json.parseToJsonElement("""{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"1.20"}]}""").jsonObject
        BalanceCheck.deepseek(ds)!!.let { assertEquals(1.2, it.amount!!, 1e-9); assertTrue(it.low) }
        val or = Json.parseToJsonElement("""{"data":{"total_credits":10,"total_usage":2.5}}""").jsonObject
        assertEquals(7.5, BalanceCheck.openRouter(or)!!.amount!!, 1e-9)
        val u = usageOf(Json.parseToJsonElement("""{"usage":{"prompt_tokens":1200,"completion_tokens":34}}""").jsonObject)!!
        assertEquals(1200, u.input); assertEquals(34, u.output)
    }

    /** Reads back the color-index frames of a GIF written by [GifWriter] (single color table, no local tables). */
    private fun decodeIndices(gif: ByteArray): List<IntArray> {
        var p = 13 + 3 * 256
        val frames = mutableListOf<IntArray>()
        fun u8() = gif[p++].toInt() and 0xFF
        val w = (gif[6].toInt() and 0xFF) or ((gif[7].toInt() and 0xFF) shl 8)
        val h = (gif[8].toInt() and 0xFF) or ((gif[9].toInt() and 0xFF) shl 8)
        while (p < gif.size) {
            when (u8()) {
                0x21 -> { u8(); while (true) { val n = u8(); if (n == 0) break; p += n } }
                0x2C -> {
                    p += 9
                    val min = u8()
                    val data = java.io.ByteArrayOutputStream()
                    while (true) { val n = u8(); if (n == 0) break; data.write(gif, p, n); p += n }
                    val bytes = data.toByteArray()
                    val clear = 1 shl min; val end = clear + 1
                    var size = min + 1; var bit = 0
                    fun code(): Int { var c = 0; for (i in 0 until size) { if ((bytes[(bit + i) / 8].toInt() shr ((bit + i) % 8)) and 1 == 1) c = c or (1 shl i) }; bit += size; return c }
                    val dict = ArrayList<IntArray>()
                    fun reset() { dict.clear(); for (i in 0 until clear) dict += intArrayOf(i); dict += intArrayOf(); dict += intArrayOf(); size = min + 1 }
                    reset()
                    val out = ArrayList<Int>()
                    var prev: IntArray? = null
                    while (true) {
                        val c = code()
                        if (c == clear) { reset(); prev = null; continue }
                        if (c == end) break
                        val entry = if (c < dict.size) dict[c] else prev!! + prev[0]
                        out += entry.toList()
                        if (prev != null) dict += prev + entry[0]
                        prev = entry
                        if (dict.size == (1 shl size) && size < 12) size++
                    }
                    frames += out.take(w * h).toIntArray()
                }
                0x3B -> break
            }
        }
        return frames
    }

    @Test
    fun `gif writer produces frames that decode back to the same colors`() {
        val w = GifWriter(8, 6)
        val red = IntArray(48) { 0xFFFF0000.toInt() }
        val mixed = IntArray(48) { if (it % 2 == 0) 0xFF0000FF.toInt() else 0xFFFFFFFF.toInt() }
        // Noise-like content to push LZW past several code-size changes.
        val noise = IntArray(48) { (it * 7919 % 251) * 0x10101 or 0xFF000000.toInt() }
        listOf(red, mixed, noise).forEach { w.frame(it, 1000) }
        val bytes = w.finish()
        assertEquals("GIF89a", String(bytes, 0, 6))
        val frames = decodeIndices(bytes)
        assertEquals(3, frames.size)
        listOf(red, mixed, noise).forEachIndexed { f, px ->
            px.forEachIndexed { i, c -> assertEquals("frame $f pixel $i", GifWriter.index(c), frames[f][i]) }
        }
        val big = GifWriter(64, 64)
        big.frame(IntArray(4096) { (it * 2654435761L % 16777216).toInt() or 0xFF000000.toInt() }, 500)
        assertEquals(4096, decodeIndices(big.finish())[0].size)
    }
}
