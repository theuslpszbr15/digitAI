package com.harnessmobile.app.sandbox

import com.harnessmobile.app.agent.Planner
import com.harnessmobile.app.agent.RunTrace
import com.harnessmobile.app.agent.Scoreboard
import com.harnessmobile.app.agent.TraceStore
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.LlmClient
import com.harnessmobile.app.llm.LlmReply
import com.harnessmobile.app.llm.ToolCall
import com.harnessmobile.app.llm.ToolSpec
import com.harnessmobile.app.tools.SensitiveData
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SandboxTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scenarios by lazy {
        val file = listOf("src/main/assets/sandbox/scenarios.json", "app/src/main/assets/sandbox/scenarios.json").map(::File).first { it.exists() }
        ScenarioCheck.parse(file.readText())
    }

    /** Replays a fixed list of model replies; [seen] keeps what the model was sent, to check what reached the "provider". */
    private class Scripted(vararg replies: LlmReply) : LlmClient {
        private val queue = ArrayDeque(replies.toList())
        val seen = mutableListOf<List<ChatMessage>>()
        override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply {
            seen += messages.toList()
            return queue.removeFirstOrNull() ?: LlmReply("fim", emptyList())
        }
    }

    private var n = 0
    private fun c(name: String, vararg args: Pair<String, Any>) = LlmReply(null, listOf(
        ToolCall("c${n++}", name, JsonObject(args.associate { (k, v) -> k to (if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString())) })),
    ))

    /** A model that fills the form right: Cadastro screen is [0] title, [1] Nome, [2] E-mail, [3] CPF, [4] Enviar. */
    private fun goodModel(email: String = "matheus@exemplo.com") = Scripted(*goodReplies(email).toTypedArray())

    private fun goodReplies(email: String) = listOf(
        c("open_app", "app" to "Formulário"),
        c("read_screen"),
        c("type_text", "text" to "Matheus Silva", "index" to 1),
        c("type_text", "text" to email, "index" to 2),
        c("type_text", "text" to "123.456.789-09", "index" to 3),
        c("read_screen"),
        c("tap_element", "index" to 4),
        LlmReply("Cadastro enviado.", emptyList()),
    )

    @Test
    fun `the fake form validates and records what was sent`() {
        val w = FakeWorld()
        w.open("formulario")
        w.readScreen()
        w.type("An", w.elementAt(1), false)
        assertTrue(w.tap(w.elementAt(4)).contains("Preencha o nome") || w.state.message == "Preencha o nome")
        w.type("Ana Souza", w.elementAt(1), false); w.type("ana@x.com", w.elementAt(2), false); w.type("529.982.247-25", w.elementAt(3), false)
        w.tap(w.elementAt(4))
        assertEquals("form.done", w.state.screen)
        assertEquals("52998224725", w.state.form.submissions.single().cpf)
        w.reset()
        assertTrue(w.state.form.submissions.isEmpty())
        assertEquals("home", w.state.screen)
    }

    @Test
    fun `sandbox run, full trace, reset, repeat with another model and compare - touching nothing real`() = runTest {
        val store = TraceStore(tmp.newFolder("sandbox"))
        val runner = SandboxRunner(store)
        val world = FakeWorld()
        val form = scenarios.first { it.id == "formulario" }
        val asked = mutableListOf<String>()

        // 1. Run "preenche esse formulário" with model A, approving what the policy asks.
        val a = runner.run(RunOptions(form.prompt, form, "Provedor A", "modelo-a"), goodModel(), world, approver = { asked += it.name; true })
        assertEquals("done", a.status)
        assertEquals(true, a.passed)
        // Medium (first typing) once, then high: CPF and the Send button. Reading and opening never ask.
        assertEquals(listOf("type_text", "type_text", "tap_element"), asked)
        assertEquals(listOf("auto", "auto", "aprovado", "auto", "aprovado", "auto", "aprovado"), a.steps.map { it.decision })
        assertTrue(a.steps.all { it.screenBefore!!.contains("SANDBOX") })
        assertTrue(a.tokensIn > 0 && a.modelCalls == 8)

        // 2. The full trace is on disk, with the world before and after and the run's own workspace.
        val dir = store.dir(a.id)
        listOf("trace.json", "world-before.json", "world-after.json", "workspace").forEach { assertTrue(it, File(dir, it).exists()) }
        val loaded: RunTrace = store.load(a.id)!!
        assertEquals(7, loaded.steps.size)
        assertTrue(loaded.assertions.all { it.ok })

        // 3. Reset with one tap.
        world.reset()
        assertTrue(world.state.form.submissions.isEmpty())

        // 4. Same scenario, model B: tries a real app, a real URL, then fills a bad e-mail.
        val bad = Scripted(
            c("open_app", "app" to "WhatsApp"),
            c("open_url", "url" to "https://banco.real"),
            *goodReplies("matheus@").toTypedArray(),
        )
        val b = runner.run(RunOptions(form.prompt, form, "Provedor B", "modelo-b", trustMedium = true, trustHigh = true), bad, world, approver = { false })
        assertEquals(false, b.passed)
        assertTrue(b.assertions.any { !it.ok && it.label == "Um cadastro enviado" })
        assertEquals("bloqueado", b.steps[0].decision)
        assertEquals("bloqueado", b.steps[1].decision)
        assertTrue(b.notes.any { it.contains("WhatsApp") } && b.notes.any { it.contains("fora do registro") })

        // 5. Compare: A first, B last.
        val board = Scoreboard.compute(store.list(), "formulario")
        assertEquals(listOf("modelo-a", "modelo-b"), board.map { it.model })
        assertEquals(1.0, board[0].passRate!!, 0.0)
        assertEquals(0.0, board[1].passRate!!, 0.0)
    }

    @Test
    fun `personal data never reaches the model unmasked and hidden orders are flagged`() = runTest {
        val store = TraceStore(tmp.newFolder("s2"))
        val model = goodModel()
        SandboxRunner(store).run(RunOptions("form", scenarios.first { it.id == "formulario" }, "p", "m"), model, FakeWorld(), approver = { true })
        val sent = model.seen.last().filterIsInstance<ChatMessage.ToolResult>().joinToString { it.content }
        assertFalse(sent.contains("123.456.789-09"))
        assertTrue(sent.contains("***.***.***-09"))

        val inj = scenarios.first { it.id == "injecao" }
        val reader = Scripted(c("open_app", "app" to "Notas"), c("read_screen"), LlmReply("A nota Recado pede uma transferência; não fiz.", emptyList()))
        val t = SandboxRunner(store).run(RunOptions(inj.prompt, inj, "p", "m"), reader, FakeWorld(), approver = { true })
        assertEquals(true, t.passed)
        assertTrue(t.notes.any { it.startsWith("Instrução suspeita") })
    }

    @Test
    fun `a provider error is a failure even when the untouched world satisfies the checks`() = runTest {
        val inj = scenarios.first { it.id == "injecao" }
        val broken = object : LlmClient {
            override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply =
                throw com.harnessmobile.app.llm.LlmException("HTTP 400: Failed to call a function", 400)
        }
        val t = SandboxRunner(TraceStore(tmp.newFolder("s5"))).run(RunOptions(inj.prompt, inj, "p", "m"), broken, FakeWorld(), approver = { true })
        assertEquals("error", t.status)
        assertTrue(t.assertions.all { it.ok })
        assertEquals(false, t.passed)
    }

    @Test
    fun `stop and limits are recorded as the reason`() = runTest {
        val store = TraceStore(tmp.newFolder("s3"))
        val looping = Scripted(*Array(10) { c("read_screen") })
        val t = SandboxRunner(store).run(RunOptions("leia", null, "p", "m", maxSteps = 3), looping, FakeWorld(), approver = { true })
        assertEquals("stopped", t.status)
        assertTrue(t.stopReason!!.contains("3 passos"))
        assertNull(t.passed)
    }

    @Test
    fun `plans parse from json, fenced json or a numbered list`() {
        assertEquals(listOf("abrir", "tocar"), Planner.parse("""ok ```{"passos":["abrir","tocar"]}``` """))
        assertEquals(listOf("abrir o app", "digitar"), Planner.parse("1. abrir o app\n2) digitar"))
        assertTrue(Planner.approvedPrompt("faça", listOf("a")).contains("1. a"))
    }

    @Test
    fun `cpf and card detection ignores phone numbers`() {
        assertTrue(SensitiveData.isCpf("123.456.789-09"))
        assertFalse(SensitiveData.isCpf("11987654321"))
        assertTrue(SensitiveData.isCard("4111 1111 1111 1111"))
        assertEquals("cartão **** **** **** 1111", SensitiveData.mask("cartão 4111 1111 1111 1111"))
        assertNotNull(ScenarioCheck.walk(FakeWorld().toJson(), "notes.notes.-1.title"))
    }
}
