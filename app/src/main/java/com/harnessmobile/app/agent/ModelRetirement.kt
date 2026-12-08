package com.harnessmobile.app.agent

import com.harnessmobile.app.data.AppSettings
import com.harnessmobile.app.data.SettingsRepository
import com.harnessmobile.app.llm.LlmException

/**
 * Providers retire models (NVIDIA answers 410 "reached its end of life"); a retired model left in the quick list fails
 * on every message. When the provider says so, the model leaves the list and the provider moves to another ticked model.
 */
object ModelRetirement {
    fun isRetired(e: LlmException): Boolean {
        val m = e.message.orEmpty().lowercase()
        return e.statusCode == 410 ||
            (e.statusCode == 404 && "model" in m && ("not found" in m || "does not exist" in m || "no longer" in m || "not exist" in m))
    }

    /** Pure part: the provider list without [model], and the model now in use (null when none is left to switch to). */
    fun apply(settings: AppSettings, providerId: String, model: String): Pair<AppSettings, String?> {
        var next: String? = null
        val providers = settings.providers.map { p ->
            if (p.id != providerId) return@map p
            val favorites = p.favorites.filterNot { it == model }
            if (p.model != model) { next = p.model; return@map p.copy(favorites = favorites) }
            next = favorites.firstOrNull()
            p.copy(favorites = favorites, model = next ?: p.model)
        }
        return settings.copy(providers = providers) to next
    }

    fun retire(repo: SettingsRepository, providerId: String, model: String): String? {
        var result: String? = null
        repo.update { s -> apply(s, providerId, model).also { result = it.second }.first }
        return result
    }
}
