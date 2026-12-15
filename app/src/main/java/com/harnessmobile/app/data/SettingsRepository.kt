package com.harnessmobile.app.data

import android.content.Context
import com.harnessmobile.app.llm.ProviderConfig
import com.harnessmobile.app.mcp.McpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Pasted keys often carry a trailing newline/space, wrapping quotes, a `Bearer ` prefix or zero-width characters
 * from chat apps and web pages; any of them makes the provider answer "invalid key".
 */
fun cleanSecret(raw: String): String =
    raw.replace(Regex("[\\u200B-\\u200D\\uFEFF\\u00A0\\u2060]"), "")
        .trim()
        .removePrefix("Bearer ").removePrefix("bearer ")
        .trim().trim('"', '\'', '`', '“', '”', '‘', '’')
        .replace(Regex("\\s+"), "")

@Serializable
data class SyncedSettings(
    val providers: List<ProviderConfig> = emptyList(),
    val activeProviderId: String? = null,
    val maxSteps: Int = 30,
    val confirmSensitive: Boolean = true,
    val extraInstructions: String = "",
    val theme: String = "escuro",
    val mcpServers: List<McpServer> = emptyList(),
    val disabledToolGroups: List<String> = emptyList(),
    val fallbackProviderId: String? = null,
    /** Rotinas, skills and projects travel with the settings; routines arriving on another phone stay paused there. */
    val routines: List<com.harnessmobile.app.routines.Routine>? = null,
    val skills: List<Skill>? = null,
    val projects: List<Project>? = null,
)

internal const val DEFAULT_BUBBLE_COLOR = "#8AB4FF"

@Serializable
data class AppSettings(
    val providers: List<ProviderConfig> = emptyList(),
    val activeProviderId: String? = null,
    val integrations: List<String> = emptyList(),
    val maxSteps: Int = 30,
    val confirmSensitive: Boolean = true,
    val extraInstructions: String = "",
    val theme: String = "escuro",
    val mcpServers: List<McpServer> = emptyList(),
    val disabledToolGroups: List<String> = emptyList(),
    val fallbackProviderId: String? = null,
    /** Seconds without any data from the model before the request is abandoned (and the fallback model tried). */
    val stallSeconds: Int = 60,
    /** Approximate prompt size (tokens) above which old tool output is trimmed and the history summarized. */
    val contextBudgetTokens: Int = 48_000,
    /** Packages the agent may never act on (Agente › Apps proibidos). Local only: never synced. */
    val blockedApps: List<String> = emptyList(),
    /** Packages where typing and ordinary taps run without asking ("Sempre neste app"). Local only. */
    val trustedApps: List<String> = emptyList(),
    /** Turn Digit's Accessibility off by itself when a bank app opens (banks flag sideloaded Accessibility apps). */
    val autoOffInBanks: Boolean = true,
    /** Local mode: only models on this phone or the local network, no web tools, no cloud sync. */
    val localOnly: Boolean = false,
    /** Keep a small masked screenshot after each action, to export the run as a GIF. Off by default (privacy). */
    val recordFrames: Boolean = false,
    /** Continuous voice while the agent works: stop, pause, resume or correct it by speaking. */
    val voiceMode: Boolean = false,
    /** Apps whose notifications the agent summarizes or reacts to (Automação por notificação). */
    val notifRules: List<NotifRule> = emptyList(),
    /** After a task, suggest facts worth remembering (one short extra model call); nothing is saved without a tap. */
    val autoMemory: Boolean = true,
    /** Projetos: named instructions; new conversations go into the active one. */
    val projects: List<Project> = emptyList(),
    val activeProjectId: String? = null,
    /** Gatilhos: a routine that runs when the phone starts charging, a headset is plugged in or Wi-Fi connects. */
    val triggers: List<TriggerRule> = emptyList(),
    /** Rotinas visuais (trigger + action blocks). New ones start paused. */
    val routines: List<com.harnessmobile.app.routines.Routine> = emptyList(),
    /** "Ok Digit": on-device wake phrase. Off by default. */
    val wakeWord: Boolean = false,
    /** Conversa por voz on top of Ok Digit: confirm and approve by voice, the answer is spoken and a follow-up is heard. */
    val wakeSpeak: Boolean = true,
    /** Modo carro: apps whose notifications may be read aloud and answered by voice. Empty = none. */
    val carApps: List<String> = emptyList(),
    /** Hibernar apps: only the apps the user picked, each with its own rule. */
    val hibernate: List<com.harnessmobile.app.hibernate.HibernateRule> = emptyList(),
    /** When the main model and the reserve fail (limit, no balance, down), try any other provider that has a key. */
    val autoFallback: Boolean = true,
    /** Modo econômico: shorter tool descriptions, one screen kept, smaller tool outputs, earlier summaries, smaller screenshots. */
    val economyMode: Boolean = false,
    /** Skills: instruction packs the agent loads with load_skill when a task matches their description. */
    val skills: List<Skill> = emptyList(),
    /** Provider and model for generate_image (OpenAI-compatible /images/generations); null provider = the active one. */
    val imageProviderId: String? = null,
    val imageModel: String = "",
    /** Floating bubble over other apps while the agent works, and where the user left it (fraction of screen height). */
    val bubbleEnabled: Boolean = true,
    val bubbleY: Float = 0.32f,
    /** Bolha personalizada: ring color while working, size (P, M, G) and what the label beside it shows. */
    val bubbleColor: String = DEFAULT_BUBBLE_COLOR,
    val bubbleSize: String = "M",
    val bubbleShows: List<String> = listOf("acao"),
    /** Controlar o PC: address and name of the paired Digit PC (the token stays in the encrypted store). */
    val pcHost: String = "",
    val pcName: String = "",
    /** When this phone was let in by the PC; 0 = not connected (the token was dropped or refused). */
    val pcPairedAt: Long = 0,
    /** Tela no PC "Fora de casa": also reachable through the cloud relay of the signed-in account. Off by default. */
    val mirrorRemote: Boolean = false,
    /** Money limits in US dollars, from the prices set per provider (0 = no limit). */
    val runCostLimitUsd: Double = 0.0,
    val dailyCostLimitUsd: Double = 0.0,
    /** Router: short, simple requests go to this provider; the rest to the active one. Null = off. */
    val routerSimpleProviderId: String? = null,
    /** Estimated tokens one request may spend before it stops (0 = no limit). */
    val runTokenLimit: Int = 300_000,
    val cloudUrl: String = "",
    val cloudEmail: String? = null,
    val lastSyncAt: Long = 0,
    val settingsUpdatedAt: Long = 0,
) {
    val activeProvider: ProviderConfig? get() = providers.firstOrNull { it.id == activeProviderId } ?: providers.firstOrNull()
    val fallbackProvider: ProviderConfig? get() = providers.firstOrNull { it.id == fallbackProviderId && it.id != activeProvider?.id }

    internal fun migrateBubbleColor(): AppSettings =
        if (bubbleColor.equals("#3FB950", ignoreCase = true)) copy(bubbleColor = DEFAULT_BUBBLE_COLOR) else this

    /** The part shared across devices. API keys and integration tokens are never included. */
    val synced get() = SyncedSettings(providers, activeProviderId, maxSteps, confirmSensitive, extraInstructions, theme, mcpServers, disabledToolGroups, fallbackProviderId, routines, skills, projects)

    fun withSynced(s: SyncedSettings) = copy(
        providers = s.providers, activeProviderId = s.activeProviderId, maxSteps = s.maxSteps,
        confirmSensitive = s.confirmSensitive, extraInstructions = s.extraInstructions, theme = s.theme,
        mcpServers = s.mcpServers, disabledToolGroups = s.disabledToolGroups, fallbackProviderId = s.fallbackProviderId,
        // A routine only fires where the user turned it on: keep this phone's on/off, new arrivals start paused.
        routines = s.routines?.map { r -> r.copy(enabled = routines.firstOrNull { it.id == r.id }?.enabled ?: false) } ?: routines,
        skills = s.skills ?: skills,
        projects = s.projects ?: projects,
    )
}

/** Non-secret settings live in SharedPreferences as JSON; keys/tokens go to [SecureStore]. */
class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val secure = SecureStore(context)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun load(): AppSettings {
        val raw = prefs.getString(KEY, null) ?: return AppSettings()
        val stored = runCatching { json.decodeFromString<AppSettings>(raw) }.getOrNull() ?: return AppSettings()
        val settings = stored.migrateBubbleColor()
        if (settings !== stored) save(settings)
        return settings
    }

    private fun save(settings: AppSettings) {
        prefs.edit().putString(KEY, json.encodeToString(settings)).apply()
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val current = _settings.value
        var next = transform(current)
        if (next.synced != current.synced && next.settingsUpdatedAt == current.settingsUpdatedAt) {
            next = next.copy(settingsUpdatedAt = System.currentTimeMillis())
        }
        save(next)
        _settings.value = next
    }

    var cloudToken: String?
        get() = secure.get("cloud:token")
        set(value) = secure.put("cloud:token", value)

    fun saveProvider(config: ProviderConfig, apiKey: String?) {
        if (apiKey != null) secure.put(providerKey(config.id), cleanSecret(apiKey))
        update { s ->
            val others = s.providers.filterNot { it.id == config.id }
            s.copy(providers = others + config, activeProviderId = s.activeProviderId ?: config.id)
        }
    }

    fun deleteProvider(id: String) {
        secure.put(providerKey(id), null)
        update { s ->
            val rest = s.providers.filterNot { it.id == id }
            s.copy(providers = rest, activeProviderId = if (s.activeProviderId == id) rest.firstOrNull()?.id else s.activeProviderId)
        }
    }

    fun apiKey(providerId: String): String = secure.get(providerKey(providerId)).orEmpty()
    fun hasApiKey(providerId: String) = secure.has(providerKey(providerId))

    fun saveIntegration(name: String, token: String) {
        secure.put(integrationKey(name), cleanSecret(token))
        update { s -> s.copy(integrations = (s.integrations - name + name).sorted()) }
    }

    fun deleteIntegration(name: String) {
        secure.put(integrationKey(name), null)
        update { s -> s.copy(integrations = s.integrations - name) }
    }

    fun integrationToken(name: String): String? =
        settings.value.integrations.firstOrNull { it.equals(name, ignoreCase = true) }?.let { secure.get(integrationKey(it)) }

    private fun providerKey(id: String) = "provider:$id"
    private fun integrationKey(name: String) = "integration:$name"

    private companion object {
        const val KEY = "app_settings"
    }
}

/** One app watched by the notification automation: [mode] "summary" (resume and notify) or "routine" (run [routine]). */
@kotlinx.serialization.Serializable
data class NotifRule(val pkg: String, val label: String = pkg, val mode: String = "summary", val routine: String = "", val enabled: Boolean = true)

@kotlinx.serialization.Serializable
data class Project(val id: String, val name: String, val instructions: String = "")

/** [event]: "charging", "headset", "wifi". The routine runs like a scheduled task (anything that asks is refused). */
@kotlinx.serialization.Serializable
data class TriggerRule(val id: String, val event: String, val routine: String, val enabled: Boolean = true)

/** A skill: [description] says when to use it (it goes in every prompt); [body] is loaded only on demand. */
@kotlinx.serialization.Serializable
data class Skill(val id: String, val name: String, val description: String, val body: String, val enabled: Boolean = true, val source: String = "usuário", val approved: Boolean = true) {
    companion object {
        /**
         * Reads a SKILL.md: YAML-like front matter with name and description, then the instructions. Without front
         * matter, the first heading is the name and the first paragraph the description.
         */
        fun parse(text: String, id: String = java.util.UUID.randomUUID().toString().take(8), source: String = "usuário"): Skill? {
            val t = text.replace("\r\n", "\n").trim()
            if (t.isEmpty()) return null
            var name: String? = null
            var description: String? = null
            var body = t
            if (t.startsWith("---")) {
                val end = t.indexOf("\n---", 3)
                if (end > 0) {
                    t.substring(3, end).lines().forEach { line ->
                        val k = line.substringBefore(':').trim().lowercase()
                        val v = line.substringAfter(':', "").trim().trim('"', '\'')
                        if (k == "name" && v.isNotEmpty()) name = v
                        if (k == "description" && v.isNotEmpty()) description = v
                    }
                    body = t.substring(end + 4).trim()
                }
            }
            if (name == null) name = body.lineSequence().firstOrNull { it.startsWith("#") }?.trimStart('#', ' ')
            if (description == null) description = body.split(Regex("\n\\s*\n")).map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }?.replace('\n', ' ')
            val n = name?.take(60)?.takeIf { it.isNotBlank() } ?: return null
            return Skill(id, n, (description ?: n).take(400), body.take(40_000), source = source)
        }
    }
}
