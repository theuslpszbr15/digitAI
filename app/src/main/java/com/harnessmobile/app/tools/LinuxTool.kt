package com.harnessmobile.app.tools

import com.harnessmobile.app.linux.LinuxEnvironment
import kotlinx.serialization.json.JsonObject

fun linuxTools(linux: LinuxEnvironment): List<Tool> = listOf(LinuxTool(linux))

private class LinuxTool(private val linux: LinuxEnvironment) : Tool {
    override val name = "linux"
    override val group = ToolGroups.FILES
    override val description =
        "Executa um comando num Linux de verdade (Alpine) dentro do app, sem root, com a pasta do workspace em /workspace. " +
            "Use para o que o shell do Android não tem: apk add python3/git/curl/nodejs, rodar scripts, compilar, processar dados. " +
            "O sistema é baixado (~4 MB) na primeira vez. Cada chamada é um /bin/sh novo: o que fica de uma para outra são os arquivos " +
            "(em /root e /workspace), não variáveis nem diretório atual. Para instalar pacotes: apk add --no-cache <pacote>."
    override val parameters = schema {
        string("command", "Comando de shell (sh)", required = true)
        integer("timeout_seconds", "Limite de tempo em segundos (padrão 60, máximo 600)")
    }

    override fun mustApprove(args: JsonObject) = true
    override fun approvalDetail(args: JsonObject) = "Executar no Linux embutido:\n${args.str("command").orEmpty().take(600)}"

    override suspend fun execute(args: JsonObject): ToolOutput {
        if (!linux.supported()) throw ToolException("O Linux embutido só funciona em aparelhos ARM64. Use o tool shell (Android).")
        val command = args.reqStr("command")
        val timeout = (args.int("timeout_seconds") ?: 60).coerceIn(1, 600)
        val result = try {
            linux.run(command, timeout)
        } catch (e: java.io.IOException) {
            throw ToolException("Não consegui preparar o Linux: ${e.message}")
        }
        val header = when {
            result.timedOut -> "TEMPO ESGOTADO após $timeout s (processo encerrado)"
            else -> "código de saída ${result.exitCode}"
        }
        return ToolOutput("$header\n${result.output}".trimEnd())
    }
}
