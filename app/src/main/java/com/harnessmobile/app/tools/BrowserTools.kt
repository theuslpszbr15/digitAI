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
        schema { integer("index", "Índice do elemento", required = true) },
        risk = Risk.MEDIUM,
        must = { a -> SensitiveActions.isSensitiveLabel(a.int("index")?.let { browser.lastLabels[it] }?.let(::quotedText)) },
        detail = { a -> "Clicar no navegador interno em: ${a.int("index")?.let { browser.lastLabels[it] } ?: "elemento ${a.int("index")}"}" }) { a -> ToolOutput(browser.click(a.reqInt("index"))) },
    simple("browser_type", "Digita num campo [index] do navegador interno. submit=true pressiona Enter/envia o formulário.",
        schema {
            integer("index", "Índice do campo", required = true)
            string("text", "Texto", required = true)
            boolean("submit", "Enviar depois de digitar")
        },
        risk = Risk.MEDIUM,
        must = { a -> a.bool("submit") == true },
        detail = { a -> "Digitar e ENVIAR no navegador interno (campo ${a.int("index")}):\n${a.str("text").orEmpty().take(300)}" }) { a -> ToolOutput(browser.type(a.reqInt("index"), a.str("text").orEmpty(), a.bool("submit") == true)) },
    simple("browser_scroll", "Rola a página do navegador interno.",
        schema { string("direction", "Direção", required = true, enum = listOf("down", "up")) }) { a ->
        ToolOutput(browser.scroll(a.reqStr("direction") == "down"))
    },
    simple("browser_back", "Volta para a página anterior no navegador interno.", schema {}) { ToolOutput(browser.back()) },
    simple("browser_eval", "Executa JavaScript na página do navegador interno e devolve o resultado (use JSON.stringify para objetos).",
        // Arbitrary JavaScript can submit forms or read session data: always asked, even with confirmation off.
        schema { string("script", "Expressão JS", required = true) }, approval = { true }, must = { true }, risk = Risk.HIGH,
        detail = { a -> "Rodar JavaScript na página:\n${a.reqStr("script").take(600)}" }) { a ->
        ToolOutput(browser.eval(a.reqStr("script")).ifEmpty { "(sem retorno)" }.take(12_000))
    },
    simple("browser_screenshot", "Captura a página atual do navegador interno como imagem.", schema {}) {
        val (image, info) = browser.screenshot()
        ToolOutput(info, image)
    },
    simple("browser_click_by", "Clica num elemento achado como no Playwright (getByText/getByRole/getByLabel…), esperando ele aparecer. " +
        "by=text (texto visível), role (button, link, textbox, checkbox, heading… com name opcional), label, placeholder, testid ou css.",
        locatorSchema { },
        risk = Risk.MEDIUM,
        must = { a -> SensitiveActions.isSensitiveLabel(a.str("name") ?: a.str("value")) },
        detail = { a -> "Clicar no navegador interno em ${a.str("by")}=\"${a.str("value")}\"${a.str("name")?.let { " ($it)" } ?: ""}" }) { a ->
        ToolOutput(browser.clickBy(a.reqStr("by"), a.reqStr("value"), a.str("name"), a.int("nth") ?: 0, waitMs(a)))
    },
    simple("browser_fill", "Preenche um campo achado como no Playwright (fill): by=label, placeholder, role (textbox + name), text, testid ou css. submit=true envia.",
        locatorSchema { string("text", "Valor a preencher", required = true); boolean("submit", "Enviar depois (Enter/submit)") },
        risk = Risk.MEDIUM,
        must = { a -> a.bool("submit") == true || SensitiveData.looksSensitive(a.str("text").orEmpty()) },
        detail = { a -> "Preencher no navegador interno (${a.str("by")}=\"${a.str("value")}\")${if (a.bool("submit") == true) " e ENVIAR" else ""}:\n${SensitiveData.mask(a.str("text").orEmpty()).take(300)}" }) { a ->
        ToolOutput(browser.fillBy(a.reqStr("by"), a.reqStr("value"), a.str("name"), a.int("nth") ?: 0, a.str("text").orEmpty(), a.bool("submit") == true, waitMs(a)))
    },
    simple("browser_wait", "Espera aparecer um elemento ou texto na página (waitForSelector/waitForText). by=text ou css; timeout em segundos (padrão 10).",
        schema {
            string("by", "text ou css", required = true, enum = listOf("text", "css"))
            string("value", "Texto ou seletor", required = true)
            integer("timeout", "Segundos (padrão 10, máx 30)")
        }) { a -> ToolOutput(browser.waitFor(a.reqStr("by"), a.reqStr("value"), waitMs(a))) },
    simple("browser_expect", "Confere a página como o expect do Playwright: title, url ou text deve conter value. Devolve PASSOU ou FALHOU. Use para verificar o resultado antes de dizer que terminou.",
        schema {
            string("what", "O que conferir", required = true, enum = listOf("title", "url", "text"))
            string("value", "Trecho esperado", required = true)
            integer("timeout", "Segundos de espera (padrão 5)")
        }) { a -> ToolOutput(browser.expect(a.reqStr("what"), a.reqStr("value"), (a.int("timeout") ?: 5).coerceIn(0, 30) * 1000L)) },
    simple("browser_forward", "Avança para a página seguinte no navegador interno.", schema {}) { ToolOutput(browser.forward()) },
    simple("browser_reload", "Recarrega a página do navegador interno.", schema {}) { ToolOutput(browser.reload()) },
)

private fun waitMs(a: JsonObject) = (a.int("timeout") ?: 10).coerceIn(1, 30) * 1000L

private fun locatorSchema(extra: SchemaBuilder.() -> Unit) = schema {
    string("by", "Como achar", required = true, enum = listOf("text", "role", "label", "placeholder", "testid", "css"))
    string("value", "Texto, papel (role), rótulo, placeholder, test-id ou seletor CSS", required = true)
    string("name", "Com by=role: o nome visível (ex.: role=button, name=Entrar)")
    integer("nth", "Qual ocorrência (padrão 0)")
    integer("timeout", "Segundos esperando o elemento (padrão 10)")
    extra()
}

/** A snapshot line looks like `button "Enviar" ...`; the quoted part is the visible label. */
private fun quotedText(line: String): String = line.substringAfter('"', "").substringBefore('"')

private fun simple(
    name: String,
    description: String,
    parameters: JsonObject,
    approval: (JsonObject) -> Boolean = { false },
    must: (JsonObject) -> Boolean = { false },
    risk: Risk = Risk.LOW,
    detail: (JsonObject) -> String? = { null },
    run: suspend (JsonObject) -> ToolOutput,
): Tool = object : Tool {
    override val name = name
    override val description = description
    override val parameters = parameters
    override val group = ToolGroups.BROWSER
    override fun needsApproval(args: JsonObject) = approval(args)
    override fun mustApprove(args: JsonObject) = must(args)
    override val baseRisk = risk
    override fun approvalDetail(args: JsonObject) = detail(args)
    override suspend fun execute(args: JsonObject) = run(args)
}
