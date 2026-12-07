package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.LlmException
import com.harnessmobile.app.llm.LlmReply
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.ToolSpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactionTest {
    private class Summarizer(val reply: String? = "O usuário abriu o Chrome.") : LlmClient {
        var calls = 0
        override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply {
            calls++
            return reply?.let { LlmReply(it, emptyList()) } ?: throw LlmException("HTTP 500", 500)
        }
    }

    private fun turn(n: Int, outputChars: Int): List<ChatMessage> {
        val call = ToolCall("c$n", "read_screen", JsonObject(emptyMap()))
        return listOf(
            ChatMessage.User("pedido $n"),
            ChatMessage.Assistant("vou ver", listOf(call)),
            ChatMessage.ToolResult("c$n", "read_screen", "x".repeat(outputChars)),
            ChatMessage.Assistant("feito $n"),
        )
    }

    private fun history(turns: Int, outputChars: Int) = (1..turns).flatMap { turn(it, outputChars) }.toMutableList()

    @Test
    fun `leaves a conversation under budget alone`() = runBlocking {
        val h = history(2, 200)
        val before = h.toList()
        assertNull(Compaction.compact(Summarizer(), "sys", h, budget = 10_000))
        assertEquals(before, h)
    }

    @Test
    fun `shortening old tool output is tried before summarizing`() = runBlocking {
        val h = history(4, 6_000)
        val summarizer = Summarizer()
        val what = Compaction.compact(summarizer, "sys", h, budget = 6_000)
        assertTrue(what!!.contains("encurtadas"))
        assertEquals(0, summarizer.calls)
        assertTrue(Compaction.estimateTokens("sys", h) <= 6_000)
    }

    @Test
    fun `summarizes the head and keeps the latest turns intact`() = runBlocking {
        val h = history(12, 900)
        val last = h.takeLast(4).toList()
        val summarizer = Summarizer()
        val what = Compaction.compact(summarizer, "sys", h, budget = 1_500)
        assertTrue(what!!.contains("resumido"))
        assertEquals(1, summarizer.calls)
        assertTrue((h.first() as ChatMessage.User).text.startsWith(Compaction.SUMMARY_PREFIX))
        assertEquals(last, h.takeLast(4))
        // No tool result is left without the assistant message that asked for it.
        assertEquals(h, com.harnessmobile.app.agent.AgentLoop.repairHistory(h))
    }

    @Test
    fun `a failing summary keeps the pruned history instead of breaking the run`() = runBlocking {
        val h = history(12, 900)
        Compaction.compact(Summarizer(reply = null), "sys", h, budget = 1_500)
        assertTrue(h.none { it is ChatMessage.User && it.text.startsWith(Compaction.SUMMARY_PREFIX) })
        assertTrue(h.isNotEmpty())
    }

    @Test
    fun `one long turn is shortened even though it cannot be split`() = runBlocking {
        val call = { n: Int -> ToolCall("c$n", "read_screen", JsonObject(emptyMap())) }
        val h = mutableListOf<ChatMessage>(ChatMessage.User("faça tudo"))
        for (n in 1..10) {
            h += ChatMessage.Assistant(null, listOf(call(n)))
            h += ChatMessage.ToolResult("c$n", "read_screen", "y".repeat(4_000))
        }
        Compaction.compact(Summarizer(), "sys", h, budget = 3_000)
        assertTrue(Compaction.estimateTokens("sys", h) < 3_000 + 2_000)
        assertEquals(21, h.size)
    }
}
