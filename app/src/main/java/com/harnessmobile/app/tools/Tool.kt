package com.harnessmobile.app.tools

import com.harnessmobile.app.llm.ImageData
import com.harnessmobile.app.llm.ToolSpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.add

data class ToolOutput(val text: String, val image: ImageData? = null)

enum class Risk { LOW, MEDIUM, HIGH }

/** Thrown for expected failures; the message is sent back to the model so it can recover. */
class ToolException(message: String) : Exception(message)

/** Per-run switches read by tools that have no access to the run's settings. */
object RunFlags {
    /** Modo econômico: screenshots go out smaller. */
    @Volatile var economy = false
    /** The model of this run reads images, so read_screen may attach a screenshot when the tree is nearly empty. */
    @Volatile var vision = false
    /** The user allowed actions on the paired PC in this run (asked once per task). */
    @Volatile var pcApproved = false
}

/** Screens the accessibility tree barely describes: games, canvas editors (Alight Motion), Flutter and Unity apps. */
object ScreenVision {
    private val ELEMENT = Regex("""^\s*\[\d+] \S+.*?(?: "[^"]+"| desc="[^"]+")""")

    /** True when the app windows of a read_screen text hold fewer than [min] elements with a label. */
    fun blind(screen: String, min: Int = 3): Boolean {
        var inApp = false
        var labelled = 0
        for (line in screen.lineSequence()) {
            if (line.startsWith("== ")) { inApp = line.startsWith("== Janela [app]"); continue }
            if (inApp && ELEMENT.containsMatchIn(line)) labelled++
        }
        return labelled < min
    }
}

interface Tool {
    val name: String
    val description: String
    val parameters: JsonObject

    /** Settings toggle this tool belongs to; see [ToolGroups]. */
    val group: String get() = ToolGroups.PHONE

    /** Whether this specific call must be approved by the user when confirmations are enabled. */
    fun needsApproval(args: JsonObject): Boolean = false

    /**
     * Whether this call must be approved even when the user turned confirmations off in Settings.
     * Reserved for what is hard to undo or leaves the phone: shell, non-GET requests, calls and SMS, locking,
     * and taps on buttons that send, pay, buy, confirm or delete.
     */
    fun mustApprove(args: JsonObject): Boolean = false

    /** What the approval card shows instead of the raw arguments (for example the form about to be submitted). */
    fun approvalDetail(args: JsonObject): String? = null

    /**
     * Visible label of the control this call acts on (button text, field hint); null when it acts blind, like a tap
     * on coordinates with nothing labeled there. "Sempre neste app" only covers calls with a label.
     */
    fun targetLabel(args: JsonObject): String? = null

    /**
     * Risk of this call, used by [com.harnessmobile.app.agent.PolicyEngine]: LOW runs on its own, MEDIUM (typing,
     * tapping) asks the first time in each task, HIGH asks every time. Anything in [mustApprove] is HIGH.
     */
    fun risk(args: JsonObject): Risk = if (mustApprove(args)) Risk.HIGH else baseRisk

    /** Risk of the ordinary use of this tool; see [risk]. */
    val baseRisk: Risk get() = Risk.LOW

    /** A reason to refuse this call outright (for example a path outside the workspace); null allows it. */
    fun blockReason(args: JsonObject): String? = null

    suspend fun execute(args: JsonObject): ToolOutput
}

object ToolGroups {
    const val PHONE = "phone"
    const val BROWSER = "browser"
    const val WEB = "web"
    const val FILES = "files"
    const val AGENT = "agent"
    const val MCP = "mcp"
    val all = listOf(PHONE, BROWSER, WEB, FILES, AGENT, MCP)
}

class ToolRegistry(tools: List<Tool>) {
    private val byName = tools.associateBy { it.name }
    val all: Collection<Tool> get() = byName.values
    operator fun get(name: String): Tool? = byName[name]
    fun specs(compact: Boolean = false): List<ToolSpec> = byName.values.map {
        if (compact) ToolSpec(it.name, shortDescription(it.description), shortParams(it.parameters)) else ToolSpec(it.name, it.description, it.parameters)
    }

    companion object {
        /** First sentence, at most 140 characters: tool descriptions are resent on every step and add up fast. */
        fun shortDescription(d: String): String {
            val cut = Regex("""(?<=[.;:])\s""").find(d)?.range?.first?.takeIf { it in 20..140 } ?: d.length
            return d.take(minOf(cut, 140)).trim()
        }

        private fun shortParams(p: JsonObject): JsonObject {
            val props = p["properties"] as? JsonObject ?: return p
            val trimmed = JsonObject(props.mapValues { (_, v) ->
                val o = v as? JsonObject ?: return@mapValues v
                val desc = (o["description"] as? JsonPrimitive)?.contentOrNull ?: return@mapValues o
                JsonObject(o + ("description" to JsonPrimitive(desc.take(60))))
            })
            return JsonObject(p + ("properties" to trimmed))
        }
    }
}

/** Small DSL for JSON-schema parameter objects. */
class SchemaBuilder {
    private val props = mutableMapOf<String, JsonObject>()
    private val required = mutableListOf<String>()

    private fun prop(name: String, type: String, description: String, required: Boolean, enum: List<String>? = null) {
        props[name] = buildJsonObject {
            put("type", type)
            put("description", description)
            if (enum != null) putJsonArray("enum") { enum.forEach { add(it) } }
        }
        if (required) this.required += name
    }

    fun string(name: String, description: String, required: Boolean = false, enum: List<String>? = null) =
        prop(name, "string", description, required, enum)

    fun integer(name: String, description: String, required: Boolean = false) = prop(name, "integer", description, required)
    fun boolean(name: String, description: String, required: Boolean = false) = prop(name, "boolean", description, required)

    fun stringArray(name: String, description: String, required: Boolean = false) {
        props[name] = buildJsonObject {
            put("type", "array")
            put("description", description)
            putJsonObject("items") { put("type", "string") }
        }
        if (required) this.required += name
    }

    fun objectArray(name: String, description: String, required: Boolean = false, item: SchemaBuilder.() -> Unit) {
        props[name] = buildJsonObject {
            put("type", "array")
            put("description", description)
            put("items", schema(item))
        }
        if (required) this.required += name
    }

    fun build(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { required.forEach { add(it) } }
    }
}

fun schema(block: SchemaBuilder.() -> Unit): JsonObject = SchemaBuilder().apply(block).build()

private fun JsonObject.prim(key: String): JsonPrimitive? = this[key] as? JsonPrimitive

fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull

fun JsonObject.reqStr(key: String): String =
    str(key)?.takeIf { it.isNotEmpty() } ?: throw ToolException("Parâmetro obrigatório ausente: $key")

/** Accepts numbers sent as strings or floats, which some models do. */
fun JsonObject.int(key: String): Int? = prim(key)?.let { it.doubleOrNull?.toInt() ?: it.contentOrNull?.trim()?.toDoubleOrNull()?.toInt() }

fun JsonObject.reqInt(key: String): Int = int(key) ?: throw ToolException("Parâmetro numérico obrigatório ausente: $key")

fun JsonObject.bool(key: String): Boolean? = prim(key)?.let { it.booleanOrNull ?: it.contentOrNull?.toBooleanStrictOrNull() }

fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

fun JsonObject.array(key: String): kotlinx.serialization.json.JsonArray? = this[key] as? kotlinx.serialization.json.JsonArray

fun JsonObject.strings(key: String): List<String> =
    array(key)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList()
