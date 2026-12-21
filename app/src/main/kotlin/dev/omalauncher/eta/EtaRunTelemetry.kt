package dev.omalauncher.eta

internal enum class EtaImageDelivery { Sending, Sent }

internal const val ETA_CODEX_RETRY_COUNT_LIMIT = 255

internal enum class EtaCodexSessionOpen(val wire: String) {
    ColdStart("cold_start"), ColdResume("cold_resume"), Prewarmed("prewarmed"), ReusedThread("reused_thread"),
}

internal enum class EtaCodexFailureCode(val wire: String, val canCheckReply: Boolean = false) {
    ProcessExited("process_exited", true), ReadFailed("io_failed", true), WriteFailed("write_failed", true),
    TurnTimeout("turn_timeout", true), InvalidFrame("invalid_frame"), FrameTooLarge("frame_too_large"),
    ProtocolError("protocol_error"), ProtocolLimit("protocol_limit"), InitializeFailed("initialize_failed"),
    TurnFailed("turn_failed");

    companion object {
        fun decode(value: Any?) = entries.firstOrNull { it.wire == value }
    }
}

internal enum class EtaCodexReplyCheck(val wire: String) {
    Checking("checking"), Found("found"), Unavailable("unavailable"), Interrupted("interrupted"),
}

internal data class EtaCodexProgress(
    val open: EtaCodexSessionOpen? = null,
    val firstModelActivity: Long? = null,
    val retrying: Boolean = false,
    val lastRetryConnection: EtaCodexConnectionError? = null,
    val failureConnection: EtaCodexConnectionError? = null,
    val failureCode: EtaCodexFailureCode? = null,
    val replyCheck: EtaCodexReplyCheck? = null,
) {
    val checkingReply get() = replyCheck == EtaCodexReplyCheck.Checking
}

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
    val codex: EtaCodexProgress? = null,
    val screenStage: EtaReviewStage? = null,
    val cliLaunch: EtaConsoleLaunch? = null,
    val filesReady: Long? = null,
    val firstCliActivity: Long? = null,
    val trace: EtaTraceSnapshot? = null,
    val sessionTag: String? = null,
    val access: EtaAccessGrant? = null,
    val apiRetry: Int = 0,
    val retryAt: Long? = null,
    val reportedTokens: Long = 0,
    val usageReports: Int = 0,
    val breakdown: EtaTokenBreakdown? = null,
    val breakdownReports: Int = 0,
    val waitingForNetwork: Boolean = false,
    val lastInputTokens: Long? = null,
) {
    fun progress(event: EtaEvent.Progress, now: Long) = copy(
        round = event.round, phase = event.phase, toolCount = event.toolCount,
        apiRetry = if (event.retry == null) 0 else apiRetry + 1,
        retryCount = retryCount + if (event.retry == null) 0 else 1,
        retryIssue = event.retry ?: retryIssue,
        retryAt = event.retryDelayMs?.takeIf { event.retry != null && it > 0 }?.let { now + minOf(it, Long.MAX_VALUE - now) },
        firstReply = if (event.phase == EtaPhase.FirstText) firstReply ?: now else firstReply,
        summary = if (event.retry != null || event.round != round && event.phase == EtaPhase.Requesting) "" else summary,
    )
}

internal fun etaSecondsUntil(deadline: Long, now: Long): Long =
    if (now >= deadline) 0 else (deadline - now - 1) / 1000 + 1

internal data class EtaToolActivityTime(val elapsedMillis: Long, val activeSince: Long? = null) {
    fun millisAt(now: Long): Long = elapsedMillis + (activeSince?.let { (now - it).coerceAtLeast(0) } ?: 0L)
}

internal class EtaLocalRunTiming(initialCodex: EtaCodexProgress? = null) {
    var firstActivity: Long? = null
        private set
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
    var codex: EtaCodexProgress? = initialCodex
        private set
    var acceptedNetworkInterruption = false
        private set
    private val activeTools = mutableSetOf<String>()
    private var waiting = false
    private var ended = false

    fun record(event: EtaLocalCodexEvent, now: Long): Boolean {
        if (ended) return false
        when (event) {
            is EtaLocalCodexEvent.CodexOpening -> {
                if (readyAt != null || codex?.open != null && codex?.retrying != true) return false
                codex = (codex ?: EtaCodexProgress()).copy(open = event.route)
            }
            is EtaLocalCodexEvent.Ready -> {
                if (readyAt != null) return false
                readyAt = now
                if (codex?.retrying == true) codex = codex?.copy(retrying = false)
                qwenOpen = event.qwenOpen
            }
            EtaLocalCodexEvent.TurnSent -> {
                if (turnSent != null) return false
                turnSent = now
            }
            EtaLocalCodexEvent.TurnAccepted -> {
                if (turnAccepted == null) turnAccepted = now
                else if (codex?.retrying == true) codex = codex?.copy(retrying = false)
                else return false
            }
            is EtaLocalCodexEvent.CheckingReply -> {
                codex = codex?.copy(retrying = false, failureCode = event.cause, replyCheck = EtaCodexReplyCheck.Checking)
            }
            is EtaLocalCodexEvent.TurnRetry -> {
                retryCount = (retryCount + 1).coerceAtMost(ETA_CODEX_RETRY_COUNT_LIMIT)
                retryIssue = event.issue
                codex = (codex ?: EtaCodexProgress()).copy(retrying = true, lastRetryConnection = event.connection)
            }
            EtaLocalCodexEvent.ModelActivity, is EtaLocalCodexEvent.Approval -> return recordModelActivity(now)
            is EtaLocalCodexEvent.PlanUpdated -> return event.steps.isNotEmpty() && recordModelActivity(now)
            is EtaLocalCodexEvent.Text -> return recordReply(event.delta, now)
            is EtaLocalCodexEvent.Activity -> {
                val activityChanged = recordModelActivity(now)
                val id = event.toolId ?: return activityChanged
                val changed = if (event.completed) activeTools.remove(id) else activeTools.size < 256 && activeTools.add(id)
                if (!changed) return activityChanged
                updateToolWindow(now)
            }
            is EtaLocalCodexEvent.Failed -> {
                acceptedNetworkInterruption = turnAccepted != null && codex != null &&
                    (event.issue == EtaDiagnosticsIssue.Network || event.issue == null && event.reason == "turn_failed" &&
                        codex?.retrying == true && retryIssue == EtaDiagnosticsIssue.Network)
                codex = codex?.copy(failureConnection = event.connection)
                finish(now, event.reason)
            }
            is EtaLocalCodexEvent.Done -> {
                recordReply(event.continuation ?: event.text, now)
                if (codex?.checkingReply == true) codex = codex?.copy(replyCheck = EtaCodexReplyCheck.Found)
                finish(now)
            }
            is EtaLocalCodexEvent.Limited -> {
                recordReply(event.continuation ?: event.text, now)
                finish(now)
            }
            EtaLocalCodexEvent.Interrupted -> finish(now)
            else -> return false
        }
        return true
    }

    fun waitingForUser(waiting: Boolean, now: Long) {
        this.waiting = waiting
        updateToolWindow(now)
    }

    fun finish(now: Long, failure: String? = null) {
        ended = true
        codex = codex?.let { state ->
            val check = when {
                !state.checkingReply -> state.replyCheck
                failure == state.failureCode?.wire -> EtaCodexReplyCheck.Unavailable
                else -> EtaCodexReplyCheck.Interrupted
            }
            state.copy(retrying = false, failureCode = state.failureCode ?: EtaCodexFailureCode.decode(failure), replyCheck = check)
        }
        activeTools.clear()
        updateToolWindow(now)
    }

    private fun recordReply(text: String, now: Long): Boolean {
        if (text.isBlank()) return false
        val activityChanged = recordModelActivity(now)
        if (firstReply != null) return activityChanged
        firstReply = now
        return true
    }

    private fun recordModelActivity(now: Long): Boolean {
        val first = firstActivity == null
        if (first) firstActivity = now
        val state = codex ?: return first
        if (state.firstModelActivity != null && !state.retrying) return false
        codex = state.copy(firstModelActivity = state.firstModelActivity ?: now, retrying = false)
        return true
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
