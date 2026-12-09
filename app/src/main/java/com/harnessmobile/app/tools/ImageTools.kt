package com.harnessmobile.app.tools

import android.util.Base64
import com.harnessmobile.app.data.SettingsRepository
import com.harnessmobile.app.llm.LlmException
import com.harnessmobile.app.llm.defaultHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/**
 * Creates an image with the provider chosen in Agente › Geração de imagem (the active one by default), through the
 * OpenAI-compatible `/images/generations` endpoint, and saves it in the workspace under images/.
 */
class GenerateImage(private val settings: SettingsRepository, private val workspace: File) : Tool {
    override val name = "generate_image"
    override val group = ToolGroups.WEB
    override val description =
        "Gera uma imagem a partir de uma descrição e salva em images/ no espaço de trabalho; o usuário vê a imagem no chat. " +
            "Use só quando o usuário pedir uma imagem. Descreva em detalhe (assunto, estilo, luz, enquadramento)."
    override val parameters = schema {
        string("prompt", "Descrição detalhada da imagem", required = true)
        string("size", "Tamanho", enum = listOf("1024x1024", "1024x1536", "1536x1024"))
    }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val prompt = args.reqStr("prompt")
        val s = settings.settings.value
        val provider = s.imageProviderId?.let { id -> s.providers.firstOrNull { it.id == id } } ?: s.activeProvider
            ?: throw ToolException("Nenhum provedor configurado para gerar imagens.")
        val model = s.imageModel.ifBlank { DEFAULT_MODEL }
        val body = buildJsonObject {
            put("model", model); put("prompt", prompt); put("n", 1)
            put("size", args.str("size") ?: "1024x1024")
        }
        val bytes = withContext(Dispatchers.IO) {
            val req = Request.Builder().url("${provider.baseUrl.trimEnd('/')}/images/generations")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .apply { settings.apiKey(provider.id).takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") } }
                .apply { provider.headers.forEach { (k, v) -> header(k, v) } }
                .build()
            val text = defaultHttpClient.newCall(req).execute().use { r ->
                val t = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw LlmException("HTTP ${r.code}: ${t.take(300)}", r.code)
                t
            }
            val first = Json.parseToJsonElement(text).jsonObject["data"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: throw ToolException("O provedor não devolveu imagem.")
            first["b64_json"]?.jsonPrimitive?.contentOrNull?.let { Base64.decode(it, Base64.DEFAULT) }
                ?: first["url"]?.jsonPrimitive?.contentOrNull?.let { url ->
                    defaultHttpClient.newCall(Request.Builder().url(url).build()).execute().use { it.body?.bytes() }
                }
                ?: throw ToolException("Resposta sem b64_json nem url.")
        }
        val dir = File(workspace, "images").apply { mkdirs() }
        val file = File(dir, "img-${System.currentTimeMillis()}.png").apply { writeBytes(bytes) }
        return ToolOutput("Imagem gerada com ${provider.name} · $model e salva em images/${file.name} (${bytes.size / 1024} KB).")
    }

    companion object {
        const val DEFAULT_MODEL = "gpt-image-1"
    }
}
