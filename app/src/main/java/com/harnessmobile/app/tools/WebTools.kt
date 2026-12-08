package com.harnessmobile.app.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

fun webTools(): List<Tool> = listOf(WebSearch, FetchUrl)

private val web by lazy {
    com.harnessmobile.app.net.CleartextGuard.install(OkHttpClient.Builder()).callTimeout(30, TimeUnit.SECONDS).followRedirects(true).build()
}

private const val UA =
    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

data class SearchResult(val title: String, val url: String, val snippet: String)

object HtmlText {
    private val dropBlocks = Regex("(?is)<(script|style|noscript|svg|template|iframe)[^>]*>.*?</\\1>")
    private val comments = Regex("(?s)<!--.*?-->")
    private val blockBreak = Regex("(?i)</?(p|div|section|article|header|footer|li|ul|ol|tr|table|h[1-6]|br|hr|blockquote|pre|main|nav)[^>]*>")
    private val tags = Regex("(?s)<[^>]+>")
    private val titleRe = Regex("(?is)<title[^>]*>(.*?)</title>")

    fun title(html: String): String? = titleRe.find(html)?.groupValues?.get(1)?.let { decode(it).trim() }?.takeIf { it.isNotEmpty() }

    /** Readable text from HTML: drops scripts/styles, keeps line structure, decodes entities. */
    fun toText(html: String): String {
        val body = Regex("(?is)<body[^>]*>(.*)</body>").find(html)?.groupValues?.get(1) ?: html
        val text = body.replace(comments, "").replace(dropBlocks, " ").replace(blockBreak, "\n").replace(tags, "")
        return decode(text).lines().map { it.replace(Regex("[ \\t\\u00a0]+"), " ").trim() }
            .filter { it.isNotEmpty() }.joinToString("\n")
    }

    fun decode(s: String): String = s
        .replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { m -> m.groupValues[1].toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value }
        .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")
}

object DuckDuckGo {
    private val result = Regex("(?is)<a[^>]+class=\"[^\"]*result__a[^\"]*\"[^>]+href=\"([^\"]+)\"[^>]*>(.*?)</a>")
    private val snippet = Regex("(?is)class=\"[^\"]*result__snippet[^\"]*\"[^>]*>(.*?)</(a|div|td)>")

    fun parse(html: String, limit: Int): List<SearchResult> {
        val links = result.findAll(html).toList()
        val snippets = snippet.findAll(html).map { HtmlText.decode(it.groupValues[1].replace(Regex("<[^>]+>"), "")).trim() }.toList()
        return links.mapIndexedNotNull { i, m ->
            val url = unwrap(HtmlText.decode(m.groupValues[1])) ?: return@mapIndexedNotNull null
            if (url.contains("duckduckgo.com/y.js")) return@mapIndexedNotNull null // ads
            SearchResult(HtmlText.decode(m.groupValues[2].replace(Regex("<[^>]+>"), "")).trim(), url, snippets.getOrElse(i) { "" })
        }.distinctBy { it.url }.take(limit)
    }

    /** DDG wraps results as //duckduckgo.com/l/?uddg=<encoded url>. */
    private fun unwrap(href: String): String? {
        val uddg = Regex("[?&]uddg=([^&]+)").find(href)?.groupValues?.get(1)
        val url = if (uddg != null) URLDecoder.decode(uddg, "UTF-8") else href
        return url.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }
}

private object WebSearch : Tool {
    override val name = "web_search"
    override val group = ToolGroups.WEB
    override val description =
        "Pesquisa na web (DuckDuckGo) e retorna título, link e resumo. Use para fatos atuais, notícias, preços, documentação. " +
            "Depois use fetch_url para ler uma página."
    override val parameters = schema {
        string("query", "O que pesquisar", required = true)
        integer("limit", "Quantos resultados (padrão 6, máx 15)")
        string("region", "Região, ex.: br-pt (padrão), us-en")
    }

    override suspend fun execute(args: JsonObject): ToolOutput = withContext(Dispatchers.IO) {
        val url = "https://html.duckduckgo.com/html/".toHttpUrl().newBuilder()
            .addQueryParameter("q", args.reqStr("query"))
            .addQueryParameter("kl", args.str("region") ?: "br-pt")
            .build()
        val html = web.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use {
            if (!it.isSuccessful) throw ToolException("Busca falhou: HTTP ${it.code}")
            it.body?.string().orEmpty()
        }
        val results = DuckDuckGo.parse(html, (args.int("limit") ?: 6).coerceIn(1, 15))
        if (results.isEmpty()) return@withContext ToolOutput("Nenhum resultado.")
        ToolOutput(results.mapIndexed { i, r -> "${i + 1}. ${r.title}\n   ${r.url}\n   ${r.snippet}" }.joinToString("\n"))
    }
}

private object FetchUrl : Tool {
    override val name = "fetch_url"
    override val group = ToolGroups.WEB
    override val description =
        "Baixa uma página e devolve o texto legível (sem HTML). Para JSON/texto puro devolve o conteúdo. " +
            "Para páginas que precisam de JavaScript ou cliques, use as ferramentas browser_*."
    override val parameters = schema {
        string("url", "URL http(s)", required = true)
        integer("max_chars", "Limite de caracteres (padrão 8000)")
    }

    override suspend fun execute(args: JsonObject): ToolOutput = withContext(Dispatchers.IO) {
        val url = args.reqStr("url")
        if (!url.startsWith("http://") && !url.startsWith("https://")) throw ToolException("Use uma URL http(s).")
        val max = (args.int("max_chars") ?: 8000).coerceIn(500, 40_000)
        web.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { res ->
            val type = res.header("Content-Type").orEmpty()
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ToolException("HTTP ${res.code}")
            val text = if (type.contains("html") || body.trimStart().startsWith("<")) {
                (HtmlText.title(body)?.let { "# $it\n\n" } ?: "") + HtmlText.toText(body)
            } else body
            ToolOutput(if (text.length > max) text.take(max) + "\n…[cortado em $max caracteres]" else text)
        }
    }
}
