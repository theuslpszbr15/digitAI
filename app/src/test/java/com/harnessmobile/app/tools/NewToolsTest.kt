package com.harnessmobile.app.tools

import com.harnessmobile.app.data.MemoryStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NewToolsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `edits apply atomically and reject missing or ambiguous text`() {
        assertEquals("a X c Y", applyEdits("a b c d", listOf("b" to "X", "d" to "Y")))
        assertEquals("Edição 1: oldText não encontrado", runCatching { applyEdits("abc", listOf("z" to "y")) }.exceptionOrNull()!!.message!!.substringBefore("."))
        assertTrue(runCatching { applyEdits("aa", listOf("a" to "b")) }.exceptionOrNull()!!.message!!.contains("mais de uma vez"))
    }

    @Test
    fun `glob matches names and nested paths`() {
        assertTrue(globToRegex("*.md").matches("notas.md"))
        assertFalse(globToRegex("*.md").matches("dir/notas.md"))
        assertTrue(globToRegex("**/*.py").matches("a/b/c.py"))
        assertTrue(globToRegex("nota?.txt").matches("nota1.txt"))
    }

    @Test
    fun `html becomes readable text without scripts`() {
        val html = """
            <html><head><title>Clima &amp; Tempo</title><style>p{}</style></head>
            <body><script>alert(1)</script><h1>São Paulo</h1><p>Máxima de 28&deg; &#8211; chuva</p><ul><li>Seg</li><li>Ter</li></ul></body></html>
        """.trimIndent()
        assertEquals("Clima & Tempo", HtmlText.title(html))
        val text = HtmlText.toText(html)
        assertFalse(text.contains("alert"))
        assertTrue(text.contains("São Paulo\nMáxima de 28&deg; – chuva\nSeg\nTer"))
    }

    @Test
    fun `duckduckgo results are unwrapped and ads skipped`() {
        val html = """
            <a rel="nofollow" class="result__a" href="https://duckduckgo.com/y.js?ad=1">Anúncio</a>
            <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fpt.wikipedia.org%2Fwiki%2FAndroid&amp;rut=x">Android – <b>Wikipédia</b></a>
            <a class="result__snippet" href="#">Sistema operacional <b>móvel</b></a>
            <a rel="nofollow" class="result__a" href="https://developer.android.com/">Android Developers</a>
        """.trimIndent()
        val results = DuckDuckGo.parse(html, 5)
        assertEquals(listOf("https://pt.wikipedia.org/wiki/Android", "https://developer.android.com/"), results.map { it.url })
        assertEquals("Android – Wikipédia", results[0].title)
    }

    @Test
    fun `memory dedupes and survives reload`() {
        val file = tmp.newFile("memory.json")
        val store = MemoryStore(file)
        val fact = store.add("Prefere o Chrome")
        store.add("prefere o chrome")
        assertEquals(1, store.facts.value.size)
        assertEquals(listOf("Prefere o Chrome"), MemoryStore(file).facts.value.map { it.text })
        assertTrue(store.remove(fact.id))
        assertTrue(MemoryStore(file).facts.value.isEmpty())
    }

    @Test
    fun `todo and ask_user go through the session hooks`() = runTest {
        val hooks = object : AgentHooks {
            var asked: Pair<String, List<String>>? = null
            override suspend fun ask(question: String, options: List<String>): String { asked = question to options; return "Maria" }
            override fun notify(title: String, text: String) = Unit
            override var todos: List<Todo> = emptyList()
            override val memory = MemoryStore(tmp.newFile("m.json"))
        }
        val tools = agentTools(hooks).associateBy { it.name }
        tools["todo"]!!.execute(args("action" to JsonPrimitive("add"), "text" to JsonPrimitive("Abrir WhatsApp")))
        tools["todo"]!!.execute(args("action" to JsonPrimitive("add"), "text" to JsonPrimitive("Enviar mensagem")))
        val out = tools["todo"]!!.execute(args("action" to JsonPrimitive("toggle"), "id" to JsonPrimitive(1)))
        assertEquals("[x] 1. Abrir WhatsApp\n[ ] 2. Enviar mensagem", out.text)

        val answer = tools["ask_user"]!!.execute(
            args("question" to JsonPrimitive("Qual contato?"), "options" to JsonArray(listOf(JsonPrimitive("Maria"), JsonPrimitive("João")))),
        )
        assertEquals("Qual contato?" to listOf("Maria", "João"), hooks.asked)
        assertEquals("Resposta do usuário: Maria", answer.text)
    }

    private fun args(vararg pairs: Pair<String, kotlinx.serialization.json.JsonElement>) = JsonObject(mapOf(*pairs))
}
