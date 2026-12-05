package dev.omalauncher.eta

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.delay

@Composable
internal fun EtaRunDetails(
    run: EtaRunTelemetry,
    cards: List<EtaToolCard> = emptyList(),
    waitingForUser: Boolean = false,
    modifier: Modifier = Modifier,
    onExpand: () -> Unit = {},
    tools: @Composable () -> Unit = {},
) {
    val colors = etaUi
    var expanded by rememberSaveable(run.began) { mutableStateOf(false) }
    fun showDetails(visible: Boolean): Boolean {
        if (expanded == visible) return false
        expanded = visible
        if (visible) onExpand()
        return true
    }
    val chevronRotation by animateFloatAsState(if (expanded) 180f else 0f, label = "run details")
    var now by remember(run.began) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val ended = run.ended
    LaunchedEffect(run.began, ended) {
        if (ended == null) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                delay(1000L - ((now - run.began).coerceAtLeast(0) % 1000L))
            }
        }
    }
    val details = stringResource(R.string.eta_run_details)
    val elapsed = runTime((ended ?: now) - run.began)
    val activeTool = cards.lastOrNull { it.status == EtaToolStatus.Running }
    val completed = cards.filter { it.status == EtaToolStatus.Done }
    val phase = when (run.outcome) {
        EtaRunOutcome.Completed -> when {
            completed.isEmpty() -> stringResource(R.string.eta_run_completed)
            completed.all { it.name in etaReadTools } -> stringResource(R.string.eta_run_reads_done, completed.size)
            else -> stringResource(R.string.eta_run_actions_done, completed.size)
        }
        EtaRunOutcome.Failed -> stringResource(R.string.eta_run_failed)
        EtaRunOutcome.Stopped -> stringResource(R.string.eta_run_stopped)
        EtaRunOutcome.Paused -> stringResource(R.string.eta_run_paused)
        null -> when {
            waitingForUser -> stringResource(R.string.eta_chat_status_wait)
            activeTool != null -> when (activeTool.name) {
                in etaReadTools -> stringResource(R.string.eta_run_reading_file)
                "commandExecution" -> stringResource(R.string.eta_chat_tool_command)
                "fileChange" -> stringResource(R.string.eta_chat_tool_files)
                "webSearch" -> stringResource(R.string.eta_chat_tool_search)
                else -> {
                    val label = activeTool.text?.lineSequence()?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() } ?: activeTool.name
                    stringResource(R.string.eta_chat_active_tool, label.etaTextPrefix(48))
                }
            }
            run.phase == EtaPhase.FirstText && run.firstReply != null -> stringResource(R.string.eta_chat_model_replying)
            run.image == EtaImageDelivery.Sending -> stringResource(R.string.eta_chat_image_sending)
            run.image == EtaImageDelivery.Sent -> stringResource(R.string.eta_chat_image_sent_wait)
            run.round > 0 -> stringResource(R.string.eta_run_round, run.round)
            else -> stringResource(R.string.eta_run_active)
        }
    }
    val statusInk = when (run.outcome) {
        EtaRunOutcome.Completed -> colors.success
        EtaRunOutcome.Failed -> colors.danger
        else -> colors.secondary
    }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                .semantics {
                    stateDescription = phase
                    if (expanded) collapse { showDetails(false) } else expand { showDetails(true) }
                }
                .clickable(role = Role.Button, onClickLabel = details) { showDetails(!expanded) }
                .padding(horizontal = 5.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            val icon = when (run.outcome) {
                EtaRunOutcome.Completed -> EtaIcon.Check
                EtaRunOutcome.Failed -> EtaIcon.Alert
                EtaRunOutcome.Stopped -> EtaIcon.Stop
                EtaRunOutcome.Paused -> EtaIcon.Clock
                null -> EtaIcon.Clock.takeIf { waitingForUser }
            }
            if (icon == null) EtaTypingIndicator() else EtaMark(icon, statusInk, Modifier.size(16.dp))
            EtaText(stringResource(R.string.eta_run_compact_status, phase, elapsed), Modifier.weight(1f),
                color = statusInk, size = 13, maxLines = 1)
            EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(13.dp).rotate(chevronRotation))
        }
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 5.dp, end = 5.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                tools()
                if (run.image == EtaImageDelivery.Sent) {
                    EtaText(stringResource(R.string.eta_chat_image_sent), color = colors.secondary, size = 13)
                }
                EtaText(stringResource(R.string.eta_run_elapsed, elapsed), color = colors.secondary, size = 13)
                run.firstReply?.let { first ->
                    EtaText(stringResource(R.string.eta_run_first_reply, runTime(first - run.began)), color = colors.secondary, size = 13)
                }
                if (run.summary.isNotBlank()) {
                    EtaText(stringResource(R.string.eta_run_summary), color = colors.text, size = 13, strong = true)
                    EtaMarkdown(run.summary, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

private val etaReadTools = setOf("arch_read_file", "owl_read")

@Composable
private fun runTime(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0) / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return if (seconds >= 60) stringResource(R.string.eta_run_time_format, seconds / 60, seconds % 60)
    else stringResource(R.string.eta_run_seconds_format, seconds)
}
