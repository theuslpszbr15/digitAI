package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.ImageData
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.LlmException
import com.harnessmobile.app.llm.LlmReply
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.ToolSpec
import com.harnessmobile.app.tools.Tool
import com.harnessmobile.app.tools.ToolException
import com.harnessmobile.app.tools.ToolOutput
import com.harnessmobile.app.tools.ToolRegistry
import com.harnessmobile.app.tools.schema
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopTest {
    private class ScriptedClient(vararg replies: LlmReply) : LlmClient {
        private val queue = ArrayDeque(replies.toList())
        val seen = mutableListOf<List<ChatMessage>>()
        override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply {
            seen += messages.toList()
            return queue.removeFirst()
        }
    }

    private class EchoTool(private val sensitive: Boolean = false, private val fail: Boolean = false) : Tool {
        var calls = 0
        override val name = "echo"
        override val description = "echo"
        override val parameters = schema { string("text", "t") }
        override fun needsApproval(args: JsonObject) = sensitive
        override suspend fun execute(args: JsonObject): ToolOutput {
            calls++
            if (fail) throw ToolException("quebrou")
            return ToolOutput("eco:${(args["text"] as JsonPrimitive).content}")
        }
    }

    private fun call(id: String) = ToolCall(id, "echo", JsonObject(mapOf("text" to JsonPrimitive("oi"))))

    @Test
    fun `runs tools and feeds results back until the model answers`() = runTest {
        val client = ScriptedClient(LlmReply(null, listOf(call("a"))), LlmReply("feito", emptyList()))
        val tool = EchoTool()
        val history = mutableListOf<ChatMessage>(ChatMessage.User("faça"))
        AgentLoop(client, ToolRegistry(listOf(tool)), "sys").run(history)

        assertEquals(1, tool.calls)
        val result = client.seen[1].last() as ChatMessage.ToolResult
        assertEquals("a", result.callId)
        assertEquals("eco:oi", result.content)
        assertEquals("feito", (history.last() as ChatMessage.Assistant).text)
    }

    @Test
    fun `blank provider replies surface an error without adding a phantom answer`() = runTest {
        val history = mutableListOf<ChatMessage>(ChatMessage.User("oi"))
        val events = mutableListOf<AgentEvent>()
        val loop = AgentLoop(
            ScriptedClient(LlmReply("  ", emptyList())),
            ToolRegistry(emptyList()),
            "sys",
            onEvent = { events += it },
        )

        val error = runCatching { loop.run(history) }.exceptionOrNull()
        assertTrue(error is LlmException)
        assertEquals(listOf(ChatMessage.User("oi")), history)
        assertEquals(listOf(AgentEvent.Thinking(1)), events)
    }

    @Test
    fun `denied approval and tool errors are reported to the model instead of crashing`() = runTest {
        val client = ScriptedClient(
            LlmReply(null, listOf(call("a"), ToolCall("b", "nao_existe", JsonObject(emptyMap())))),
            LlmReply("ok", emptyList()),
        )
        val tool = EchoTool(sensitive = true)
        val history = mutableListOf<ChatMessage>(ChatMessage.User("x"))
        AgentLoop(client, ToolRegistry(listOf(tool)), "sys", approver = { false }).run(history)

        assertEquals(0, tool.calls)
        val results = history.filterIsInstance<ChatMessage.ToolResult>()
        assertTrue(results.all { it.isError })
        assertTrue(results[0].content.contains("NEGOU"))
        assertTrue(results[1].content.contains("desconhecida"))
    }

    @Test
    fun `stops at the step budget`() = runTest {
        val client = ScriptedClient(*Array(3) { LlmReply(null, listOf(call("c$it"))) })
        val events = mutableListOf<AgentEvent>()
        AgentLoop(client, ToolRegistry(listOf(EchoTool())), "sys", maxSteps = 3, onEvent = { events += it })
            .run(mutableListOf(ChatMessage.User("loop")))
        assertTrue((events.last() as AgentEvent.Finished).reason!!.contains("3"))
    }

    @Test
    fun `repairHistory answers tool calls left open by an interruption`() {
        val history = listOf(
            ChatMessage.User("x"),
            ChatMessage.Assistant(null, listOf(call("a"), call("b"))),
            ChatMessage.ToolResult("a", "echo", "ok"),
        )
        val repaired = AgentLoop.repairHistory(history)
        assertEquals(4, repaired.size)
        val added = repaired[3] as ChatMessage.ToolResult
        assertEquals("b", added.callId)
        assertTrue(added.isError)
    }

    @Test
    fun `pruneImages keeps only the newest screenshot`() {
        val img = ImageData("AAA")
        val history = listOf(
            ChatMessage.ToolResult("1", "screenshot", "old", img),
            ChatMessage.ToolResult("2", "screenshot", "new", img),
        )
        val pruned = AgentLoop.pruneImages(history, keep = 1)
        assertEquals(null, (pruned[0] as ChatMessage.ToolResult).image)
        assertEquals(img, (pruned[1] as ChatMessage.ToolResult).image)
    }
}
