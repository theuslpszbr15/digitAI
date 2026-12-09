package com.harnessmobile.app.llm

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FallbackClientTest {
    private class Fake(val name: String, val act: suspend (onText: (String) -> Unit) -> LlmReply) : LlmClient {
        var calls = 0
        override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply = completeStreaming(system, messages, tools) {}
        override suspend fun completeStreaming(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>, onText: (String) -> Unit): LlmReply {
            calls++
            return act(onText)
        }
    }

    private val ok = LlmReply("pronto", emptyList())
    private fun run(primary: LlmClient, fallback: LlmClient?, got: MutableList<String> = mutableListOf(), switched: MutableList<String> = mutableListOf()) =
        runBlocking {
            FallbackClient(primary, fallback, stallMs = 300, watchIntervalMs = 50, onSwitch = { switched += it })
                .completeStreaming("s", emptyList(), emptyList()) { got += it }
        }

    @Test
    fun `uses the fallback when the primary is overloaded`() {
        val primary = Fake("p") { throw LlmException("HTTP 503", 503) }
        val fallback = Fake("f") { it("pronto"); ok }
        val switched = mutableListOf<String>()
        assertEquals("pronto", run(primary, fallback, switched = switched).text)
        assertEquals(1, switched.size)
    }

    @Test
    fun `switches when the primary stalls`() {
        val primary = Fake("p") { delay(10_000); ok }
        val fallback = Fake("f") { ok }
        assertEquals("pronto", run(primary, fallback).text)
        assertEquals(1, fallback.calls)
    }

    @Test
    fun `a stalled primary without fallback reports the stall`() {
        try {
            run(Fake("p") { delay(10_000); ok }, null)
            fail()
        } catch (e: LlmException) {
            assertTrue(e.message!!.contains("sem responder"))
        }
    }

    @Test
    fun `does not switch for a rejected key or after text was shown`() {
        val badKey = Fake("p") { throw LlmException("HTTP 401", 401) }
        val fallback = Fake("f") { ok }
        try { run(badKey, fallback); fail() } catch (e: LlmException) { assertEquals(401, e.statusCode) }
        assertEquals(0, fallback.calls)

        val partial = Fake("p") { it("meio"); throw LlmException("HTTP 503", 503) }
        try { run(partial, fallback); fail() } catch (e: LlmException) { assertEquals(503, e.statusCode) }
        assertEquals(0, fallback.calls)
    }

    @Test
    fun `a slow start is tolerated longer than silence in the middle of an answer`() {
        // stallMs = 300 -> up to 900 ms before the first byte.
        val slowStart = Fake("p") { onText -> delay(600); onText("x"); ok }
        assertEquals("pronto", run(slowStart, null).text)
        val goesQuiet = Fake("p") { onText -> onText("x"); delay(10_000); ok }
        try { run(goesQuiet, null); fail() } catch (e: LlmException) { assertTrue(e.message!!.contains("sem responder")) }
    }

    @Test
    fun `slow but steady output is not a stall`() {
        val slow = Fake("p") { onText -> repeat(8) { delay(100); onText("x") }; ok }
        assertEquals("pronto", run(slow, null).text)
    }

    @Test
    fun `walks the reserve chain and sticks to the one that answered`() = runBlocking {
        val capped = Fake("p") { throw LlmException("Daily prompt token cap reached", 429) }
        val reserveDown = Fake("r") { throw LlmException("HTTP 503", 503) }
        val third = Fake("t") { ok }
        val hops = mutableListOf<Pair<Int, Int>>()
        val client = FallbackClient(capped, reserveDown, stallMs = 300, watchIntervalMs = 50, more = listOf(third), onChain = { a, b, _ -> hops += a to b })
        assertEquals("pronto", client.complete("s", emptyList(), emptyList()).text)
        assertEquals("pronto", client.complete("s", emptyList(), emptyList()).text)
        assertEquals(listOf(0 to 1, 1 to 2), hops)
        assertEquals(1, capped.calls)
        assertEquals(2, third.calls)
    }
}
