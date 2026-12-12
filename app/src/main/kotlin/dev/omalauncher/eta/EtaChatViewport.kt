package dev.omalauncher.eta

internal class EtaChatViewportEvents(initialReveal: Int) {
    private var lastReveal = initialReveal
    private var wasScrolling = false

    fun reveal(value: Int, jumping: Boolean): Boolean {
        if (value == lastReveal) return false
        lastReveal = value
        return !jumping
    }

    fun followAfterScroll(following: Boolean, scrolling: Boolean, canScrollForward: Boolean): Boolean {
        val moved = scrolling || wasScrolling
        wasScrolling = scrolling
        return if (moved) !canScrollForward else following
    }
}

internal data class EtaBottomTarget(val index: Int, val viewportHeight: Int, val rowHeight: Int)

internal fun etaBottomTarget(
    totalItems: Int, viewportHeight: Int, rowHeight: Int, following: Boolean, canScrollForward: Boolean,
): EtaBottomTarget? {
    if (!following || !canScrollForward || totalItems <= 1 || viewportHeight <= 0) return null
    return EtaBottomTarget(totalItems - 1, viewportHeight, rowHeight)
}

internal fun etaChatNoticeLimit(viewportDp: Float, fontScale: Float): Float {
    val available = (viewportDp - etaComposerBaseHeight(fontScale)).coerceAtLeast(0f)
    val reserve = (available - etaChatHeaderHeight.value).coerceAtLeast(0f)
    return minOf(220f, viewportDp * .32f, available / 2f, maxOf(48f, reserve))
}

internal fun etaHeaderConnection(
    loading: Boolean, archAvailable: Boolean, offline: Boolean, run: EtaRunTelemetry?,
): EtaArchConnection = when {
    loading -> EtaArchConnection.Connecting
    !archAvailable -> EtaArchConnection.Disconnected
    offline -> EtaArchConnection.Offline
    run?.ended == null && run?.codex?.retrying == true && run.retryIssue == EtaDiagnosticsIssue.Network ->
        EtaArchConnection.Reconnecting
    run?.codex != null && run.ended == null && run.agentReady == null -> EtaArchConnection.Starting
    else -> EtaArchConnection.Ready
}
