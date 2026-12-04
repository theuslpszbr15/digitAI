package com.harnessmobile.app.tools

import com.harnessmobile.app.device.HeadlessBrowser
import kotlinx.serialization.json.JsonObject

/** Playwright-style tools over [HeadlessBrowser]; one browser per app process. */
fun browserTools(browser: HeadlessBrowser): List<Tool> = listOf(
    simple("browser_open", "Abre uma URL no navegador interno do agente (invisível, não mexe na sua tela) e devolve título, elementos numerados e texto.",
        schema { string("url", "URL http(s)", required = true) }) { a ->
        val url = a.reqStr("url").let { if (it.startsWith("http")) it else "https://$it" }
        ToolOutput(browser.open(url))
    },
    simple("browser_read", "Relê a página atual do navegador interno: elementos numerados [n] e texto.", schema {}) { ToolOutput(browser.read()) },
    simple("browser_click", "Clica no elemento [index] de browser_read. Devolve a página depois do clique.",
        schema { integer("index", "Índice do elemento", required = true) }) { a -> ToolOutput(browser.click(a.reqInt("index"))) },
    simple("browser_type", "Digita num campo [index] do navegador interno. submit=true pressiona Enter/envia o formulário.",
        schema {
            integer("index", "Índice do campo", required = true)
            string("text", "Texto", required = true)
            boolean("submit", "Enviar depois de digitar")
        }) { a -> ToolOutput(browser.type(a.reqInt("index"), a.str("text").orEmpty(), a.bool("submit") == true)) },
    simple("browser_scroll", "Rola a página do navegador interno.",
        schema { string("direction", "Direção", required = true, enum = listOf("down", "up")) }) { a ->
        ToolOutput(browser.scroll(a.reqStr("direction") == "down"))
    },
    simple("browser_back", "Volta para a página anterior no navegador interno.", schema {}) { ToolOutput(browser.back()) },
    simple("browser_eval", "Executa JavaScript na página do navegador interno e devolve o resultado (use JSON.stringify para objetos).",
        schema { string("script", "Expressão JS", required = true) }, approval = { true }) { a ->
        ToolOutput(browser.eval(a.reqStr("script")).ifEmpty { "(sem retorno)" }.take(12_000))
    },
    simple("browser_screenshot", "Captura a página atual do navegador interno como imagem.", schema {}) {
        val (image, info) = browser.screenshot()
        ToolOutput(info, image)
    },
)

private fun simple(
    name: String,
    description: String,
    parameters: JsonObject,
    approval: (JsonObject) -> Boolean = { false },
    run: suspend (JsonObject) -> ToolOutput,
): Tool = object : Tool {
    override val name = name
    override val description = description
    override val parameters = parameters
    override val group = ToolGroups.BROWSER
    override fun needsApproval(args: JsonObject) = approval(args)
    override suspend fun execute(args: JsonObject) = run(args)
}
