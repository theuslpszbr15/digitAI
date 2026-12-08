package com.harnessmobile.app.agent

import com.harnessmobile.app.data.AppSettings
import com.harnessmobile.app.llm.LlmException
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.llm.ProviderKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelRetirementTest {
    private fun nvidia(model: String, favorites: List<String>) =
        ProviderConfig("n", "NVIDIA", ProviderKind.OPENAI_COMPATIBLE, "https://integrate.api.nvidia.com/v1", model, false, favorites = favorites)

    @Test
    fun `only end of life and missing model errors count as retired`() {
        assertTrue(ModelRetirement.isRetired(LlmException("HTTP 410: The model 'x' has reached its end of life", 410)))
        assertTrue(ModelRetirement.isRetired(LlmException("HTTP 404: model 'x' not found", 404)))
        assertFalse(ModelRetirement.isRetired(LlmException("HTTP 404: page not found", 404)))
        assertFalse(ModelRetirement.isRetired(LlmException("HTTP 503", 503)))
    }

    @Test
    fun `the retired model leaves the list and another ticked one takes over`() {
        val s = AppSettings(providers = listOf(nvidia("old", listOf("old", "gemma", "kimi"))))
        val (after, now) = ModelRetirement.apply(s, "n", "old")
        assertEquals("gemma", now)
        assertEquals("gemma", after.providers[0].model)
        assertEquals(listOf("gemma", "kimi"), after.providers[0].favorites)
    }

    @Test
    fun `with nothing else ticked the model stays and the user is told to pick one`() {
        val (after, now) = ModelRetirement.apply(AppSettings(providers = listOf(nvidia("old", listOf("old")))), "n", "old")
        assertNull(now)
        assertTrue(after.providers[0].favorites.isEmpty())
    }
}
