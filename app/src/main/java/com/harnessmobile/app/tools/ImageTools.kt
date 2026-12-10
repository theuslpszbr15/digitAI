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
        "Gera uma imagem a partir de uma descrição; ela fica só dentro do app (images/ no espaço de trabalho) e o usuário vê no chat. Não vai para a galeria: para isso use save_to_gallery, só se o usuário pedir. " +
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
        return ToolOutput("Imagem gerada com ${provider.name} · $model, guardada só no app em images/${file.name} (${bytes.size / 1024} KB). Não está na galeria.")
    }

    companion object {
        const val DEFAULT_MODEL = "gpt-image-1"
    }
}

/** The only way Digit puts a picture in the phone's gallery (Pictures/Digit): an explicit save the user asked for. */
object Gallery {
    fun save(context: android.content.Context, bytes: ByteArray, mime: String, name: String): String {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, mime)
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Digit")
            put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw ToolException("O Android não deixou criar a imagem na galeria.")
        resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw ToolException("Não consegui gravar na galeria.")
        values.clear(); values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return "Pictures/Digit/$name"
    }

    /** A video (run replay) into Movies/Digit, only when the user taps to export it. */
    fun saveVideo(context: android.content.Context, file: File, name: String): String {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, name)
            put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "Movies/Digit")
            put(android.provider.MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw ToolException("O Android não deixou criar o vídeo na galeria.")
        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: throw ToolException("Não consegui gravar o vídeo.")
        values.clear(); values.put(android.provider.MediaStore.Video.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return "Movies/Digit/$name"
    }
}

/** Copies an image the app holds (a generated one, or the screen right now) to the gallery, only when the user asks. */
class SaveToGallery(private val context: android.content.Context, private val workspace: File) : Tool {
    override val name = "save_to_gallery"
    override val description =
        "Salva uma imagem na galeria do celular (Pictures/Digit). SÓ use quando o usuário pedir explicitamente para salvar. " +
            "source = caminho no espaço de trabalho (ex.: images/img-123.png) ou \"screen\" para a tela atual."
    override val parameters = schema { string("source", "images/arquivo.png do espaço de trabalho, ou screen", required = true) }

    override suspend fun execute(args: JsonObject): ToolOutput {
        val source = args.reqStr("source").trim()
        val stamp = System.currentTimeMillis()
        val saved = withContext(Dispatchers.IO) {
            if (source == "screen") {
                val (image, _) = com.harnessmobile.app.device.HarnessAccessibilityService.require().screenshot()
                Gallery.save(context, Base64.decode(image.base64, Base64.DEFAULT), image.mimeType, "digit-tela-$stamp.${if (image.mimeType.endsWith("png")) "png" else "jpg"}")
            } else {
                val file = File(workspace, source).canonicalFile
                if (!file.path.startsWith(workspace.canonicalPath) || !file.isFile) throw ToolException("Arquivo não encontrado no espaço de trabalho: $source")
                val mime = if (file.extension.equals("png", true)) "image/png" else "image/jpeg"
                Gallery.save(context, file.readBytes(), mime, "digit-$stamp.${file.extension.ifBlank { "png" }}")
            }
        }
        return ToolOutput("Salvo na galeria em $saved.")
    }
}
