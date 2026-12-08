package com.harnessmobile.app.sandbox

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A final check on the fake world: `path` walks the state (numbers index lists, -1 is the last), then one of the tests. */
@Serializable
data class Assertion(
    val label: String,
    val path: String,
    val equals: String? = null,
    val contains: String? = null,
    val count: Int? = null,
)

@Serializable
data class Scenario(
    val id: String,
    val title: String,
    val prompt: String,
    val expectedSteps: Int = 0,
    val maxSteps: Int = 25,
    val asserts: List<Assertion> = emptyList(),
)

@Serializable
data class ScenarioFile(val version: Int = 1, val scenarios: List<Scenario> = emptyList())

@Serializable
data class AssertionResult(val label: String, val ok: Boolean, val expected: String, val actual: String?)

object ScenarioCheck {
    fun parse(json: String): List<Scenario> = FakeWorld.JSON.decodeFromString(ScenarioFile.serializer(), json).scenarios

    fun evaluate(state: JsonElement, asserts: List<Assertion>): List<AssertionResult> = asserts.map { a ->
        val value = walk(state, a.path)
        when {
            a.count != null -> {
                val size = (value as? JsonArray)?.size
                AssertionResult(a.label, size == a.count, "${a.count} itens", size?.let { "$it itens" } ?: "nada")
            }
            a.equals != null -> {
                val actual = text(value)
                AssertionResult(a.label, actual == a.equals, a.equals, actual)
            }
            a.contains != null -> {
                val actual = text(value)
                AssertionResult(a.label, actual?.contains(a.contains, ignoreCase = true) == true, "contém \"${a.contains}\"", actual)
            }
            else -> AssertionResult(a.label, value != null && value !is JsonNull, "existe", text(value))
        }
    }

    fun walk(root: JsonElement, path: String): JsonElement? {
        var cur: JsonElement? = root
        for (part in path.split('.').filter { it.isNotEmpty() }) {
            cur = when (val c = cur) {
                is JsonObject -> c[part]
                is JsonArray -> part.toIntOrNull()?.let { i -> c.getOrNull(if (i < 0) c.size + i else i) }
                else -> null
            }
            if (cur == null) return null
        }
        return cur
    }

    private fun text(e: JsonElement?): String? = when (e) {
        null, is JsonNull -> null
        is JsonPrimitive -> e.contentOrNull
        else -> e.toString()
    }
}
