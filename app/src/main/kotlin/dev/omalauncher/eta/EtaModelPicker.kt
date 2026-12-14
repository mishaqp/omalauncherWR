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

internal fun etaModelMatches(
    query: String, filter: EtaModelFilter, provider: EtaProviderId?, profiles: List<EtaConfig>,
    labels: List<Pair<EtaConsoleAgent, String>>, consoleTitle: String, favorites: List<EtaConsoleFavorite>,
): EtaModelMatches {
    val needle = query.trim()
    fun String.matchesQuery() = contains(needle, ignoreCase = true)
    val api = if (filter == EtaModelFilter.Arch) emptyMap() else profiles.filter {
        (filter != EtaModelFilter.Api || provider == null || it.provider == provider) &&
            (it.modelLabel.matchesQuery() || it.model.matchesQuery() || it.provider.label.matchesQuery())
    }.groupBy(EtaConfig::provider)
    if (filter == EtaModelFilter.Api) return EtaModelMatches(api, emptyList(), emptyList())
    val agents = labels.filter { (agent, name) ->
        name.matchesQuery() || agent.bin.matchesQuery() || consoleTitle.matchesQuery()
    }
    val saved = favorites.filter { favorite ->
        agents.any { it.first == favorite.agent } || favorite.settings.model?.matchesQuery() == true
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
