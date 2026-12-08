package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.LlmReply
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.ToolSpec
import com.harnessmobile.app.tools.Risk
import com.harnessmobile.app.tools.SensitiveActions
import com.harnessmobile.app.tools.Tool
import com.harnessmobile.app.tools.ToolOutput
import com.harnessmobile.app.tools.ToolRegistry
import com.harnessmobile.app.tools.schema
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End to end in real mode, with a scripted model: "preenche esse formulário pra mim". The phone is a test double of a
 * form screen behind the same tool contract the accessibility tools use; the policy is the real one, with the
 * "Pedir confirmação" setting OFF, so only what the code forces is asked.
 */
class FormFlowTest {
    /** A form screen: [0] Nome, [1] E-mail, [2] Enviar. */
    private class FormScreen {
        val fields = mutableMapOf("Nome" to "", "E-mail" to "")
        var sent: Map<String, String>? = null
        val labels = listOf("Nome", "E-mail", "Enviar")
    }

    private class Scripted(vararg replies: LlmReply) : LlmClient {
        private val queue = ArrayDeque(replies.toList())
        override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>) =
            queue.removeFirstOrNull() ?: LlmReply("fim", emptyList())
    }

    private fun tools(screen: FormScreen) = ToolRegistry(listOf(
        object : Tool {
            override val name = "read_screen"; override val description = "lê"; override val parameters = schema {}
            override suspend fun execute(args: JsonObject) =
                ToolOutput(screen.labels.mapIndexed { i, l -> "[$i] $l ${screen.fields[l]?.let { "= \"$it\"" } ?: "(botão)"}" }.joinToString("\n"))
        },
        object : Tool {
            override val name = "type_text"; override val description = "digita"
            override val parameters = schema { integer("index", "campo"); string("text", "texto") }
            override val baseRisk = Risk.MEDIUM
            override suspend fun execute(args: JsonObject): ToolOutput {
                screen.fields[screen.labels[args["index"]!!.jsonPrimitive.int]] = args["text"]!!.jsonPrimitive.content
                return ToolOutput("ok")
            }
        },
        object : Tool {
            override val name = "tap_element"; override val description = "toca"; override val parameters = schema { integer("index", "elemento") }
            override val baseRisk = Risk.MEDIUM
            override fun mustApprove(args: JsonObject) = SensitiveActions.isSensitiveLabel(screen.labels[args["index"]!!.jsonPrimitive.int])
            override suspend fun execute(args: JsonObject): ToolOutput {
                if (screen.labels[args["index"]!!.jsonPrimitive.int] == "Enviar") screen.sent = screen.fields.toMap()
                return ToolOutput("tocado")
            }
        },
    ))

    private var n = 0
    private fun c(name: String, vararg args: Pair<String, Any>) = LlmReply(null, listOf(ToolCall("c${n++}", name,
        JsonObject(args.associate { (k, v) -> k to (if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString())) })),
    ))

    private fun model() = Scripted(
        c("read_screen"),
        c("type_text", "index" to 0, "text" to "Matheus Silva"),
        c("type_text", "index" to 1, "text" to "matheus@exemplo.com"),
        c("read_screen"),
        c("tap_element", "index" to 2),
        LlmReply("Cadastro preenchido.", emptyList()),
    )

    private suspend fun run(screen: FormScreen, approve: (ToolCall) -> Boolean): Pair<List<String>, RunTrace> {
        val asked = mutableListOf<String>()
        val trace = RunTrace(id = "t", prompt = "preenche esse formulário pra mim", provider = "p", model = "m", startedAt = 0)
        val rec = TraceRecorder(trace)
        AgentLoop(
            model(), tools(screen), "sys",
            approver = { call -> asked += call.name + (call.arguments["index"]?.jsonPrimitive?.content?.let { "#$it" } ?: ""); approve(call) },
            policy = PolicyEngine(confirmOptional = false),
            onEvent = rec::on,
        ).run(mutableListOf(ChatMessage.User("preenche esse formulário pra mim")))
        if (trace.status == "running") trace.status = "done"
        return asked to trace
    }

    @Test
    fun `typing asks once, Enviar always asks with confirmation off, and denying it keeps the form unsent`() = runTest {
        val screen = FormScreen()
        val (asked, trace) = run(screen) { it.name != "tap_element" }
        assertEquals(listOf("type_text#0", "tap_element#2"), asked)
        assertEquals("Matheus Silva", screen.fields["Nome"])
        assertNull(screen.sent)
        assertEquals("negado", trace.steps.last { it.tool == "tap_element" }.decision)
    }

    @Test
    fun `approving Enviar submits exactly what was typed, and the run still counts as unverified`() = runTest {
        val screen = FormScreen()
        val (_, trace) = run(screen) { true }
        assertEquals(mapOf("Nome" to "Matheus Silva", "E-mail" to "matheus@exemplo.com"), screen.sent)
        assertEquals("HIGH", trace.steps.last { it.tool == "tap_element" }.risk)
        val row = Scoreboard.compute(listOf(trace.summary())).single()
        assertNull("finishing is not success", row.successRate)
        assertEquals(1, row.unverified)
        trace.verdict = "ok"
        assertEquals(1.0, Scoreboard.compute(listOf(trace.summary())).single().successRate!!, 0.0)
    }

    @Test
    fun `the token limit stops the run and pausing holds the next step until resumed`() = runTest {
        val screen = FormScreen()
        val trace = RunTrace(id = "t", prompt = "p", provider = "p", model = "m", startedAt = 0)
        val rec = TraceRecorder(trace)
        AgentLoop(model(), tools(screen), "sys", policy = PolicyEngine(confirmOptional = false), onEvent = rec::on,
            limits = RunLimits(maxTokens = 1)).run(mutableListOf(ChatMessage.User("p")))
        assertEquals("stopped", trace.status)
        assertTrue(trace.stopReason!!.contains("tokens"))
        assertNull(screen.sent)

        val paused = MutableStateFlow(true)
        val started = CompletableDeferred<Unit>()
        val other = FormScreen()
        val job = async {
            AgentLoop(model(), tools(other), "sys", policy = PolicyEngine(confirmOptional = false),
                pauseGate = { started.complete(Unit); paused.first { !it } }).run(mutableListOf(ChatMessage.User("p")))
        }
        started.await(); yield()
        assertFalse(other.fields["Nome"]!!.isNotEmpty())
        paused.value = false
        job.await()
        assertEquals("Matheus Silva", other.fields["Nome"])
    }
}
