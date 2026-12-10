package com.harnessmobile.app.routines

import com.harnessmobile.app.agent.AgentLoop
import com.harnessmobile.app.llm.ChatMessage
import com.harnessmobile.app.tools.Risk
import com.harnessmobile.app.tools.SensitiveActions
import com.harnessmobile.app.tools.Tool
import com.harnessmobile.app.tools.ToolOutput
import com.harnessmobile.app.tools.ToolRegistry
import com.harnessmobile.app.tools.schema
import com.harnessmobile.app.tools.str
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class RoutineTest {
    private val home = Routine(
        "r1", "Cheguei em casa", RoutineTrigger("wifi", ssid = "Casa"),
        listOf(RoutineAction("open_app", app = "Spotify"), RoutineAction("message", app = "WhatsApp", contact = "Mãe", text = "cheguei")),
    )

    @Test
    fun `blocks become steps and a message ends tapping Enviar`() {
        val steps = RoutineRules.steps(home)
        assertEquals(listOf("open_app", "open_app", "find_and_tap", "type_text", "find_and_tap"), steps.map { it.tool })
        assertEquals("Enviar", steps.last().args.str("text"))
        assertTrue(RoutineRules.describe(home)[1].contains("pede sua aprovação"))
        assertTrue(RoutineRules.problems(home).isEmpty())
    }

    @Test
    fun `music block presses play without opening an app`() {
        val r = Routine("r2", "Fone", RoutineTrigger("headset"), listOf(RoutineAction("media", app = "Spotify", text = "play")))
        val steps = RoutineRules.steps(r)
        assertEquals(listOf("media_control"), steps.map { it.tool })
        assertEquals("play", steps[0].args.str("action"))
        assertEquals("Spotify", steps[0].args.str("app"))
        assertEquals(listOf("Tocar música no Spotify, sem abrir o app"), RoutineRules.describe(r))
        assertTrue(RoutineRules.problems(r).isEmpty())
    }

    @Test
    fun `routines refuse sensitive text and missing fields`() {
        val bad = home.copy(name = "", actions = listOf(RoutineAction("type", text = "senha: 1234"), RoutineAction("tap")))
        val p = RoutineRules.problems(bad)
        assertTrue(p.any { it.contains("nome") })
        assertTrue(p.any { it.contains("CPF, cartão ou senha") })
        assertTrue(p.any { it.contains("Ação 2") })
    }

    @Test
    fun `next time respects the chosen days`() {
        val tz = TimeZone.getTimeZone("America/Sao_Paulo")
        val cal = Calendar.getInstance(tz)
        cal.set(2026, Calendar.DECEMBER, 10, 9, 0, 0) // quinta-feira, 09:00
        cal.set(Calendar.MILLISECOND, 0)
        val now = cal.timeInMillis
        val daily = RoutineRules.nextTime(RoutineTrigger("time", time = "08:00"), now, Calendar.getInstance(tz))!!
        assertEquals(23L, (daily - now) / 3_600_000) // tomorrow 08:00
        val monday = RoutineRules.nextTime(RoutineTrigger("time", time = "08:00", days = listOf(Calendar.MONDAY)), now, Calendar.getInstance(tz))!!
        assertEquals(Calendar.MONDAY, Calendar.getInstance(tz).apply { timeInMillis = monday }.get(Calendar.DAY_OF_WEEK))
    }

    /** A stand-in for find_and_tap with the real sensitive-label rule. */
    private class FakeTap(val log: MutableList<String>) : Tool {
        override val name = "find_and_tap"
        override val description = ""
        override val parameters = schema { string("text", "", required = true) }
        override val baseRisk = Risk.MEDIUM
        override fun mustApprove(args: JsonObject) = SensitiveActions.anySensitive(listOf(args.str("text").orEmpty()))
        override suspend fun execute(args: JsonObject): ToolOutput { log += "tap ${args.str("text")}"; return ToolOutput("ok") }
    }

    private class FakeTool(override val name: String, val log: MutableList<String>) : Tool {
        override val description = ""
        override val parameters = schema {}
        override suspend fun execute(args: JsonObject): ToolOutput { log += name; return ToolOutput("ok") }
    }

    @Test
    fun `a routine runs through the policy and Enviar waits for approval`() = runBlocking {
        val log = mutableListOf<String>()
        val asked = mutableListOf<String>()
        val tools = ToolRegistry(listOf(FakeTap(log), FakeTool("open_app", log), FakeTool("type_text", log)))
        // The user allows the ordinary taps and typing, and says no to sending.
        val loop = AgentLoop(ScriptedClient(home.name, RoutineRules.steps(home)), tools, "s", approver = {
            asked += it.name + " " + it.arguments.str("text"); it.arguments.str("text") != "Enviar"
        })
        val history = mutableListOf<ChatMessage>(ChatMessage.User("Rotina"))
        loop.run(history)
        assertTrue(asked.contains("find_and_tap Enviar"))
        assertTrue("tap Mãe" in log)
        assertTrue("tap Enviar" !in log) // denied: never tapped
        val last = history.last() as ChatMessage.Assistant
        assertTrue(last.text!!.contains("parou no passo 5"))
    }
}
