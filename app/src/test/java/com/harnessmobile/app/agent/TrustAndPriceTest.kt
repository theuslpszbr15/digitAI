package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.tools.Risk
import com.harnessmobile.app.tools.Tool
import com.harnessmobile.app.tools.ToolOutput
import com.harnessmobile.app.tools.schema
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustAndPriceTest {
    private class Tapper(var label: String?) : Tool {
        override val name = "tap_element"
        override val description = ""
        override val parameters = schema {}
        override val baseRisk = Risk.MEDIUM
        override fun targetLabel(args: JsonObject) = label
        override suspend fun execute(args: JsonObject) = ToolOutput("")
    }

    private val args = buildJsonObject {}

    private fun engine(pkg: String, screen: () -> String) = PolicyEngine(
        confirmOptional = false, foregroundPackage = { pkg }, trustedApps = { setOf(pkg) }, screenKey = screen,
    )

    @Test
    fun `trusted app runs five labeled taps then asks again`() {
        val p = engine("com.whatsapp") { "s1" }
        val tool = Tapper("Abrir")
        repeat(PolicyEngine.TRUST_BURST) { assertEquals(Decision.Allow, p.decide(tool, args)) }
        assertTrue(p.decide(tool, args) is Decision.Ask)
    }

    @Test
    fun `trust lapses on a new screen and on blind taps`() {
        var screen = "s1"
        val p = engine("com.whatsapp") { screen }
        assertEquals(Decision.Allow, p.decide(Tapper("Abrir"), args))
        screen = "s2"
        assertTrue((p.decide(Tapper("Abrir"), args) as Decision.Ask).reason.contains("tela mudou"))
        assertTrue((engine("com.whatsapp") { "s1" }.decide(Tapper(null), args) as Decision.Ask).reason.contains("rótulo"))
    }

    @Test
    fun `banks shops and mail are never trusted`() {
        assertTrue(SensitiveApps.isSensitive("com.nu.production"))
        assertTrue(SensitiveApps.isSensitive("com.google.android.gm"))
        assertTrue(SensitiveApps.isSensitive("br.com.meubanco.app"))
        assertFalse(SensitiveApps.isSensitive("com.whatsapp"))
        assertFalse(SensitiveApps.isSensitive("com.android.display"))
        assertTrue(SensitiveApps.isBank("com.itau.personnalite"))
        assertTrue(SensitiveApps.isBank("br.com.meubanco.app"))
        assertFalse(SensitiveApps.isBank("com.google.android.gm"))
        assertTrue(engine("com.nu.production") { "s" }.decide(Tapper("Ver"), args) is Decision.Ask)
    }

    @Test
    fun `a screenshot to the gallery always waits for the user`() {
        val key = com.harnessmobile.app.tools.phoneTools().first { it.name == "press_key" }
        val shot = buildJsonObject { put("key", kotlinx.serialization.json.JsonPrimitive("screenshot_to_gallery")) }
        assertEquals(Risk.HIGH, key.risk(shot))
        assertEquals(Risk.LOW, key.risk(buildJsonObject { put("key", kotlinx.serialization.json.JsonPrimitive("back")) }))
    }

    @Test
    fun `price zero falls back to a known list price or disables the money limit`() {
        val base = ProviderConfig(id = "x", name = "x", baseUrl = "https://x", model = "gpt-4o-mini", kind = com.harnessmobile.app.llm.ProviderKind.OPENAI_COMPATIBLE, vision = false)
        assertEquals(0.15 to 0.60, ModelRouter.priceFor(base))
        assertNull(ModelRouter.priceFor(base.copy(model = "nvidia/nemotron-3.5")))
        assertEquals(1.0 to 2.0, ModelRouter.priceFor(base.copy(model = "nvidia/nemotron", priceIn = 1.0, priceOut = 2.0)))
    }
}
