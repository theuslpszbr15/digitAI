package com.harnessmobile.app.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/** Pi-style exact-match edits: every oldText must occur exactly once, all edits apply or none do. */
internal fun applyEdits(original: String, edits: List<Pair<String, String>>): String {
    if (edits.isEmpty()) throw ToolException("Informe ao menos uma edição.")
    var text = original
    edits.forEachIndexed { i, (old, new) ->
        if (old.isEmpty()) throw ToolException("Edição ${i + 1}: oldText vazio.")
        val first = text.indexOf(old)
        if (first < 0) throw ToolException("Edição ${i + 1}: oldText não encontrado. Leia o arquivo de novo e copie o trecho exato.")
        if (text.indexOf(old, first + 1) >= 0) throw ToolException("Edição ${i + 1}: oldText aparece mais de uma vez; inclua mais contexto.")
        text = text.substring(0, first) + new + text.substring(first + old.length)
    }
    return text
}

internal class EditFile(private val root: File) : Tool {
    override val name = "edit_file"
    override val group = ToolGroups.FILES
    override val description =
        "Edita um arquivo do workspace trocando trechos exatos. Cada oldText deve aparecer uma única vez; " +
            "todas as edições são aplicadas juntas ou nenhuma. Prefira isto a reescrever o arquivo inteiro."
    override val parameters = schema {
        string("path", "Caminho relativo", required = true)
        objectArray("edits", "Lista de trocas", required = true) {
            string("oldText", "Trecho exato atual, com contexto suficiente para ser único", required = true)
            string("newText", "Texto novo", required = true)
        }
    }

    override suspend fun execute(args: JsonObject): ToolOutput = withContext(Dispatchers.IO) {
        val file = resolveInside(root, args.reqStr("path"))
        if (!file.isFile) throw ToolException("Arquivo não existe.")
        val edits = args.array("edits").orEmpty().map {
            val o = it as? JsonObject ?: throw ToolException("Cada edição deve ser um objeto.")
            ((o["oldText"] as? JsonPrimitive)?.contentOrNull.orEmpty()) to ((o["newText"] as? JsonPrimitive)?.contentOrNull.orEmpty())
        }
        file.writeText(applyEdits(file.readText(), edits))
        ToolOutput("${edits.size} edição(ões) aplicada(s) em ${file.relativeTo(root.canonicalFile)}.")
    }
}

internal class FindFiles(private val root: File) : Tool {
    override val name = "find_files"
    override val group = ToolGroups.FILES
    override val description = "Procura arquivos no workspace pelo nome (glob simples: *.md, notas*, **/*.py)."
    override val parameters = schema { string("pattern", "Padrão do nome", required = true) }

    override suspend fun execute(args: JsonObject): ToolOutput = withContext(Dispatchers.IO) {
        val regex = globToRegex(args.reqStr("pattern"))
        val base = root.canonicalFile
        val hits = base.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(base).path.replace('\\', '/') }
            .filter { regex.matches(it) || regex.matches(it.substringAfterLast('/')) }
            .take(200).toList()
        ToolOutput(if (hits.isEmpty()) "Nenhum arquivo." else hits.joinToString("\n"))
    }
}

internal class Grep(private val root: File) : Tool {
    override val name = "grep"
    override val group = ToolGroups.FILES
    override val description = "Busca texto (ou regex) dentro dos arquivos do workspace. Retorna caminho:linha: conteúdo."
    override val parameters = schema {
        string("pattern", "Texto ou expressão regular", required = true)
        boolean("regex", "Tratar pattern como regex (padrão false)")
        boolean("ignore_case", "Ignorar maiúsculas (padrão true)")
    }

    override suspend fun execute(args: JsonObject): ToolOutput = withContext(Dispatchers.IO) {
        val pattern = args.reqStr("pattern")
        val options = if (args.bool("ignore_case") != false) setOf(RegexOption.IGNORE_CASE) else emptySet()
        val regex = try {
            if (args.bool("regex") == true) Regex(pattern, options) else Regex(Regex.escape(pattern), options)
        } catch (e: Exception) {
            throw ToolException("Regex inválida: ${e.message}")
        }
        val base = root.canonicalFile
        val out = mutableListOf<String>()
        base.walkTopDown().filter { it.isFile && it.length() < 2_000_000 }.forEach { file ->
            if (out.size >= 200) return@forEach
            runCatching {
                file.useLines { lines ->
                    lines.forEachIndexed { i, line ->
                        if (out.size < 200 && regex.containsMatchIn(line)) {
                            out += "${file.relativeTo(base).path.replace('\\', '/')}:${i + 1}: ${line.take(200)}"
                        }
                    }
                }
            }
        }
        ToolOutput(if (out.isEmpty()) "Nada encontrado." else out.joinToString("\n"))
    }
}

internal fun globToRegex(glob: String): Regex {
    val sb = StringBuilder()
    var i = 0
    while (i < glob.length) {
        val c = glob[i]
        when {
            c == '*' && glob.getOrNull(i + 1) == '*' -> { sb.append(".*"); i++; if (glob.getOrNull(i + 1) == '/') i++ }
            c == '*' -> sb.append("[^/]*")
            c == '?' -> sb.append("[^/]")
            else -> sb.append(Regex.escape(c.toString()))
        }
        i++
    }
    return Regex(sb.toString(), RegexOption.IGNORE_CASE)
}
