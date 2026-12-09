package com.harnessmobile.app.agent

import com.harnessmobile.app.llm.OpenAiCompatibleClient
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.llm.ProviderKind
import com.harnessmobile.app.llm.isLocal
import com.harnessmobile.app.llm.seesImages
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionScrubLocalTest {
    private val p = ProviderConfig(id = "n", name = "NVIDIA", kind = ProviderKind.OPENAI_COMPATIBLE, baseUrl = "https://integrate.api.nvidia.com/v1", model = "a", vision = true)

    @Test
    fun `a text-only model turns images off for itself only`() {
        val learned = p.copy(textOnlyModels = listOf("a"))
        assertFalse(learned.seesImages)
        assertTrue(learned.copy(model = "b").seesImages)
    }

    @Test
    fun `only real image refusals count as rejection`() {
        listOf(
            "HTTP 400: multimodal processing is not enabled",
            "HTTP 400: 'messages.1' : for 'role:user' the following must be satisfied[('messages.1.content' : value must be a string)] content must be a string",
            "HTTP 422: media could not be screened",
            "This model does not support image input",
        ).forEach { assertTrue(it, OpenAiCompatibleClient.isImageRejection(it)) }
        listOf(
            "HTTP 400: image too large, max 20MB",
            "HTTP 400: invalid image dimensions",
            "HTTP 400: the image could not decode",
            "HTTP 400: temperature must be between 0 and 2 (see image docs)",
        ).forEach { assertFalse(it, OpenAiCompatibleClient.isImageRejection(it)) }
    }

    @Test
    fun `import and export clean keys passwords and cpf but keep timestamps`() {
        val json = """{"createdAt":4111111111111,"text":"senha: hunter22 cpf 529.982.247-25 key gsk_${"a".repeat(40)} {\"password\":\"abc12345\"}"}"""
        val out = ConversationStore.scrub(json)
        assertFalse(out, "hunter22" in out || "529.982.247-25" in out || "gsk_" in out || "abc12345" in out)
        assertTrue(out, "4111111111111" in out)
        kotlinx.serialization.json.Json.parseToJsonElement(out)
    }

    @Test
    fun `local means the phone or the home network`() {
        assertTrue(p.copy(baseUrl = "http://192.168.0.10:11434/v1").isLocal)
        assertTrue(p.copy(baseUrl = "http://localhost:1234/v1").isLocal)
        assertFalse(p.isLocal)
    }
}
