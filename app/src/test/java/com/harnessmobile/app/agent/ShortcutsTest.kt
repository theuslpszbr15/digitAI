package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.LlmReply
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.ToolSpec
import com.harnessmobile.app.tools.Risk
import com.harnessmobile.app.tools.RunShortcut
import com.harnessmobile.app.tools.Tool
import com.harnessmobile.app.tools.ToolException
import com.harnessmobile.app.tools.ToolOutput
import com.harnessmobile.app.tools.ToolRegistry
import com.harnessmobile.app.tools.schema
import com.harnessmobile.app.tools.str
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShortcutsTest {
    private fun obj(vararg p: Pair<String, String>) = JsonObject(p.associate { it.first to JsonPrimitive(it.second) })

    @Test
    fun `recorder keeps taps by label and drops reads and failures`() {
        val r = ShortcutRecorder()
        val calls = listOf(
            ToolCall("1", "open_app", obj("app" to "Alight Motion")) to null,
            ToolCall("2", "read_screen", obj()) to null,
            ToolCall("3", "tap_element", obj("index" to "4")) to "Projetos",
            ToolCall("4", "tap_element", obj("index" to "9")) to "Paisagem",
        )
        calls.forEach { (c, label) -> r.started(c, label, false) }
        calls.forEachIndexed { i, (c, _) -> r.finished(c, ok = i != 3) }
        assertEquals(listOf("open_app", "find_and_tap"), r.steps.map { it.tool })
        assertEquals("Projetos", (r.steps[1].args["text"] as JsonPrimitive).content)
        assertEquals("Alight Motion", r.shortcut("x", "auto")!!.app)
    }

    @Test
    fun `typing sensitive data means no shortcut at all`() {
        val r = ShortcutRecorder()
        listOf(ToolCall("1", "open_app", obj("app" to "Banco")), ToolCall("2", "find_and_tap", obj("text" to "Entrar"))).forEach { r.started(it, null, false); r.finished(it, true) }
        val pwd = ToolCall("3", "type_text", obj("text" to "minhasenha"))
        r.started(pwd, "Senha", sensitive = true); r.finished(pwd, true)
        assertNull(r.shortcut("x", "auto"))
    }

    @Test
    fun `store merges identical paths and finds by words of the request`() {
        val store = ShortcutStore(File.createTempFile("shortcuts", ".json").apply { delete(); deleteOnExit() })
        val steps = listOf(ShortcutStep("open_app", obj("app" to "Alight Motion")), ShortcutStep("find_and_tap", obj("text" to "Paisagem")))
        store.save(Shortcut("a", "Abrir Alight Motion no projeto Paisagem", "Alight Motion", steps, source = "agente"))
        store.save(Shortcut("b", "faz uma paisagem", "Alight Motion", steps, source = "auto"))
        assertEquals(1, store.all.value.size)
        assertEquals("Abrir Alight Motion no projeto Paisagem", store.all.value[0].name)
        store.save(Shortcut("c", "Responder grupo da família", "WhatsApp", listOf(ShortcutStep("open_app", obj("app" to "WhatsApp")), ShortcutStep("find_and_tap", obj("text" to "Família")))))
        assertEquals("a", ShortcutRules.relevant(store.all.value, "continua a paisagem")[0].id)
        repeat(3) { store.used("a", false) }
        assertTrue(store.find("paisagem")!!.needsReview)
    }

    /** Phone tools that just log what they were asked; "Paisagem" appears only on the second try. */
    private class Phone(val log: MutableList<String>) {
        var paisagemTries = 0
        fun tool(name: String, run: (JsonObject) -> String) = object : Tool {
            override val name = name
            override val description = name
            override val parameters = schema {}
            override val baseRisk = Risk.LOW
            override suspend fun execute(args: JsonObject): ToolOutput = ToolOutput(run(args))
        }
        val tools = listOf(
            tool("open_app") { log += "open:${it.str("app")}"; "ok" },
            tool("find_and_tap") {
                val t = it.str("text")!!
                if (t == "Paisagem" && paisagemTries++ == 0) throw ToolException("Nenhum elemento com \"Paisagem\"")
                log += "tap:$t"; "ok"
            },
            tool("type_text") { log += "type:${it.str("text")}"; "ok" },
            tool("read_screen") { "[0] Canvas \"Paisagem\"" },
            RunShortcut(),
        )
    }

    private class Script(val calls: List<ToolCall>) : LlmClient {
        var i = 0
        val seen = mutableListOf<String>()
        override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply {
            (messages.lastOrNull() as? ChatMessage.ToolResult)?.let { seen += it.content }
            return if (i < calls.size) LlmReply(null, listOf(calls[i++])) else LlmReply("Pronto", emptyList())
        }
    }

    @Test
    fun `run_shortcut replays every step, retries a late label and hands back the screen`() = runTest {
        val store = ShortcutStore(File.createTempFile("shortcuts", ".json").apply { delete(); deleteOnExit() })
        store.save(Shortcut("a", "Abrir projeto Paisagem", "Alight Motion", listOf(
            ShortcutStep("open_app", obj("app" to "Alight Motion")),
            ShortcutStep("find_and_tap", obj("text" to "Projetos")),
            ShortcutStep("find_and_tap", obj("text" to "Paisagem")),
            ShortcutStep("type_text", obj("text" to "Céu", "field" to "Título")),
        ), learnedMillis = 60_000))
        val log = mutableListOf<String>()
        val phone = Phone(log)
        val client = Script(listOf(ToolCall("c1", "run_shortcut", obj("name" to "paisagem"))))
        val rec = ShortcutRecorder()
        AgentLoop(client, ToolRegistry(phone.tools), "s", requireApproval = false, shortcuts = store, recorder = rec).run(mutableListOf(ChatMessage.User("continua a paisagem")))
        assertEquals(listOf("open:Alight Motion", "tap:Projetos", "tap:Paisagem", "tap:Título", "type:Céu"), log)
        assertTrue(client.seen.single(), client.seen.single().startsWith("Atalho \"Abrir projeto Paisagem\" concluído") && "Canvas" in client.seen.single())
        assertEquals(1, store.all.value[0].uses)
        assertTrue(rec.steps.size >= 4)
    }

    @Test
    fun `a step that keeps failing stops the replay and counts a failure`() = runTest {
        val store = ShortcutStore(File.createTempFile("shortcuts", ".json").apply { delete(); deleteOnExit() })
        store.save(Shortcut("a", "Abrir algo", "X", listOf(ShortcutStep("open_app", obj("app" to "X")), ShortcutStep("find_and_tap", obj("text" to "Sumiu")))))
        val phone = Phone(mutableListOf())
        val failing = phone.tools.map { t -> if (t.name != "find_and_tap") t else phone.tool("find_and_tap") { throw ToolException("Nenhum elemento") } }
        val client = Script(listOf(ToolCall("c1", "run_shortcut", obj("name" to "Abrir algo"))))
        AgentLoop(client, ToolRegistry(failing), "s", requireApproval = false, shortcuts = store).run(mutableListOf(ChatMessage.User("x")))
        assertTrue(client.seen.single().contains("parou no passo 2 de 2"))
        assertEquals(1, store.all.value[0].failures)
        assertFalse(store.all.value[0].needsReview)
    }
}
