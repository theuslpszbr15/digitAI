package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.LlmReply
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.ToolSpec
import com.harnessmobile.app.tools.Tool
import com.harnessmobile.app.tools.ToolOutput
import com.harnessmobile.app.tools.ToolRegistry
import com.harnessmobile.app.tools.schema
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubAgentTeamTest {
    @Test
    fun `pause holds one subagent and stop cancels only it`() = runBlocking {
        val a = SubAgentBoard.start("Subagente", "tarefa A", "m")
        val b = SubAgentBoard.start("Pesquisa", "tarefa B", "m")
        var aSteps = 0
        val jobA = launch { repeat(1000) { SubAgentBoard.waitWhilePaused(a); aSteps++; delay(5) } }
        val jobB = launch { delay(10_000) }
        SubAgentBoard.attach(a, jobA); SubAgentBoard.attach(b, jobB)
        delay(50)
        SubAgentBoard.pause(a, true)
        delay(30)
        val frozen = aSteps
        delay(80)
        assertTrue(aSteps <= frozen + 1)
        assertEquals("paused", SubAgentBoard.cards.value.first { it.id == a }.status)
        SubAgentBoard.pause(a, false)
        SubAgentBoard.stop(b)
        delay(30)
        assertTrue(jobB.isCancelled)
        assertTrue(jobA.isActive)
        jobA.cancel()
        SubAgentBoard.finish(a, "done"); SubAgentBoard.finish(b, "cancelled")
        assertEquals("cancelled", SubAgentBoard.cards.value.first { it.id == b }.status)
    }

    @Test
    fun `cards say where the subagent is`() {
        val (doing, place) = SubAgentBoard.describe("fetch_url", buildJsonObject { put("url", "https://www.g1.globo.com/economia") })
        assertEquals("Lendo g1.globo.com", doing)
        assertEquals("g1.globo.com", place)
    }

    private class Slow(override val name: String) : Tool {
        override val description = ""
        override val parameters = schema { string("task", "", required = true) }
        override suspend fun execute(args: JsonObject): ToolOutput { delay(400); return ToolOutput("ok $name") }
    }

    @Test
    fun `two subagents asked in one reply work at the same time`() = runBlocking {
        var calls = 0
        val client = object : LlmClient {
            override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply =
                if (calls++ == 0) LlmReply(null, listOf(
                    ToolCall("1", "delegate", buildJsonObject { put("task", "a") }),
                    ToolCall("2", "deep_research", buildJsonObject { put("task", "b") }),
                )) else LlmReply("pronto", emptyList())
        }
        val loop = AgentLoop(client, ToolRegistry(listOf(Slow("delegate"), Slow("deep_research"))), "s", requireApproval = false)
        val history = mutableListOf<ChatMessage>(ChatMessage.User("x"))
        val t0 = System.currentTimeMillis()
        withTimeout(5_000) { loop.run(history) }
        val took = System.currentTimeMillis() - t0
        assertTrue("levou $took ms", took < 750)
        assertEquals(listOf("1", "2"), history.filterIsInstance<ChatMessage.ToolResult>().map { it.callId })
    }
}
