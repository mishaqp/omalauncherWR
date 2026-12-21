package dev.omalauncher.eta

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

internal data class EtaRestartRequest(val revision: String, val thread: String, val requestId: String)

internal fun EtaHistorySnapshot.restartRequest(): EtaRestartRequest? {
    val version = revision ?: return null
    val thread = localCodex?.takeIf { it.agent == EtaConsoleAgent.Codex }?.threadId ?: return null
    val request = messages.lastOrNull()?.takeIf { it.role == "user" && !it.liveClarification }?.requestId ?: return null
    return if (inFlight) EtaRestartRequest(version, thread, request) else null
}

internal fun Flow<EtaRestartRequest?>.restartChecksForSurface() = filterNotNull().distinctUntilChanged()

internal fun EtaLocalCodexEvent.confirmsDelivery() =
    this == EtaLocalCodexEvent.TurnAccepted || this == EtaLocalCodexEvent.TurnActive ||
        this is EtaLocalCodexEvent.Text || this is EtaLocalCodexEvent.Approval ||
        this is EtaLocalCodexEvent.Done || this is EtaLocalCodexEvent.Activity

internal class EtaLocalSubmission(private val original: EtaDraft) {
    var pending = true
        private set

    fun onCheckpoint(team: Boolean, ephemeral: Boolean, current: EtaDraft): EtaDraft? =
        if (team && !ephemeral) consume(current) else null

    fun consume(event: EtaLocalCodexEvent, current: EtaDraft): EtaDraft? =
        if (event == EtaLocalCodexEvent.TurnSent || event.confirmsDelivery()) consume(current) else null

    fun finish(ready: Boolean, failure: String?, current: EtaDraft): EtaDraft? {
        if (!ready || failure in setOf("options_unavailable", "images_not_supported", "frame_too_large", "startup_timeout")) return null
        return consume(current)
    }

    private fun consume(current: EtaDraft): EtaDraft? {
        if (!pending) return null
        pending = false
        return etaConsumeSentDraft(original, current)
    }
}
