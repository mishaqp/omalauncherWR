package dev.omalauncher.eta

internal enum class EtaImageDelivery { Sending, Sent }

internal const val ETA_CODEX_RETRY_COUNT_LIMIT = 255

internal data class EtaRunTelemetry(
    val began: Long,
    val ended: Long? = null,
    val outcome: EtaRunOutcome? = null,
    val firstReply: Long? = null,
    val round: Int = 0,
    val phase: EtaPhase = EtaPhase.Requesting,
    val toolCount: Int = 0,
    val summary: String = "",
    val image: EtaImageDelivery? = null,
    val agentReady: Long? = null,
    val toolActivity: EtaToolActivityTime? = null,
    val qwenOpen: EtaQwenSessionOpen? = null,
    val turnSent: Long? = null,
    val turnAccepted: Long? = null,
    val retryCount: Int = 0,
    val retryIssue: EtaDiagnosticsIssue? = null,
)

internal data class EtaToolActivityTime(val elapsedMillis: Long, val activeSince: Long? = null) {
    fun millisAt(now: Long): Long = elapsedMillis + (activeSince?.let { (now - it).coerceAtLeast(0) } ?: 0L)
}

internal class EtaLocalRunTiming {
    var readyAt: Long? = null
        private set
    var turnSent: Long? = null
        private set
    var turnAccepted: Long? = null
        private set
    var retryCount = 0
        private set
    var retryIssue: EtaDiagnosticsIssue? = null
        private set
    var qwenOpen: EtaQwenSessionOpen? = null
        private set
    var firstReply: Long? = null
        private set
    var toolActivity: EtaToolActivityTime? = null
        private set
    private val activeTools = mutableSetOf<String>()
    private var waiting = false
    private var ended = false

    fun record(event: EtaLocalCodexEvent, now: Long): Boolean {
        if (ended) return false
        when (event) {
            is EtaLocalCodexEvent.Ready -> {
                if (readyAt != null) return false
                readyAt = now
                qwenOpen = event.qwenOpen
            }
            EtaLocalCodexEvent.TurnSent -> {
                if (turnSent != null) return false
                turnSent = now
            }
            EtaLocalCodexEvent.TurnAccepted -> {
                if (turnAccepted != null) return false
                turnAccepted = now
            }
            is EtaLocalCodexEvent.TurnRetry -> {
                retryCount = (retryCount + 1).coerceAtMost(ETA_CODEX_RETRY_COUNT_LIMIT)
                retryIssue = event.issue
            }
            is EtaLocalCodexEvent.Text -> {
                if (firstReply != null || event.delta.isBlank()) return false
                firstReply = now
            }
            is EtaLocalCodexEvent.Activity -> {
                val id = event.toolId ?: return false
                val changed = if (event.completed) activeTools.remove(id) else activeTools.size < 256 && activeTools.add(id)
                if (!changed) return false
                updateToolWindow(now)
            }
            is EtaLocalCodexEvent.Done, is EtaLocalCodexEvent.Failed, is EtaLocalCodexEvent.Limited,
            EtaLocalCodexEvent.Interrupted -> finish(now)
            else -> return false
        }
        return true
    }

    fun waitingForUser(waiting: Boolean, now: Long) {
        this.waiting = waiting
        updateToolWindow(now)
    }

    fun finish(now: Long) {
        ended = true
        activeTools.clear()
        updateToolWindow(now)
    }

    private fun updateToolWindow(now: Long) {
        val current = toolActivity
        if (activeTools.isNotEmpty() && !waiting && !ended) {
            if (current?.activeSince == null) toolActivity = EtaToolActivityTime(current?.elapsedMillis ?: 0L, now)
        } else if (current?.activeSince != null) {
            toolActivity = EtaToolActivityTime(current.millisAt(now))
        }
    }
}
