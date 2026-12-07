package com.harnessmobile.app.llm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The catalog is generated data; these checks keep a bad regeneration from shipping. */
class ProviderCatalogTest {
    private val providers: JsonArray by lazy {
        val file = listOf("src/main/assets/providers.json", "app/src/main/assets/providers.json").map(::File).first { it.exists() }
        LlmJson.parseToJsonElement(file.readText()).jsonObject["providers"]!!.jsonArray
    }

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()

    @Test
    fun `ids are unique and endpoints are usable`() {
        val objs = providers.map { it.jsonObject }
        assertTrue(objs.size > 20)
        assertEquals(objs.size, objs.map { it.s("id") }.toSet().size)
        objs.forEach {
            assertTrue(it.s("id"), it.s("baseUrl").startsWith("http"))
            assertTrue(it.s("id"), it.s("kind") in ProviderKind.values().map(ProviderKind::name))
            assertTrue(it.s("id"), it.s("name").isNotBlank() && it.s("keyHint").isNotBlank())
        }
    }

    @Test
    fun `wire settings are ones the client understands`() {
        providers.map { it.jsonObject }.forEach {
            val id = it.s("id")
            assertTrue("$id thinkingFormat", it.s("thinkingFormat").isEmpty() || it.s("thinkingFormat") in Reasoning.formats)
            assertTrue("$id maxTokensField", it.s("maxTokensField") in listOf("", "max_tokens", "max_completion_tokens"))
            assertTrue("$id systemRole", it.s("systemRole") in listOf("system", "developer"))
        }
    }

    @Test
    fun `the default model is one of the listed models and levels are valid`() {
        providers.map { it.jsonObject }.forEach { p ->
            val models = p["models"]!!.jsonArray.map { it.jsonObject }
            if (models.isNotEmpty()) assertTrue("${p.s("id")} default", models.any { it.s("id") == p.s("defaultModel") })
            models.forEach { m ->
                assertTrue(m.s("id").isNotBlank())
                assertTrue(m["contextWindow"]!!.jsonPrimitive.int >= 0)
                m["levels"]!!.jsonArray.forEach { l -> assertTrue("${p.s("id")}/${m.s("id")}: $l", l.jsonPrimitive.content in Reasoning.levels) }
                if (m["reasoning"]!!.jsonPrimitive.boolean.not()) assertTrue(m["levels"]!!.jsonArray.isEmpty())
            }
        }
    }
}
