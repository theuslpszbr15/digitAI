package com.harnessmobile.app.agent

import com.harnessmobile.app.data.VisualMemory
import com.harnessmobile.app.data.VisualMemoryStore
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class StoreAndVisualMemoryTest {
    private fun sc(vararg steps: ShortcutStep) = Shortcut("x", "x", "", steps.toList(), source = "loja", trusted = false)
    private fun type(text: String, field: String? = null) = ShortcutStep("type_text", buildJsonObject { put("text", text); field?.let { put("field", it) } })
    private val open = ShortcutStep("open_app", buildJsonObject { put("app", "Spotify") })

    @Test
    fun `imported shortcuts never type CPF, cards, passwords or PINs`() {
        assertNotNull(ShortcutRules.sanitize(sc(open, type("lo-fi para estudar", "Buscar"))))
        assertNull(ShortcutRules.sanitize(sc(open, type("529.982.247-25"))))
        assertNull(ShortcutRules.sanitize(sc(open, type("4111 1111 1111 1111"))))
        assertNull(ShortcutRules.sanitize(sc(open, type("qualquer", "Senha"))))
        assertNull(ShortcutRules.sanitize(sc(open, type("4821")))) // a bare PIN
        assertNull(ShortcutRules.sanitize(sc(ShortcutStep("shell", buildJsonObject { put("cmd", "rm") }))))
    }

    @Test
    fun `importing a file keeps only the safe shortcuts`() {
        val dir = Files.createTempDirectory("sc").toFile()
        val store = ShortcutStore(java.io.File(dir, "s.json"))
        val good = Shortcut("a", "Spotify", "", listOf(open, type("lo-fi", "Buscar")))
        val bad = Shortcut("b", "Banco", "", listOf(open, type("529.982.247-25")))
        val json = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Shortcut.serializer()), listOf(good, bad))
        assertEquals(1, store.importJson(json))
        assertEquals(listOf("Spotify"), store.all.value.map { it.name })
    }

    @Test
    fun `visual memories are made only when the user asks, and found by their words`() {
        assertTrue(VisualMemoryStore.userAsked("lembra desse preço"))
        assertTrue(VisualMemoryStore.userAsked("guarda onde eu parei nesse app"))
        assertFalse(VisualMemoryStore.userAsked("abre o spotify"))
        val all = listOf(
            VisualMemory("1", "Fone JBL a R$ 299", "Chrome", "Ofertas", 1),
            VisualMemory("2", "Episódio 4 da série", "Netflix", "", 2),
        )
        assertEquals("1", VisualMemoryStore.rank(all, "quanto era o fone?").first().id)
        assertEquals("2", VisualMemoryStore.rank(all, "onde parei na netflix").first().id)
    }

    @Test
    fun `visual memory store deletes the picture with the entry`() {
        val dir = Files.createTempDirectory("vm").toFile()
        val store = VisualMemoryStore(dir)
        val m = store.add("preço", "Chrome", "", byteArrayOf(1, 2), byteArrayOf(3))
        assertNotNull(store.image(m.id))
        store.delete(m.id)
        assertNull(store.image(m.id))
        assertTrue(store.all.value.isEmpty())
    }
}
