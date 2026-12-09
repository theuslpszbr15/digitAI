package com.harnessmobile.app.agent

import com.harnessmobile.app.tools.Risk
import com.harnessmobile.app.tools.Tool
import com.harnessmobile.app.tools.ToolOutput
import com.harnessmobile.app.tools.schema
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyEngineTest {
    private class T(
        override val name: String,
        override val baseRisk: Risk = Risk.LOW,
        private val must: Boolean = false,
        private val optional: Boolean = false,
        private val block: String? = null,
    ) : Tool {
        override val description = ""
        override val parameters = schema {}
        override fun mustApprove(args: JsonObject) = must
        override fun needsApproval(args: JsonObject) = optional
        override fun blockReason(args: JsonObject) = block
        override suspend fun execute(args: JsonObject) = ToolOutput("")
    }

    private val none = JsonObject(emptyMap())

    @Test
    fun `low runs alone, medium asks once per task, high asks every time`() {
        val p = PolicyEngine()
        assertEquals(Decision.Allow, p.decide(T("read_screen"), none))
        val tap = T("tap_element", Risk.MEDIUM)
        assertTrue(p.decide(tap, none) is Decision.Ask)
        p.approved(tap, none)
        assertEquals(Decision.Allow, p.decide(tap, none))
        val send = T("find_and_tap", must = true)
        repeat(2) { assertTrue(p.decide(send, none) is Decision.Ask); p.approved(send, none) }
        // A new task starts asking again.
        assertTrue(PolicyEngine().decide(tap, none) is Decision.Ask)
    }

    @Test
    fun `turning confirmations off never lifts high risk`() {
        val p = PolicyEngine(confirmOptional = false)
        assertEquals(Decision.Allow, p.decide(T("close_all_apps", optional = true), none))
        assertTrue(p.decide(T("shell", must = true), none) is Decision.Ask)
    }

    @Test
    fun `unattended runs may tap and type but never do what needs approval`() {
        val p = PolicyEngine(unattended = true)
        assertEquals(Decision.Allow, p.decide(T("tap_element", Risk.MEDIUM), none))
        assertTrue(p.decide(T("pay", must = true), none) is Decision.Block)
        assertTrue(p.decide(T("mcp_x", optional = true), none) is Decision.Block)
    }

    @Test
    fun `always in this app covers typing and tapping there, never sensitive actions or other apps`() {
        var front = "com.whatsapp"
        val p = PolicyEngine(confirmOptional = false, foregroundPackage = { front }, trustedApps = { setOf("com.whatsapp") })
        val labeled = object : com.harnessmobile.app.tools.Tool by T("type_text", Risk.MEDIUM) {
            override fun targetLabel(args: JsonObject) = "Mensagem"
        }
        assertEquals(Decision.Allow, p.decide(labeled, none))
        // Without a visible label the trust does not apply (blind action).
        assertTrue(p.decide(T("type_text", Risk.MEDIUM), none) is Decision.Ask)
        assertTrue(p.decide(T("tap_element", must = true), none) is Decision.Ask)
        front = "com.nu.production"
        assertTrue(p.decide(T("type_text", Risk.MEDIUM), none) is Decision.Ask)
    }

    @Test
    fun `blocked apps cannot be opened nor acted on`() {
        var front = "com.banco.real"
        val p = PolicyEngine(blockedApps = setOf("com.banco.real"), foregroundPackage = { front }, packageFor = { if (it == "Banco") "com.banco.real" else null })
        assertTrue(p.decide(T("read_screen"), none) is Decision.Block)
        assertEquals(Decision.Allow, p.decide(T("press_key"), JsonObject(mapOf("key" to JsonPrimitive("home")))))
        assertTrue(p.decide(T("press_key"), JsonObject(mapOf("key" to JsonPrimitive("enter")))) is Decision.Block)
        assertTrue(p.decide(T("open_app"), JsonObject(mapOf("app" to JsonPrimitive("Banco")))) is Decision.Block)
        front = "com.notas"
        assertEquals(Decision.Allow, p.decide(T("read_screen"), none))
    }

    @Test
    fun `step by step asks even for low risk, and a tool can refuse its own arguments`() {
        assertTrue(PolicyEngine(stepwise = true).decide(T("read_screen"), none) is Decision.Ask)
        assertEquals(Decision.Block("fora"), PolicyEngine().decide(T("open_app", block = "fora"), none))
    }
}
