package dev.omalauncher.eta

internal enum class EtaImageDelivery { Sending, Sent }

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
)

internal data class EtaToolActivityTime(val elapsedMillis: Long, val activeSince: Long? = null) {
    fun millisAt(now: Long): Long = elapsedMillis + (activeSince?.let { (now - it).coerceAtLeast(0) } ?: 0L)
}

internal class EtaLocalRunTiming {
    var readyAt: Long? = null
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
            is EtaLocalCodexEvent.Text -> {
                if (firstReply != null || event.delta.isBlank()) return false
                firstReply = now
            }
            is EtaLocalCodexEvent.Activity -> {
                val id = event.toolId?.takeIf { event.kind != "retry" } ?: return false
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
