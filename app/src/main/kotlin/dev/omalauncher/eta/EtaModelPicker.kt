package dev.omalauncher.eta

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job

internal enum class EtaModelFilter { All, Arch, Api }

internal val EtaConsoleFavorite.isFast: Boolean
    get() = when (agent) {
        EtaConsoleAgent.Codex -> settings.speed == "priority"
        EtaConsoleAgent.Qwen -> settings.speed == "true"
        EtaConsoleAgent.OpenCode -> false
    }

internal data class EtaModelMatches(
    val profiles: Map<EtaProviderId, List<EtaConfig>>,
    val agents: List<Pair<EtaConsoleAgent, String>>,
    val favorites: List<EtaConsoleFavorite>,
) {
    val isEmpty get() = profiles.isEmpty() && agents.isEmpty() && favorites.isEmpty()
}

private val modelSpaces = Regex("\\s+")

private fun modelTerms(query: String) = query.trim().takeIf { it.isNotEmpty() }?.split(modelSpaces).orEmpty()

internal fun etaFilteredApiModels(models: List<String>, query: String): List<String> {
    val terms = modelTerms(query)
    return if (terms.isEmpty()) models else models.filter { id -> terms.all { id.contains(it, ignoreCase = true) } }
}

internal fun etaFilteredConsoleModels(models: List<EtaConsoleModelOptions>, query: String): List<EtaConsoleModelOptions> {
    val terms = modelTerms(query)
    return if (terms.isEmpty()) models else models.filter { model ->
        terms.all { model.name.contains(it, ignoreCase = true) || model.id.contains(it, ignoreCase = true) }
    }
}

internal fun etaModelMatches(
    query: String, filter: EtaModelFilter, provider: EtaProviderId?, profiles: List<EtaConfig>,
    labels: List<Pair<EtaConsoleAgent, String>>, consoleTitle: String, favorites: List<EtaConsoleFavorite>,
): EtaModelMatches {
    val terms = modelTerms(query)
    val api = if (filter == EtaModelFilter.Arch) emptyMap() else profiles.filter { profile ->
        (filter != EtaModelFilter.Api || provider == null || profile.provider == provider) && terms.all {
            profile.modelLabel.contains(it, true) || profile.model.contains(it, true) || profile.provider.label.contains(it, true)
        }
    }.groupBy(EtaConfig::provider)
    if (filter == EtaModelFilter.Api) return EtaModelMatches(api, emptyList(), emptyList())
    fun matches(agent: EtaConsoleAgent, name: String?, model: String? = null) = terms.all {
        name?.contains(it, true) == true || agent.bin.contains(it, true) || consoleTitle.contains(it, true) ||
            model?.contains(it, true) == true
    }
    val agents = labels.filter { (agent, name) -> matches(agent, name) }
    val saved = favorites.filter { favorite ->
        matches(favorite.agent, labels.firstOrNull { it.first == favorite.agent }?.second, favorite.settings.model)
    }
    return EtaModelMatches(api, agents, saved)
}

internal class EtaFavoriteLookup {
    private var pending: Job? = null

    suspend fun <T> read(fetch: suspend () -> T): T = coroutineScope {
        check(pending == null)
        pending = coroutineContext.job
        try {
            fetch().also { ensureActive() }
        } finally {
            pending = null
        }
    }

    fun cancel(): Boolean {
        val lookup = pending ?: return false
        lookup.cancel()
        return true
    }
}
