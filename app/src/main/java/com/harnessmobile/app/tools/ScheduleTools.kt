package com.harnessmobile.app.tools

import android.content.Context
import com.harnessmobile.app.schedule.ScheduleRules
import com.harnessmobile.app.schedule.ScheduleStore
import com.harnessmobile.app.schedule.ScheduledTask
import com.harnessmobile.app.schedule.Scheduler
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import java.util.UUID

fun scheduleTools(context: Context, store: ScheduleStore): List<Tool> = listOf(ScheduleTaskTool(context, store))

private class ScheduleTaskTool(private val context: Context, private val store: ScheduleStore) : Tool {
    override val name = "schedule_task"
    override val group = ToolGroups.AGENT
    override val description =
        "Agenda uma tarefa para o Digit executar sozinho depois, mesmo com o app fechado (ex.: \"todo dia às 7h, resuma meus compromissos\"). " +
            "Ações: create, list, delete. O 'prompt' é o pedido completo, como o usuário escreveria no chat; quando rodar, ninguém estará olhando " +
            "e ações que pedem aprovação serão negadas. Criar pede aprovação do usuário."
    override val parameters = schema {
        string("action", "Ação", required = true, enum = listOf("create", "list", "delete"))
        string("title", "Nome curto da tarefa (create)")
        string("prompt", "O que fazer quando disparar (create)")
        string("repeat", "Repetição (create)", enum = ScheduledTask.repeats)
        string("time", "Horário HH:MM no fuso do celular (once/daily/weekdays)")
        string("date", "Data yyyy-MM-dd (once). Sem data: hoje ou amanhã, o que vier primeiro")
        integer("interval_minutes", "Minutos entre execuções (interval, mínimo ${ScheduledTask.MIN_INTERVAL_MINUTES})")
        string("id", "Id da tarefa (delete)")
    }

    override fun needsApproval(args: JsonObject) = args.str("action") == "create"

    override suspend fun execute(args: JsonObject): ToolOutput = when (args.reqStr("action")) {
        "list" -> ToolOutput(
            store.tasks.value.takeIf { it.isNotEmpty() }?.joinToString("\n") {
                "${it.id} · ${it.title} · ${ScheduleRules.describe(it)}${if (it.enabled) "" else " (desligada)"}"
            } ?: "(nenhuma tarefa agendada)",
        )
        "delete" -> {
            val id = args.reqStr("id")
            if (!store.remove(id)) throw ToolException("Tarefa não encontrada.")
            Scheduler.cancel(context, id)
            ToolOutput("Tarefa removida.")
        }
        "create" -> create(args)
        else -> throw ToolException("Ação inválida.")
    }

    private fun create(args: JsonObject): ToolOutput {
        val now = System.currentTimeMillis()
        val prompt = args.reqStr("prompt").take(2_000)
        val title = (args.str("title") ?: prompt).take(60)
        val repeat = args.str("repeat") ?: ScheduledTask.ONCE
        if (repeat !in ScheduledTask.repeats) throw ToolException("repeat deve ser um de: ${ScheduledTask.repeats.joinToString()}")
        val task = when (repeat) {
            ScheduledTask.INTERVAL -> {
                val every = args.int("interval_minutes") ?: throw ToolException("Informe interval_minutes.")
                ScheduledTask(newId(), title, prompt, repeat, intervalMinutes = every.coerceAtLeast(ScheduledTask.MIN_INTERVAL_MINUTES), createdAt = now)
            }
            else -> {
                val minutes = ScheduleRules.parseTime(args.reqStr("time")) ?: throw ToolException("Horário inválido; use HH:MM.")
                if (repeat == ScheduledTask.ONCE) {
                    val at = try {
                        ScheduleRules.oneOffAt(args.str("date"), minutes, now)
                    } catch (e: Exception) {
                        throw ToolException("Data inválida; use yyyy-MM-dd (hoje é ${LocalDate.now()}).")
                    }
                    if (at <= now) throw ToolException("Esse horário já passou.")
                    ScheduledTask(newId(), title, prompt, repeat, at = at, createdAt = now)
                } else ScheduledTask(newId(), title, prompt, repeat, timeMinutes = minutes, createdAt = now)
            }
        }
        try {
            store.put(task)
        } catch (e: IllegalArgumentException) {
            throw ToolException(e.message ?: "Inválido")
        }
        Scheduler.reschedule(context, task)
        val exact = if (Scheduler.canScheduleExact(context)) "" else " Atenção: sem a permissão de alarmes exatos o Android pode atrasar alguns minutos (Configurações › Agenda)."
        return ToolOutput("Agendado (id ${task.id}): ${ScheduleRules.describe(task)}.$exact")
    }

    private fun newId() = UUID.randomUUID().toString().take(8)
}
