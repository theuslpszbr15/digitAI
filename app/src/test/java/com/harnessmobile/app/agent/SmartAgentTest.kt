package com.harnessmobile.app.agent

import com.harnessmobile.app.data.AppSettings
import com.harnessmobile.app.data.Backup
import com.harnessmobile.app.data.BackupFile
import com.harnessmobile.app.data.Lesson
import com.harnessmobile.app.data.LessonRules
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.llm.ProviderKind
import com.harnessmobile.app.routines.Routine
import com.harnessmobile.app.routines.RoutineTrigger
import com.harnessmobile.app.tools.CreateRoutine
import com.harnessmobile.app.tools.ScreenVision
import com.harnessmobile.app.tools.ToolException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartAgentTest {
    @Test
    fun `a canvas screen with almost nothing labelled is blind, a normal app is not`() {
        val canvas = """
            Tela 1080x2400
            == Janela [app] pacote=com.alightcreative.motion
              [0] FrameLayout @(540,1200) clicável
              [1] ImageView desc="Voltar" @(60,120) clicável
            == Janela [sistema] pacote=com.android.systemui
              [2] TextView "12:30" @(80,20)
              [3] TextView "Wi-Fi" @(900,20)
              [4] TextView "Bateria" @(1000,20)
        """.trimIndent()
        assertTrue(ScreenVision.blind(canvas))
        val normal = """
            == Janela [app] pacote=com.whatsapp
              [0] TextView "Conversas" @(100,200)
              [1] TextView "Maria" @(300,400) clicável
              [2] EditText dica="Pesquisar" @(500,150) editável
              [3] ImageButton desc="Nova conversa" @(900,2200) clicável
        """.trimIndent()
        assertFalse(ScreenVision.blind(normal))
    }

    @Test
    fun `corrections are recognised and turned into one lesson per app`() {
        listOf("não, é o outro botão", "Tá errado", "na verdade é a camada de cima", "faltou o céu", "não funcionou").forEach { assertTrue(it, LessonRules.isCorrection(it)) }
        listOf("abre o spotify", "nota de 10 reais", "naoexiste").forEach { assertFalse(it, LessonRules.isCorrection(it)) }
        assertEquals("Alight Motion" to "para criar camada toque no + embaixo", LessonRules.parse("- Alight Motion: para criar camada toque no + embaixo."))
        assertEquals("geral", LessonRules.parse("Sempre confira a tela depois de enviar")?.first)
        assertNull(LessonRules.parse("NADA"))
        assertNull(LessonRules.parse("Banco: a senha é 1234 5678 9012 3456"))
    }

    @Test
    fun `lessons follow the app the request names or the app in front`() {
        val all = listOf(Lesson("1", "Alight Motion", "use o + embaixo", 1), Lesson("2", "WhatsApp", "o campo é Mensagem", 2), Lesson("3", "geral", "confira antes de enviar", 3))
        assertEquals(listOf("3", "1"), LessonRules.relevant(all, "continua a paisagem no alight motion", null).map { it.id })
        assertEquals(listOf("3", "2"), LessonRules.relevant(all, "manda oi pra ela", "WhatsApp").map { it.id })
    }

    private fun shortcut(id: String, text: String, source: String = "auto", seen: Int = 1, offered: Boolean = false) = Shortcut(
        id, "Abrir paisagem", "Alight Motion",
        listOf(
            ShortcutStep("open_app", buildJsonObject { put("app", "Alight Motion") }),
            ShortcutStep("wait", buildJsonObject { put("seconds", 2) }),
            ShortcutStep("find_and_tap", buildJsonObject { put("text", "Paisagem") }),
            ShortcutStep("type_text", buildJsonObject { put("text", text); put("field", "Título") }),
        ),
        source = source, seen = seen, offered = offered,
    )

    @Test
    fun `the same route three times is offered once, ignoring what was typed`() {
        val a = shortcut("a", "céu", seen = 2)
        val b = shortcut("b", "estrelas")
        assertEquals(ShortcutRules.pathKey(a), ShortcutRules.pathKey(b))
        assertEquals(3, ShortcutRules.offer(listOf(a, b), b))
        assertNull(ShortcutRules.offer(listOf(shortcut("a", "céu"), b), b))
        assertNull(ShortcutRules.offer(listOf(a, b.copy(offered = true)), b.copy(offered = true)))
        assertNull(ShortcutRules.offer(listOf(a.copy(source = "usuário"), b), b))
    }

    @Test
    fun `promoting keeps one named shortcut for the route`() {
        val file = java.io.File.createTempFile("shortcuts", ".json").apply { delete() }
        try {
            val store = ShortcutStore(file)
            store.save(shortcut("a", "céu"))
            store.save(shortcut("b", "estrelas"))
            val merged = store.save(shortcut("c", "estrelas"))
            assertEquals(2, merged.seen)
            store.promote(merged.id, "Paisagem no Alight")
            val left = store.all.value
            assertEquals(1, left.size)
            assertEquals("Paisagem no Alight", left[0].name)
            assertEquals("usuário", left[0].source)
            assertNull(ShortcutRules.offer(left, left[0]))
        } finally { file.delete() }
    }

    @Test
    fun `a routine said in words becomes paused blocks`() {
        val args = buildJsonObject {
            put("name", "Fone = música"); put("trigger", "headset")
            putJsonArray("actions") { addJsonObject { put("kind", "media"); put("app", "Spotify") }; addJsonObject { put("kind", "voar") } }
        }
        val r = CreateRoutine.build(args)
        assertFalse(r.enabled)
        assertEquals("headset", r.trigger.kind)
        assertEquals(1, r.actions.size)
        assertEquals("play", r.actions[0].text)
        val timed = CreateRoutine.build(buildJsonObject {
            put("name", "Bom dia"); put("trigger", "time"); put("time", "7:05")
            putJsonArray("days") { add(JsonPrimitive("seg")); add(JsonPrimitive("Sábado")); add(JsonPrimitive("2")) }
            putJsonArray("actions") { addJsonObject { put("kind", "open_app"); put("app", "Spotify") } }
        })
        assertEquals("07:05", timed.trigger.time)
        assertEquals(listOf(2, 7), timed.trigger.days)
        val failed = runCatching { CreateRoutine.build(buildJsonObject { put("name", "x"); put("trigger", "lua"); putJsonArray("actions") {} }) }
        assertTrue(failed.exceptionOrNull() is ToolException)
    }

    @Test
    fun `backups leave secrets out, and restoring adds without turning routines on`() {
        val provider = ProviderConfig("p1", "DeepSeek", ProviderKind.OPENAI_COMPATIBLE, "https://api.deepseek.com/v1", "deepseek-v4", vision = true,
            headers = mapOf("Authorization" to "Bearer sk-123", "X-Title" to "Digit"))
        val mine = AppSettings(providers = listOf(provider), integrations = listOf("github"), cloudEmail = "eu@x.com",
            routines = listOf(Routine("r1", "Fone", RoutineTrigger("headset"), emptyList(), enabled = true)))
        val text = Backup.encode(Backup.build(mine, emptyList(), listOf("Prefere Spotify"), listOf(Lesson("l", "WhatsApp", "o campo é Mensagem")), "0.20.0", 1))
        assertFalse(text.contains("sk-123"))
        assertFalse(text.contains("eu@x.com"))
        assertFalse(text.contains("github"))
        val back = Backup.decode(text)
        assertEquals(mapOf("X-Title" to "Digit"), back.settings.providers[0].headers)
        val other = AppSettings(providers = listOf(provider.copy(id = "p2", name = "Groq")), cloudEmail = "outro@x.com", integrations = listOf("notion"))
        val merged = Backup.merge(other, back)
        assertEquals(setOf("p1", "p2"), merged.providers.map { it.id }.toSet())
        assertFalse(merged.routines.single().enabled)
        assertEquals("outro@x.com", merged.cloudEmail)
        assertEquals(listOf("notion"), merged.integrations)
        assertTrue(runCatching { Backup.decode("""{"format":"outra-coisa"}""") }.isFailure)
        assertEquals(BackupFile.FORMAT, back.format)
    }
}
