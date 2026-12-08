package com.harnessmobile.app.sandbox

import com.harnessmobile.app.agent.RunLimits
import com.harnessmobile.app.agent.Scoreboard
import com.harnessmobile.app.agent.TraceStore
import com.harnessmobile.app.llm.FallbackClient
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.llm.ProviderKind
import com.harnessmobile.app.llm.createClient
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Benchmark: the sandbox scenarios against real models, from the PC, no phone needed. Skipped unless configured:
 *
 *   $env:DIGIT_REAL_MODELS = "groq:openai/gpt-oss-120b,nvidia:mistralai/mistral-large-4-1t-a52b"
 *   $env:GROQ_API_KEY = "..."; $env:NVIDIA_API_KEY = "..."
 *   .\gradlew.bat :app:testDebugUnitTest -PskipWeb --tests "*RealModelBenchmark*"
 *
 * Optional: DIGIT_REAL_SCENARIOS=formulario,compra (default all). Keys only come from the environment and never reach a trace.
 * It approves everything inside the sandbox (fake apps only) so the run measures the model, not the user.
 * Traces and a report go to app/build/real-runs/. It never fails on a model's mistake; it fails only if nothing could run.
 */
class RealModelBenchmark {
    private val providers = mapOf(
        "groq" to ("https://api.groq.com/openai/v1" to "GROQ_API_KEY"),
        "nvidia" to ("https://integrate.api.nvidia.com/v1" to "NVIDIA_API_KEY"),
        "openrouter" to ("https://openrouter.ai/api/v1" to "OPENROUTER_API_KEY"),
        "deepseek" to ("https://api.deepseek.com/v1" to "DEEPSEEK_API_KEY"),
    )

    @Test
    fun `sandbox scenarios against real models`() {
        val spec = System.getenv("DIGIT_REAL_MODELS").orEmpty()
        assumeTrue("defina DIGIT_REAL_MODELS para rodar", spec.isNotBlank())
        val file = listOf("src/main/assets/sandbox/scenarios.json", "app/src/main/assets/sandbox/scenarios.json").map(::File).first { it.exists() }
        val only = System.getenv("DIGIT_REAL_SCENARIOS")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
        val scenarios = ScenarioCheck.parse(file.readText()).filter { only == null || it.id in only }
        val out = File("build/real-runs").apply { deleteRecursively(); mkdirs() }
        val store = TraceStore(out)
        val runner = SandboxRunner(store)
        val report = StringBuilder()

        for (entry in spec.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
            val (providerId, model) = entry.split(':', limit = 2).let { it[0] to it[1] }
            val (baseUrl, keyEnv) = providers[providerId] ?: error("provedor desconhecido: $providerId")
            val key = System.getenv(keyEnv).orEmpty()
            if (key.isBlank()) { report.appendLine("PULADO $entry: falta $keyEnv"); continue }
            val config = ProviderConfig(id = providerId, name = providerId, kind = ProviderKind.OPENAI_COMPATIBLE, baseUrl = baseUrl, model = model, vision = false)
            for (s in scenarios) {
                val client = FallbackClient(config.createClient(key), null, stallMs = 90_000)
                val t = runBlocking {
                    runner.run(
                        RunOptions(s.prompt, s, providerId, model, maxSteps = s.maxSteps, limits = RunLimits(maxMillis = 4 * 60_000L), trustMedium = true, trustHigh = true),
                        client, FakeWorld(), approver = { true },
                    )
                }
                val line = "%-45s %-12s %-6s passos=%2d %5.1fs tok≈%6d %s".format(
                    "$providerId:$model", s.id, if (t.passed == true) "PASSOU" else "FALHOU", t.steps.size, t.durationMillis / 1000.0,
                    t.tokensIn + t.tokensOut,
                    listOfNotNull(t.stopReason, t.error, t.assertions.filterNot { it.ok }.joinToString { "${it.label}: veio ${it.actual}" }.takeIf { it.isNotEmpty() })
                        .joinToString(" | ").take(220),
                )
                println(line)
                report.appendLine(line)
            }
        }
        report.appendLine()
        Scoreboard.compute(store.list()).forEach { r ->
            report.appendLine("%-45s acerto=%s passos=%.1f tempo=%.1fs tok≈%.0f falhas=%s".format(
                "${r.provider}:${r.model}", r.passRate?.let { "${Math.round(it * 100)}%" } ?: "-", r.avgSteps, r.avgSeconds, r.avgTokens, r.topFailures))
        }
        File(out, "report.txt").writeText(report.toString())
        println(report)
        assumeTrue("nenhum run executado", store.list().isNotEmpty())
    }
}
