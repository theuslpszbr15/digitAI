package com.harnessmobile.app.agent

import com.harnessmobile.app.data.AppSettings
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.llm.ProviderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RouterCostExportTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun p(id: String, priceIn: Double = 0.0, priceOut: Double = 0.0) =
        ProviderConfig(id, id, ProviderKind.OPENAI_COMPATIBLE, "https://x/v1", "m-$id", false, priceIn = priceIn, priceOut = priceOut)

    @Test
    fun `short one-step requests go to the simple model, the rest stay on the active one`() {
        assertTrue(ModelRouter.isSimple("Ligue a lanterna", false, false))
        assertTrue(ModelRouter.isSimple("Que horas são?", false, false))
        assertFalse(ModelRouter.isSimple("Preencha o formulário de cadastro", false, false))
        assertFalse(ModelRouter.isSimple("Abra o WhatsApp e depois mande oi e marque a reunião", false, false))
        assertFalse(ModelRouter.isSimple("Ligue a lanterna", hasImages = true, plan = false))

        val s = AppSettings(providers = listOf(p("forte"), p("barato")), activeProviderId = "forte", routerSimpleProviderId = "barato")
        assertEquals("barato", ModelRouter.pick(s, "Abra o YouTube", false, false) { true }?.id)
        assertNull(ModelRouter.pick(s, "Pesquise e compare três celulares", false, false) { true })
        assertNull("no key, no routing", ModelRouter.pick(s, "Abra o YouTube", false, false) { false })
        assertNull(ModelRouter.pick(s.copy(routerSimpleProviderId = null), "Abra o YouTube", false, false) { true })
    }

    @Test
    fun `cost comes from the provider's price per million tokens, and is zero without a price`() {
        assertEquals(0.0, ModelRouter.costUsd(p("local"), 500_000, 10_000), 0.0)
        assertEquals(0.5 + 0.2, ModelRouter.costUsd(p("pago", priceIn = 1.0, priceOut = 20.0), 500_000, 10_000), 1e-9)
    }

    @Test
    fun `export leaves keys behind and import only adds conversations that are not here yet`() {
        val a = ConversationStore(tmp.newFolder("a"))
        a.save(Conversation("c1", "Chave", 1, 2, history = listOf(ChatMessage.User("minha chave é gsk_ABCDEFGHIJKLMNOPQRSTUV e o token Bearer abcdefghijklmnopqrstuvwx"))))
        a.save(Conversation("c2", "Outra", 1, 3))
        val file = a.exportAll()
        assertFalse(file.contains("gsk_ABCDEFGHIJKLMNOPQRSTUV"))
        assertFalse(file.contains("abcdefghijklmnopqrstuvwx"))
        assertTrue(file.contains("[chave removida]"))

        val b = ConversationStore(tmp.newFolder("b"))
        b.save(Conversation("c2", "Local", 1, 9))
        assertEquals(1, b.importAll(file))
        assertEquals("Local", b.load("c2")!!.title)
        assertEquals(0, b.importAll(file))
        assertTrue(runCatching { b.importAll("""{"format":"outra coisa"}""") }.isFailure)
    }
}
