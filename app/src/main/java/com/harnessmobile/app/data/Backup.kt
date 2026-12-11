package com.harnessmobile.app.data

import com.harnessmobile.app.HarnessApp
import com.harnessmobile.app.agent.Shortcut
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** One file with what makes Digit yours on a new phone. API keys, tokens and the cloud login never go in. */
@Serializable
data class BackupFile(
    val format: String = FORMAT,
    val version: Int = 1,
    val app: String = "",
    val createdAt: Long = 0,
    val settings: AppSettings = AppSettings(),
    val shortcuts: List<Shortcut> = emptyList(),
    val memory: List<String> = emptyList(),
    val lessons: List<Lesson> = emptyList(),
) {
    companion object { const val FORMAT = "digit-backup" }
}

object Backup {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val SECRET_HEADER = Regex("""(?i)(auth|key|token|secret|cookie|password|senha)""")

    /** Settings without anything secret or tied to this phone's account. */
    fun clean(s: AppSettings): AppSettings = s.copy(
        providers = s.providers.map { p -> p.copy(headers = p.headers.filterKeys { !SECRET_HEADER.containsMatchIn(it) }, noBalanceAt = 0, blockedUntil = 0) },
        integrations = emptyList(),
        cloudEmail = null, lastSyncAt = 0,
    )

    fun build(settings: AppSettings, shortcuts: List<Shortcut>, memory: List<String>, lessons: List<Lesson>, version: String, now: Long) =
        BackupFile(app = version, createdAt = now, settings = clean(settings), shortcuts = shortcuts, memory = memory, lessons = lessons)

    fun encode(b: BackupFile): String = json.encodeToString(BackupFile.serializer(), b)

    fun decode(text: String): BackupFile {
        val b = json.decodeFromString(BackupFile.serializer(), text)
        require(b.format == BackupFile.FORMAT) { "Este arquivo não é um backup do Digit" }
        return b
    }

    /**
     * Settings after restoring [b] over [current]: imported providers, routines and skills are added (same id = the
     * backup's version), with routines paused for review; keys already on this phone stay; the cloud login stays.
     */
    fun merge(current: AppSettings, b: BackupFile): AppSettings {
        val i = clean(b.settings)
        return i.copy(
            providers = i.providers + current.providers.filter { c -> i.providers.none { it.id == c.id } },
            activeProviderId = i.activeProviderId ?: current.activeProviderId,
            integrations = current.integrations,
            routines = i.routines.map { it.copy(enabled = false) } + current.routines.filter { c -> i.routines.none { it.id == c.id } },
            skills = i.skills + current.skills.filter { c -> i.skills.none { it.id == c.id } },
            projects = i.projects + current.projects.filter { c -> i.projects.none { it.id == c.id } },
            cloudUrl = current.cloudUrl.ifBlank { i.cloudUrl }, cloudEmail = current.cloudEmail, lastSyncAt = current.lastSyncAt,
            bubbleY = current.bubbleY,
        )
    }

    fun export(app: HarnessApp): String = encode(build(
        app.settings.settings.value, app.shortcuts.all.value, app.memory.facts.value.map { it.text }, app.lessons.all.value,
        com.harnessmobile.app.BuildConfig.VERSION_NAME, System.currentTimeMillis(),
    ))

    /** Restores a backup and says what came in and what is still missing (keys). */
    fun import(app: HarnessApp, text: String): String {
        val b = decode(text)
        app.settings.update { merge(it, b) }
        val shortcuts = app.shortcuts.importJson(Json.encodeToString(ListSerializer(Shortcut.serializer()), b.shortcuts))
        val before = app.memory.facts.value.size
        b.memory.forEach { m -> runCatching { app.memory.add(m) } }
        val facts = (app.memory.facts.value.size - before).coerceAtLeast(0)
        var lessons = 0
        b.lessons.forEach { l -> if (app.lessons.add(l.app, l.text) != null) lessons++ }
        com.harnessmobile.app.routines.RoutineEngine.rescheduleAll(app)
        val s = app.settings.settings.value
        val noKey = s.providers.count { !app.settings.hasApiKey(it.id) }
        return buildString {
            append("Backup restaurado: ${b.settings.routines.size} rotina(s) pausada(s), $shortcuts atalho(s), $facts memória(s), $lessons lição(ões)")
            if (noKey > 0) append(". Cole a chave de $noKey provedor(es) em Modelos")
        }
    }
}
