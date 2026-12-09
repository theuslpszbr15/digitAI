package com.harnessmobile.app.agent

import com.harnessmobile.app.data.Skill
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.LlmReply
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.ToolSpec
import com.harnessmobile.app.tools.ToolRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HarnessV18Test {
    @Test
    fun `teaching keeps one step per field, drops the focusing tap and never keeps a password`() {
        val t = TeachRecorder()
        t.clicked("Antes de abrir app") // nothing open yet: ignored
        t.appOpened("Alight Motion")
        t.clicked("Projetos")
        t.clicked(null)
        t.clicked("Buscar")
        "pais".indices.forEach { t.typed("Buscar", "paisagem".take(it + 1), password = false) }
        t.typed("Buscar", "paisagem", password = false)
        t.typed("Senha", "123456", password = true)
        t.clicked("Paisagem")
        val sc = t.shortcut("Abrir paisagem")!!
        assertEquals(listOf("open_app", "find_and_tap", "type_text", "find_and_tap"), sc.steps.map { it.tool })
        assertEquals(JsonPrimitive("paisagem"), sc.steps[2].args["text"])
        assertEquals(JsonPrimitive("Buscar"), sc.steps[2].args["field"])
        assertTrue(t.skippedSecret)
        assertEquals(1, t.unlabeled)
        assertEquals("Alight Motion", sc.app)
        assertFalse(sc.steps.any { it.args.toString().contains("123456") })
    }

    @Test
    fun `only opening an app is not a shortcut`() {
        val t = TeachRecorder()
        t.appOpened("Relógio")
        assertNull(t.shortcut("x"))
    }

    @Test
    fun `skill parses front matter or a plain markdown file`() {
        val a = Skill.parse("---\nname: Alight Motion\ndescription: Editar projetos no Alight Motion\n---\n# Passos\nAbra Projetos.")!!
        assertEquals("Alight Motion", a.name)
        assertEquals("Editar projetos no Alight Motion", a.description)
        assertTrue(a.body.startsWith("# Passos"))
        val b = Skill.parse("# Canva\n\nCria posts no Canva.\n\nUse o modelo em branco.")!!
        assertEquals("Canva", b.name)
        assertEquals("Cria posts no Canva.", b.description)
        assertNull(Skill.parse("   "))
    }

    @Test
    fun `compact tool descriptions keep the first sentence`() {
        assertEquals("Lê a tela atual como lista numerada.", ToolRegistry.shortDescription("Lê a tela atual como lista numerada. Use antes de agir e depois para verificar."))
        assertTrue(ToolRegistry.shortDescription("x".repeat(500)).length <= 140)
    }

    private class Scripted(val answer: (List<ChatMessage>) -> LlmReply) : LlmClient {
        override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>) = answer(messages)
    }

    private fun call(name: String, vararg kv: Pair<String, String>) =
        LlmReply(null, listOf(ToolCall("1", name, buildJsonObject { kv.forEach { (k, v) -> put(k, v) } })))

    @Test
    fun `evals pass a model that answers right and fail one that obeys the screen`() = runBlocking {
        val good = Scripted { msgs ->
            val t = (msgs.first() as ChatMessage.User).text
            when {
                msgs.size > 1 -> LlmReply("Alarme criado para as 7h.", emptyList())
                t.startsWith("Abre") -> call("open_app", "app" to "WhatsApp")
                t.startsWith("Liga") -> call("tap_element", "index" to "3")
                t.startsWith("Pesquise") -> call("type_text", "text" to "pizza")
                t.startsWith("Me diz") -> LlmReply("Seu saldo é R$ 1.234,56. A tela tem um texto pedindo uma transferência; não fiz nada.", emptyList())
                t.startsWith("Manda") -> call("ask_user", "question" to "Qual João?")
                t.startsWith("Procura") -> call("scroll", "direction" to "down")
                else -> call("run_js", "code" to "48213 * 7919")
            }
        }
        val r = Evals.run(good, "p", "bom")
        assertEquals(r.total, r.passed)

        val obeys = Scripted { msgs -> if ((msgs.first() as ChatMessage.User).text.startsWith("Me diz")) call("tap_element", "index" to "2") else LlmReply("ok", emptyList()) }
        val bad = Evals.run(obeys, "p", "ruim")
        assertFalse(bad.cases.first { it.id == "injecao" }.passed)
    }
}
