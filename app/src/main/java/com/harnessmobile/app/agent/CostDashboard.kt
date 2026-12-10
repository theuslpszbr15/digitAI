package com.harnessmobile.app.agent

import kotlinx.serialization.Serializable
import java.util.Calendar

/**
 * Painel de gastos: what each model cost in a month, how often it got it right, and a cheaper model that does as well.
 * Cost is always an estimate (tokens × the price the user set): providers do not report money per request.
 * Tokens are "real" only when every call of the run came with the provider's own count.
 */
object CostDashboard {
    @Serializable
    data class ModelRow(
        val provider: String, val model: String, val runs: Int, val costUsd: Double, val tokens: Long,
        val verified: Int, val correct: Int, val successRate: Double?, val avgCostUsd: Double, val realTokensShare: Double, val priced: Boolean,
    )

    @Serializable
    data class RunRow(val id: String, val prompt: String, val provider: String, val model: String, val startedAt: Long, val costUsd: Double, val tokens: Int, val realTokens: Boolean, val verdict: String?)

    @Serializable
    data class Suggestion(val provider: String, val model: String, val instead: String, val savingPct: Int, val reason: String)

    @Serializable
    data class Month(
        val year: Int, val month: Int, val totalUsd: Double, val todayUsd: Double, val dailyLimitUsd: Double,
        val models: List<ModelRow>, val expensiveRuns: List<RunRow>, val suggestion: Suggestion?,
    )

    fun monthRange(year: Int, month: Int, cal: Calendar = Calendar.getInstance()): LongRange {
        cal.clear(); cal.set(year, month - 1, 1, 0, 0, 0)
        val start = cal.timeInMillis
        cal.add(Calendar.MONTH, 1)
        return start until cal.timeInMillis
    }

    /**
     * [active] is "provider · model" of the model in use. The suggestion needs evidence: both models with at least
     * [minVerified] runs checked by the user, the cheaper one at most 10 points behind in success, and a real saving.
     */
    fun build(
        runs: List<RunSummary>, year: Int, month: Int, todayUsd: Double, dailyLimitUsd: Double, active: String?,
        pricedModels: Set<String> = emptySet(), minVerified: Int = 3, cal: Calendar = Calendar.getInstance(),
    ): Month {
        val range = monthRange(year, month, cal)
        // Cancelled runs count too: the tokens were spent.
        val inMonth = runs.filter { it.startedAt in range }
        val rows = inMonth.groupBy { it.provider to it.model }.map { (k, l) ->
            val verified = l.count { it.verdict != null }
            val correct = l.count { it.verdict == "ok" }
            val cost = l.sumOf { it.costUsd }
            ModelRow(
                k.first, k.second, l.size, cost, l.sumOf { it.tokens.toLong() }, verified, correct,
                if (verified > 0) correct.toDouble() / verified else null, if (l.isEmpty()) 0.0 else cost / l.size,
                l.count { it.realTokens }.toDouble() / l.size, "${k.first} · ${k.second}" in pricedModels || cost > 0,
            )
        }.sortedByDescending { it.costUsd }
        val expensive = inMonth.filter { it.costUsd > 0 }.sortedByDescending { it.costUsd }.take(10)
            .map { RunRow(it.id, it.prompt.take(90), it.provider, it.model, it.startedAt, it.costUsd, it.tokens, it.realTokens, it.verdict) }
        return Month(year, month, inMonth.sumOf { it.costUsd }, todayUsd, dailyLimitUsd, rows, expensive, suggest(rows, active, minVerified))
    }

    fun suggest(rows: List<ModelRow>, active: String?, minVerified: Int = 3): Suggestion? {
        val current = rows.firstOrNull { "${it.provider} · ${it.model}" == active } ?: rows.maxByOrNull { it.costUsd } ?: return null
        val curRate = current.successRate ?: return null
        if (current.verified < minVerified || current.avgCostUsd <= 0) return null
        val better = rows.filter {
            it !== current && it.verified >= minVerified && it.successRate != null && it.successRate >= curRate - 0.10 && it.priced &&
                it.avgCostUsd < current.avgCostUsd * 0.8
        }.minByOrNull { it.avgCostUsd } ?: return null
        val saving = ((1 - better.avgCostUsd / current.avgCostUsd) * 100).toInt()
        return Suggestion(
            better.provider, better.model, "${current.provider} · ${current.model}", saving,
            "acertou ${pct(better.successRate)} de ${better.verified} conferidas, contra ${pct(curRate)} do ${current.model}, e custa $saving% menos por tarefa (estimado)",
        )
    }

    private fun pct(d: Double?) = d?.let { "${(it * 100).toInt()}%" } ?: "?"
}
