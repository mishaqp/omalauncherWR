package dev.omalauncher.eta

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.delay

internal fun etaTurnStatusResource(outcome: EtaRunOutcome?): Int? = when (outcome) {
    EtaRunOutcome.Failed -> R.string.eta_chat_progress_failed
    EtaRunOutcome.Stopped -> R.string.eta_chat_progress_stopped
    EtaRunOutcome.Paused -> R.string.eta_chat_progress_paused
    EtaRunOutcome.Completed, EtaRunOutcome.NeedsInput, null -> null
}

internal sealed interface EtaLiveWorkStatus {
    data class Label(@StringRes val resource: Int, val attempt: Int? = null, val retryAt: Long? = null) : EtaLiveWorkStatus
    data class Step(val text: String) : EtaLiveWorkStatus
    data class Tool(val card: EtaToolCard) : EtaLiveWorkStatus
}

internal fun etaLiveWorkStatus(
    plan: EtaTurnPlan?, run: EtaRunTelemetry?, cards: List<EtaToolCard>, waitingForUser: Boolean, hasVisibleText: Boolean,
    consoleAgent: EtaConsoleAgent? = null,
    controlPhase: EtaControlPhase? = null,
): EtaLiveWorkStatus {
    controlPhase?.label()?.let { return EtaLiveWorkStatus.Label(it) }
    if (waitingForUser) return EtaLiveWorkStatus.Label(R.string.eta_chat_status_wait)
    if (run != null && run.apiRetry > 0 && run.ended == null) {
        val label = when (run.retryIssue) {
            EtaDiagnosticsIssue.Network, EtaDiagnosticsIssue.StreamInterrupted, EtaDiagnosticsIssue.TurnTimeout -> R.string.eta_codex_network_retry
            else -> R.string.eta_codex_request_retry
        }
        return EtaLiveWorkStatus.Label(label, run.apiRetry, run.retryAt)
    }
    val codex = run?.codex
    if (codex?.checkingReply == true) return EtaLiveWorkStatus.Label(R.string.eta_codex_checking_reply)
    if (run != null && codex?.retrying == true) {
        val label = if (run.retryIssue == EtaDiagnosticsIssue.Network) R.string.eta_codex_network_retry else R.string.eta_codex_request_retry
        return EtaLiveWorkStatus.Label(label, run.retryCount)
    }
    cards.lastOrNull { it.status == EtaToolStatus.Running }?.let { return EtaLiveWorkStatus.Tool(it) }
    run?.screenStage?.let { return EtaLiveWorkStatus.Label(it.screenLabel()) }
    if (run?.phase == EtaPhase.FirstText && (hasVisibleText || run.firstReply != null)) {
        return EtaLiveWorkStatus.Label(R.string.eta_chat_model_replying)
    }
    plan?.takeIf { it.outcome == null }?.steps?.firstOrNull { it.status == EtaPlanStatus.Active }
        ?.let { return EtaLiveWorkStatus.Step(it.text) }
    return EtaLiveWorkStatus.Label(when {
        hasVisibleText && run == null -> R.string.eta_chat_model_replying
        hasVisibleText || run?.firstReply != null -> R.string.eta_chat_status_running
        run != null && codex != null -> when {
            run.agentReady == null -> R.string.eta_codex_starting
            run.turnAccepted == null -> R.string.eta_codex_sending
            codex.firstModelActivity == null -> R.string.eta_codex_waiting_for_model
            else -> R.string.eta_chat_status_running
        }
        consoleAgent == EtaConsoleAgent.OpenCode && run?.agentReady == null -> R.string.eta_activity_start_opencode
        consoleAgent == EtaConsoleAgent.Qwen || consoleAgent == EtaConsoleAgent.OpenCode || run?.qwenOpen != null -> when {
            run?.agentReady == null -> R.string.eta_activity_start_qwen
            run.firstCliActivity != null -> R.string.eta_chat_status_running
            run.turnSent == null -> R.string.eta_codex_sending
            else -> R.string.eta_codex_waiting_for_model
        }
        run?.image == EtaImageDelivery.Sending -> R.string.eta_chat_image_sending
        run?.showImageDelivery() == true -> R.string.eta_chat_image_sent_wait
        run?.phase == EtaPhase.Requesting && run.round > 0 -> R.string.eta_codex_waiting_for_model
        else -> R.string.eta_chat_status_running
    })
}

@Composable
internal fun etaTurnStatusText(plan: EtaTurnPlan?, run: EtaRunTelemetry?, cards: List<EtaToolCard>, waitingForUser: Boolean): String? {
    val outcome = plan?.outcome ?: run?.outcome
    if (outcome != null) return etaTurnStatusResource(outcome)?.let { stringResource(it) }
    if (run == null && plan == null && cards.none { it.status == EtaToolStatus.Running } && !waitingForUser) return null
    return etaLiveWorkStatus(plan, run, cards, waitingForUser, hasVisibleText = false).text()
}

@Composable
internal fun EtaLiveWorkStatus.text(): String = when (this) {
    is EtaLiveWorkStatus.Label -> {
        val seconds = retryAt?.let { remainingSeconds(it) } ?: 0
        when {
            seconds > 0 -> stringResource(R.string.eta_retry_in, seconds)
            attempt == null -> stringResource(resource)
            else -> stringResource(resource, attempt)
        }
    }
    is EtaLiveWorkStatus.Step -> text
    is EtaLiveWorkStatus.Tool -> {
        val label = card.activityLabel()
        stringResource(if (label == R.string.eta_activity_read) R.string.eta_run_reading_file else label)
    }
}

@Composable
internal fun remainingSeconds(deadline: Long): Long {
    var seconds by remember(deadline) { mutableLongStateOf(etaSecondsUntil(deadline, SystemClock.elapsedRealtime())) }
    LaunchedEffect(deadline) {
        while (seconds > 0) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) break
            delay((remaining - 1) % 1000 + 1)
            seconds = etaSecondsUntil(deadline, SystemClock.elapsedRealtime())
        }
        seconds = 0
    }
    return seconds
}

internal fun EtaRunTelemetry.showImageDelivery() = image == EtaImageDelivery.Sent &&
    ended == null && firstReply == null && (trace?.toolCount ?: 0) == 0 && toolActivity == null

@Composable
private fun etaRunClock(run: EtaRunTelemetry): Long {
    var now by remember(run.began) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val ended = run.ended
    LaunchedEffect(run.began, ended) {
        while (ended == null) {
            now = SystemClock.elapsedRealtime()
            delay(1000L - ((now - run.began).coerceAtLeast(0) % 1000L))
        }
    }
    return ended ?: now
}

@Composable
internal fun EtaRunClock(run: EtaRunTelemetry) {
    EtaText(runTime(etaRunClock(run) - run.began), Modifier.clearAndSetSemantics {},
        size = 12, color = etaUi.secondary, maxLines = 1)
}

@Composable
internal fun EtaRunMetrics(run: EtaRunTelemetry) {
    val colors = etaUi
    val now = etaRunClock(run)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (run.usageReports > 0) {
            EtaText(stringResource(R.string.eta_control_tokens, run.reportedTokens, run.usageReports), color = colors.secondary, size = 12)
        }
        run.breakdown?.takeIf { run.usageReports > 0 && run.usageReports == run.breakdownReports }?.let { counts ->
            EtaText(stringResource(R.string.eta_count_in, counts.input) + "   " +
                stringResource(R.string.eta_count_out, counts.output), color = colors.secondary, size = 12)
            counts.cached?.let { EtaText(stringResource(R.string.eta_count_cache, it), color = colors.secondary, size = 12) }
        }
        if (run.showImageDelivery()) EtaText(stringResource(R.string.eta_chat_image_sent), color = colors.secondary, size = 12)
        EtaText(stringResource(R.string.eta_run_elapsed, runTime(now - run.began)), color = colors.secondary, size = 12)
        run.agentReady?.let { ready ->
            EtaText(stringResource(R.string.eta_run_agent_ready, runTimePrecise(ready - run.began)), color = colors.secondary, size = 12)
        }
        run.qwenOpen?.let { opened ->
            val label = when (opened) {
                EtaQwenSessionOpen.New -> R.string.eta_activity_qwen_new
                EtaQwenSessionOpen.Load, EtaQwenSessionOpen.Resume -> R.string.eta_activity_qwen_resume
                EtaQwenSessionOpen.Reused -> R.string.eta_activity_qwen_reuse
            }
            EtaText(stringResource(label), color = colors.secondary, size = 12)
        }
        run.firstReply?.let { first ->
            val time = if (run.agentReady == null) runTime(first - run.began) else runTimePrecise(first - run.began)
            EtaText(stringResource(R.string.eta_run_first_reply, time), color = colors.secondary, size = 12)
        }
        run.toolActivity?.let { activity ->
            EtaText(stringResource(R.string.eta_run_tool_activity, runTimePrecise(activity.millisAt(now))), color = colors.secondary, size = 12)
        }
        run.trace?.let { trace ->
            if (trace.toolCount > 0) EtaText(stringResource(R.string.eta_activity_calls, trace.toolCount), color = colors.secondary, size = 12)
            if (trace.repeatedReads > 0) EtaText(stringResource(R.string.eta_activity_repeats, trace.repeatedReads), color = colors.secondary, size = 12)
        }
        if (run.summary.isNotBlank()) {
            EtaText(stringResource(R.string.eta_run_summary), color = colors.secondary, size = 12)
            EtaMarkdown(run.summary, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun runTimePrecise(milliseconds: Long): String = if (milliseconds >= 60_000L) runTime(milliseconds)
    else stringResource(R.string.eta_run_precise_seconds_format, milliseconds.coerceAtLeast(0) / 1000.0)

@Composable
private fun runTime(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0) / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return if (seconds >= 60) stringResource(R.string.eta_run_time_format, seconds / 60, seconds % 60)
    else stringResource(R.string.eta_run_seconds_format, seconds)
}
