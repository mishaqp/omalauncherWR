package dev.omalauncher.eta

internal enum class EtaTaskSignal { Quiet, Offline, Waiting, Reconnecting, Online, Resumed }

internal data class EtaTaskHealth(
    val lastProgress: Long,
    private val blocked: Boolean = false,
    private val retryAt: Long? = null,
    private val waiting: Boolean = false,
    private val reconnecting: Boolean = false,
    private val offline: Boolean = false,
    private val onlineAt: Long? = null,
    private val pendingReply: Boolean = false,
    private val resumedAt: Long? = null,
) {
    fun progress(now: Long, run: EtaRunTelemetry?, blocked: Boolean, response: Boolean = false): EtaTaskHealth {
        val retry = run != null && (run.apiRetry > 0 || run.codex?.retrying == true) && when (run.retryIssue) {
            EtaDiagnosticsIssue.Network, EtaDiagnosticsIssue.StreamInterrupted, EtaDiagnosticsIssue.TurnTimeout -> true
            else -> false
        }
        val waiting = run?.waitingForNetwork == true
        val resumed = pendingReply && response && !offline && !waiting && !retry
        return copy(lastProgress = now, blocked = blocked || run?.ended != null, retryAt = run?.retryAt,
            waiting = waiting, reconnecting = retry, pendingReply = retry || waiting || pendingReply && !resumed,
            resumedAt = when {
                waiting || retry -> null
                resumed -> now
                else -> resumedAt
            })
    }

    fun network(now: Long, status: EtaNetworkStatus): EtaTaskHealth = when {
        status == EtaNetworkStatus.Offline -> copy(offline = true, onlineAt = null, resumedAt = null, pendingReply = true)
        status == EtaNetworkStatus.Available && offline -> copy(offline = false, onlineAt = now)
        else -> this
    }

    fun status(now: Long): EtaTaskSignal? = when {
        blocked -> null
        waiting -> EtaTaskSignal.Waiting
        offline -> EtaTaskSignal.Offline
        resumedAt != null && now - resumedAt < 12_000 -> EtaTaskSignal.Resumed
        onlineAt != null && now - onlineAt < 12_000 -> EtaTaskSignal.Online
        now - maxOf(lastProgress, retryAt ?: 0L, onlineAt ?: 0L) >= 120_000 -> EtaTaskSignal.Quiet
        reconnecting -> EtaTaskSignal.Reconnecting
        else -> null
    }
}
