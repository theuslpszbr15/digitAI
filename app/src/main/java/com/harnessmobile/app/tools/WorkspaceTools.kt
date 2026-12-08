package com.harnessmobile.app.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.TimeUnit

/** Tools operating inside the app's private workspace directory, plus a shell and an HTTP client. */
fun workspaceTools(workspace: File, secrets: (String) -> String?): List<Tool> =
    listOf(ListFiles(workspace), ReadFile(workspace), WriteFile(workspace), EditFile(workspace), FindFiles(workspace), Grep(workspace), Shell(workspace), HttpRequest(secrets))

/** Resolves a user-supplied path inside [root], rejecting `..` escapes and symlinks pointing out. */
internal fun resolveInside(root: File, path: String): File {
    val base = root.canonicalFile
    val target = File(base, path.trimStart('/')).canonicalFile
    if (target != base && !target.path.startsWith(base.path + File.separator)) {
        throw ToolException("Caminho fora do workspace: $path")
    }
    return target
}

private class ListFiles(private val root: File) : Tool {
    override val name = "list_files"
    override val group = ToolGroups.FILES
    override val description = "Lista arquivos do workspace do agente."
    override val parameters = schema { string("path", "Pasta relativa (padrão raiz)") }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val dir = resolveInside(root, args.str("path") ?: "")
        if (!dir.isDirectory) throw ToolException("Não é uma pasta.")
        val entries = dir.listFiles().orEmpty().sortedBy { it.name }
            .joinToString("\n") { if (it.isDirectory) "${it.name}/" else "${it.name} (${it.length()} B)" }
        return ToolOutput("Workspace: ${root.absolutePath}\n" + entries.ifEmpty { "(vazio)" })
    }
}

private class ReadFile(private val root: File) : Tool {
    override val name = "read_file"
    override val group = ToolGroups.FILES
    override val description = "Lê um arquivo de texto do workspace."
    override val parameters = schema { string("path", "Caminho relativo", required = true) }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val file = resolveInside(root, args.reqStr("path"))
        if (!file.isFile) throw ToolException("Arquivo não existe.")
        return ToolOutput(withContext(Dispatchers.IO) { file.readText() })
    }
}

private class WriteFile(private val root: File) : Tool {
    override val name = "write_file"
    override val group = ToolGroups.FILES
    override val description = "Cria/sobrescreve um arquivo de texto no workspace (pastas são criadas)."
    override val parameters = schema {
        string("path", "Caminho relativo", required = true)
        string("content", "Conteúdo", required = true)
    }
    override suspend fun execute(args: JsonObject): ToolOutput {
        val file = resolveInside(root, args.reqStr("path"))
        val content = args.str("content") ?: throw ToolException("Parâmetro obrigatório ausente: content")
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            file.writeText(content)
        }
        return ToolOutput("Gravado ${content.length} caracteres em ${file.relativeTo(root.canonicalFile)}.")
    }
}

private class Shell(private val root: File) : Tool {
    override val name = "shell"
    override val group = ToolGroups.FILES
    override val description =
        "Executa um comando no shell do Android (toybox: ls, cat, grep, sed, date, ping...) com o usuário do app, " +
            "dentro do workspace. Não tem root, apt, python nem node."
    override val parameters = schema {
        string("command", "Comando sh", required = true)
        integer("timeout_seconds", "Tempo limite (padrão 30, máx 120)")
    }
    override fun mustApprove(args: JsonObject) = true
    override fun approvalDetail(args: JsonObject) = "Executar no shell do Android:\n${args.str("command").orEmpty().take(600)}"
    override suspend fun execute(args: JsonObject): ToolOutput = withContext(Dispatchers.IO) {
        val timeout = (args.int("timeout_seconds") ?: 30).coerceIn(1, 120)
        val process = ProcessBuilder("/system/bin/sh", "-c", args.reqStr("command"))
            .directory(root)
            .redirectErrorStream(true)
            .start()
        val output = StringBuilder()
        val reader = Thread {
            process.inputStream.bufferedReader().useLines { lines -> lines.forEach { synchronized(output) { output.appendLine(it) } } }
        }.apply { start() }
        val finished = withTimeoutOrNull(timeout * 1000L) {
            while (process.isAlive) kotlinx.coroutines.delay(100)
            true
        } ?: false
        if (!finished) process.destroyForcibly()
        reader.join(1000)
        val text = synchronized(output) { output.toString() }
        ToolOutput(
            (if (finished) "exit=${process.exitValue()}\n" else "TEMPO ESGOTADO após ${timeout}s\n") + text.ifEmpty { "(sem saída)" },
        )
    }
}

private class HttpRequest(private val secrets: (String) -> String?) : Tool {
    private val client = com.harnessmobile.app.net.CleartextGuard.install(OkHttpClient.Builder()).callTimeout(60, TimeUnit.SECONDS).build()

    override val name = "http_request"
    override val group = ToolGroups.WEB
    override val description =
        "Faz uma requisição HTTP (APIs REST como GitHub, clima, webhooks...). " +
            "Para autenticar com um token salvo em Integrações, informe 'secret' com o nome dele: é enviado como 'Authorization: Bearer <token>' " +
            "(ou no header indicado em 'secret_header'). Nunca peça o token ao usuário."
    override val parameters = schema {
        string("url", "URL completa", required = true)
        string("method", "Método", enum = listOf("GET", "POST", "PUT", "PATCH", "DELETE"))
        string("body", "Corpo (JSON ou texto)")
        string("content_type", "Content-Type (padrão application/json)")
        string("headers", "Headers extras em JSON, ex: {\"Accept\":\"application/vnd.github+json\"}")
        string("secret", "Nome do token salvo em Integrações")
        string("secret_header", "Header para o token (padrão Authorization com Bearer)")
    }

    override fun mustApprove(args: JsonObject) = (args.str("method") ?: "GET").uppercase() != "GET"
    override fun approvalDetail(args: JsonObject) =
        "${(args.str("method") ?: "GET").uppercase()} ${args.str("url")}" +
            (args.str("secret")?.takeIf { it.isNotBlank() }?.let { "\ncom o token da integração «$it»" } ?: "") +
            (args.str("body")?.takeIf { it.isNotBlank() }?.let { "\n\nCorpo enviado:\n${it.take(600)}" } ?: "")

    override suspend fun execute(args: JsonObject): ToolOutput = withContext(Dispatchers.IO) {
        val method = (args.str("method") ?: "GET").uppercase()
        val builder = Request.Builder().url(args.reqStr("url"))
        builder.header("User-Agent", "Digit/0.1")
        args.str("headers")?.takeIf { it.isNotBlank() }?.let { raw ->
            val parsed = try {
                kotlinx.serialization.json.Json.parseToJsonElement(raw) as JsonObject
            } catch (e: Exception) {
                throw ToolException("'headers' deve ser um objeto JSON.")
            }
            parsed.keys.forEach { key -> parsed.str(key)?.let { builder.header(key, it) } }
        }
        args.str("secret")?.takeIf { it.isNotBlank() }?.let { secretName ->
            val token = secrets(secretName) ?: throw ToolException("Integração '$secretName' não está cadastrada.")
            val header = args.str("secret_header")?.takeIf { it.isNotBlank() }
            if (header == null) builder.header("Authorization", "Bearer $token") else builder.header(header, token)
        }
        val body = args.str("body")?.toRequestBody((args.str("content_type") ?: "application/json").toMediaTypeOrNull())
        builder.method(method, if (method == "GET" || method == "DELETE" && body == null) null else body ?: ByteArray(0).toRequestBody())
        client.newCall(builder.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            ToolOutput("HTTP ${response.code}\n$text")
        }
    }
}
