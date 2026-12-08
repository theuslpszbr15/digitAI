package com.harnessmobile.app.llm

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Calls every model a real key can list, the way the agent does: a tool call, then a history that carries a
 * screenshot (sent as if the provider were marked "Enxerga imagens"). Runs only with keys in the environment:
 * GROQ_API_KEY and/or NVIDIA_API_KEY; optional DIGIT_PROBE_FILTER (substring of the model id). The report goes to
 * app/build/real-runs/probe.txt. Keys never leave the environment.
 */
class ProviderProbe {
    private val providers = listOfNotNull(
        System.getenv("GROQ_API_KEY")?.takeIf { it.isNotBlank() }?.let { "groq" to ("https://api.groq.com/openai/v1" to it) },
        System.getenv("NVIDIA_API_KEY")?.takeIf { it.isNotBlank() }?.let { "nvidia" to ("https://integrate.api.nvidia.com/v1" to it) },
    )

    // A small but real screenshot-like JPEG (providers refuse a 1×1 pixel as "media could not be screened").
    private val pixel: ImageData = ImageData(
        java.util.Base64.getEncoder().encodeToString(javaClass.classLoader!!.getResourceAsStream("probe-screen.jpg")!!.readBytes()), "image/jpeg",
    )
    private val tool = ToolSpec("ping", "Responde pong", JsonObject(mapOf(
        "type" to JsonPrimitive("object"),
        "properties" to JsonObject(mapOf("texto" to JsonObject(mapOf("type" to JsonPrimitive("string"))))),
    )))

    @Test
    fun probe() = runBlocking {
        assumeTrue("Sem GROQ_API_KEY/NVIDIA_API_KEY", providers.isNotEmpty())
        val filter = System.getenv("DIGIT_PROBE_FILTER").orEmpty()
        val out = StringBuilder()
        for ((name, conf) in providers) {
            val (base, key) = conf
            val models = runCatching { OpenAiCompatibleClient(base, key, "", false).listModels() }.getOrElse { out.appendLine("$name: listModels falhou: ${it.message}"); emptyList() }
                .filter { filter.isEmpty() || it.contains(filter, true) }
                .filterNot { Regex("embed|rerank|whisper|tts|guard|safety|parakeet|canary|nemoretriever|reward|clip|vila|deplot|kosmos|paligemma|fuyu|neva|dbrx-base|-base$|bge|nv-embed|arctic-embed|llama-guard|prompt-guard|orpheus|playai|distil", RegexOption.IGNORE_CASE).containsMatchIn(it) }
            out.appendLine("== $name: ${models.size} modelos")
            for (m in models) {
                val line = StringBuilder("$name:$m")
                listOf(
                    "ferramenta" to listOf(ChatMessage.User("Chame a ferramenta ping com texto oi.")),
                    "com imagem" to listOf(
                        ChatMessage.User("Olhe a tela e responda só: ok"),
                        ChatMessage.Assistant(null, listOf(ToolCall("c1", "ping", JsonObject(mapOf("texto" to JsonPrimitive("tela")))))),
                        ChatMessage.ToolResult("c1", "ping", "Captura da tela anexada.", pixel),
                    ),
                ).forEach { (label, msgs) ->
                    val client = OpenAiCompatibleClient(base, key, m, supportsVision = true)
                    val r = runCatching { withTimeout(60_000) { client.complete("Você é um teste. Seja breve.", msgs, listOf(tool)) } }
                    line.append(" | $label: ").append(r.fold({ if (it.toolCalls.isNotEmpty()) "OK(tool)" else "OK(${it.text.orEmpty().take(20).replace('\n', ' ')})" }, { "ERRO ${it.message.orEmpty().take(160).replace('\n', ' ')}" }))
                }
                out.appendLine(line); println(line)
            }
        }
        File("build/real-runs").mkdirs()
        File("build/real-runs/probe.txt").writeText(out.toString())
    }
}
