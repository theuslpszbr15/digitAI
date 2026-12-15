package com.harnessmobile.app.llm

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File

/**
 * IA no celular: model files the user drops in Android/media/ai.digit.agent/IA-local (visible in any file manager and
 * over the USB cable), run by MediaPipe on the phone itself. Nothing leaves the phone and no key is needed.
 */
object OnDeviceModels {
    @Volatile var appContext: Context? = null

    val EXTENSIONS = setOf("task", "litertlm")

    /** The folder shown to the user; created on first use. */
    fun folder(context: Context): File {
        val media = context.externalMediaDirs.firstOrNull { it != null } ?: context.getExternalFilesDir(null) ?: context.filesDir
        return File(media, "IA-local").apply { mkdirs() }
    }

    fun list(context: Context): List<File> =
        folder(context).listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in EXTENSIONS && it.length() > 1_000_000 }.sortedBy { it.name.lowercase() }

    fun file(context: Context, name: String): File? = list(context).firstOrNull { it.name == name }

    /** A readable name for the chip: "Gemma3-1B-IT_q4_ekv4096.task" → "Gemma3 1B IT". */
    fun label(fileName: String): String = fileName.substringBeforeLast('.')
        .replace(Regex("""(?i)[_-](q\d.*|int\d.*|ekv\d+.*|multi-prefill.*|seq.*|f16.*|cpu|gpu)$"""), "")
        .replace(Regex("[_-]+"), " ").trim()
}

/** Prompt formats and the tool-call protocol for small local models, kept apart from MediaPipe so they can be tested. */
object OnDevicePrompt {
    enum class Template { GEMMA, CHATML, LLAMA3, PHI }

    fun template(fileName: String): Template {
        val n = fileName.lowercase()
        return when {
            "gemma" in n -> Template.GEMMA
            "llama" in n -> Template.LLAMA3
            "phi" in n -> Template.PHI
            else -> Template.CHATML // Qwen, SmolLM, DeepSeek-R1-Distill and most others
        }
    }

    /** Context the file was compiled for ("…_ekv4096.task"), or 2048. */
    fun contextTokens(fileName: String): Int = Regex("""(?i)ekv(\d{3,6})""").find(fileName)?.groupValues?.get(1)?.toIntOrNull() ?: 2048

    /** Tools a small model can actually drive; the full list would not fit its context. */
    val ESSENTIAL = listOf(
        "read_screen", "tap_element", "find_and_tap", "type_text", "open_app", "press_key", "scroll", "wait",
        "media_control", "flashlight", "volume", "open_settings", "set_alarm", "set_timer", "web_search", "create_routine",
        "read_aloud", "translate_screen", "ask_user",
    )

    private fun params(spec: ToolSpec): String {
        val props = spec.parameters["properties"] as? JsonObject ?: return ""
        val required = (spec.parameters["required"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        return props.keys.joinToString(", ") { if (it in required) it else "$it?" }
    }

    fun toolBlock(tools: List<ToolSpec>): String {
        if (tools.isEmpty()) return ""
        val pick = ESSENTIAL.mapNotNull { n -> tools.firstOrNull { it.name == n } }.ifEmpty { tools.take(15) }
        return buildString {
            appendLine("FERRAMENTAS. Para usar uma, responda SÓ com uma linha JSON, sem mais nada:")
            appendLine("""{"tool":"nome","args":{...}}""")
            appendLine("Depois você recebe o resultado e continua. Quando terminar, responda em texto normal, curto.")
            pick.forEach { appendLine("- ${it.name}(${params(it)}): ${it.description.take(110)}") }
        }
    }

    private fun render(m: ChatMessage): Pair<String, String> = when (m) {
        is ChatMessage.User -> "user" to m.text
        is ChatMessage.Assistant -> "assistant" to (m.toolCalls.firstOrNull()?.let { """{"tool":"${it.name}","args":${it.arguments}}""" } ?: m.text.orEmpty())
        is ChatMessage.ToolResult -> "user" to "RESULTADO de ${m.name}${if (m.isError) " (erro)" else ""}:\n${m.content}"
    }

    /**
     * The whole prompt in the model's chat format. The system text is cut to fit and the oldest turns are dropped first,
     * keeping room for the answer; [budgetChars] is roughly 3 characters per token of the model's context.
     */
    fun build(template: Template, system: String, messages: List<ChatMessage>, tools: List<ToolSpec>, contextTokens: Int): String {
        val budget = (contextTokens - 512).coerceAtLeast(512) * 3
        val head = system.take((budget * 0.35).toInt()) + "\n\n" + toolBlock(tools)
        val turns = messages.map(::render).map { (r, t) -> r to t.take(2_500) }.toMutableList()
        while (turns.size > 1 && head.length + turns.sumOf { it.second.length + 20 } > budget) turns.removeAt(0)
        return when (template) {
            Template.GEMMA -> buildString {
                // Gemma has no system role: it goes at the top of the first user turn.
                turns.forEachIndexed { i, (r, t) ->
                    val role = if (r == "assistant") "model" else "user"
                    append("<start_of_turn>$role\n")
                    if (i == 0) append(head).append("\n\n")
                    append(t).append("<end_of_turn>\n")
                }
                append("<start_of_turn>model\n")
            }
            Template.LLAMA3 -> buildString {
                append("<|begin_of_text|><|start_header_id|>system<|end_header_id|>\n\n").append(head).append("<|eot_id|>")
                turns.forEach { (r, t) -> append("<|start_header_id|>$r<|end_header_id|>\n\n").append(t).append("<|eot_id|>") }
                append("<|start_header_id|>assistant<|end_header_id|>\n\n")
            }
            Template.PHI -> buildString {
                append("<|system|>\n").append(head).append("<|end|>\n")
                turns.forEach { (r, t) -> append("<|$r|>\n").append(t).append("<|end|>\n") }
                append("<|assistant|>\n")
            }
            Template.CHATML -> buildString {
                append("<|im_start|>system\n").append(head).append("<|im_end|>\n")
                turns.forEach { (r, t) -> append("<|im_start|>$r\n").append(t).append("<|im_end|>\n") }
                append("<|im_start|>assistant\n")
            }
        }
    }

    /** A {"tool":…,"args":…} line in the answer becomes a tool call; anything else is the final text. */
    fun parse(reply: String, callId: () -> String): LlmReply {
        val clean = reply.replace(Regex("(?s)<think>.*?</think>"), "").replace(Regex("<end_of_turn>|<\\|im_end\\|>|<\\|eot_id\\|>|<\\|end\\|>"), "").trim()
        val start = clean.indexOf("{\"tool\"").takeIf { it >= 0 } ?: clean.indexOf("{ \"tool\"")
        if (start >= 0) {
            var depth = 0
            for (i in start until clean.length) {
                when (clean[i]) { '{' -> depth++; '}' -> depth-- }
                if (depth == 0) {
                    val obj = runCatching { Json.parseToJsonElement(clean.substring(start, i + 1)).jsonObject }.getOrNull() ?: break
                    val name = (obj["tool"] as? JsonPrimitive)?.contentOrNull ?: break
                    val args = obj["args"] as? JsonObject ?: JsonObject(emptyMap())
                    return LlmReply(null, listOf(ToolCall(callId(), name, args)))
                }
            }
        }
        return LlmReply(clean.removePrefix("```").removeSuffix("```").trim(), emptyList())
    }
}

/** Runs a model file from the IA-local folder. The engine stays loaded between steps; loading takes a few seconds. */
class OnDeviceClient(private val fileName: String) : LlmClient {
    override suspend fun complete(system: String, messages: List<ChatMessage>, tools: List<ToolSpec>): LlmReply = withContext(Dispatchers.Default) {
        val context = OnDeviceModels.appContext ?: throw LlmException("IA no celular indisponível")
        val file = OnDeviceModels.file(context, fileName)
            ?: throw LlmException("O arquivo $fileName não está mais na pasta IA-local. Abra Configurações › IA no celular")
        val tokens = OnDevicePrompt.contextTokens(fileName)
        val prompt = OnDevicePrompt.build(OnDevicePrompt.template(fileName), system, messages, tools, tokens)
        val text = Engine.run(context, file, tokens, prompt)
        OnDevicePrompt.parse(text) { "local_" + java.util.UUID.randomUUID().toString().take(8) }
            .copy(usage = TokenUsage(prompt.length / 3, text.length / 3))
    }

    override suspend fun listModels(): List<String> = OnDeviceModels.appContext?.let { c -> OnDeviceModels.list(c).map { it.name } }.orEmpty()

    companion object {
        /** A loaded model holds hundreds of MB of native memory until it is released. */
        val loaded: Boolean get() = Engine.isLoaded

        suspend fun release() = Engine.release()
    }

    private object Engine {
        private val lock = Mutex()
        @Volatile private var loaded: Pair<String, com.google.mediapipe.tasks.genai.llminference.LlmInference>? = null

        val isLoaded get() = loaded != null

        /** Closes the model after any answer in progress; the next request loads it again. */
        suspend fun release() = lock.withLock {
            loaded?.second?.let { runCatching { it.close() } }
            loaded = null
        }

        suspend fun run(context: Context, file: File, tokens: Int, prompt: String): String = lock.withLock {
            val key = file.absolutePath + ":" + file.length()
            val engine = loaded?.takeIf { it.first == key }?.second ?: run {
                loaded?.second?.let { runCatching { it.close() } }
                loaded = null
                val created = try {
                    val options = com.google.mediapipe.tasks.genai.llminference.LlmInference.LlmInferenceOptions.builder()
                        .setModelPath(file.absolutePath)
                        .setMaxTokens(tokens)
                        .build()
                    com.google.mediapipe.tasks.genai.llminference.LlmInference.createFromOptions(context, options)
                } catch (e: Throwable) {
                    throw LlmException("Não consegui abrir ${file.name}: ${e.message ?: e}. Use um arquivo .task ou .litertlm feito para o MediaPipe (veja a lista em IA no celular)")
                }
                loaded = key to created
                created
            }
            try {
                engine.generateResponse(prompt)
            } catch (e: Throwable) {
                throw LlmException("A IA no celular falhou: ${e.message ?: e}")
            }
        }
    }
}
