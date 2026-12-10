package com.harnessmobile.app.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class CostDashboardTest {
    private val tz = TimeZone.getTimeZone("America/Sao_Paulo")
    private fun at(day: Int, month: Int = 12) = Calendar.getInstance(tz).apply { clear(); set(2026, month - 1, day, 12, 0) }.timeInMillis
    private fun run(id: String, model: String, cost: Double, verdict: String?, day: Int = 5, month: Int = 12, real: Boolean = true) =
        RunSummary(id, "p", if (model.startsWith("gpt")) "OpenAI" else "DeepSeek", model, at(day, month), 1000, 3, 10_000, "done", null, verdict, cost, null, real)

    private val runs = buildList {
        repeat(5) { add(run("a$it", "gpt-5.1", 0.20, if (it < 4) "ok" else "wrong")) } // 80%
        repeat(5) { add(run("b$it", "deepseek-v4", 0.02, if (it < 4) "ok" else "wrong")) } // 80%, 10x cheaper
        add(run("old", "gpt-5.1", 9.0, null, month = 11)) // other month
    }

    @Test
    fun `month totals and per-model rows only count that month`() {
        val m = CostDashboard.build(runs, 2026, 12, 0.3, 1.0, "OpenAI · gpt-5.1", cal = Calendar.getInstance(tz))
        assertEquals(1.1, m.totalUsd, 0.0001)
        assertEquals(listOf("gpt-5.1", "deepseek-v4"), m.models.map { it.model })
        assertEquals(0.8, m.models[0].successRate!!, 0.0001)
    }

    @Test
    fun `suggests the cheaper model only with evidence that it does as well`() {
        val m = CostDashboard.build(runs, 2026, 12, 0.0, 0.0, "OpenAI · gpt-5.1", cal = Calendar.getInstance(tz))
        val s = assertNotNull(m.suggestion).let { m.suggestion!! }
        assertEquals("deepseek-v4", s.model)
        assertEquals(90, s.savingPct)
        // A cheap model that gets it wrong more often is not suggested.
        val worse = runs.map { if (it.model == "deepseek-v4") it.copy(verdict = if (it.id == "b0") "ok" else "wrong") else it }
        assertNull(CostDashboard.build(worse, 2026, 12, 0.0, 0.0, "OpenAI · gpt-5.1", cal = Calendar.getInstance(tz)).suggestion)
        // Too few checked runs: no suggestion either.
        val unchecked = runs.map { it.copy(verdict = null) }
        assertNull(CostDashboard.build(unchecked, 2026, 12, 0.0, 0.0, "OpenAI · gpt-5.1", cal = Calendar.getInstance(tz)).suggestion)
    }
}
