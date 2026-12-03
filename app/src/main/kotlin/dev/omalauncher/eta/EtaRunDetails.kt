package dev.omalauncher.eta

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.delay

@Composable
internal fun EtaRunDetails(run: EtaRunTelemetry, modifier: Modifier = Modifier) {
    val colors = etaUi
    val shape = RoundedCornerShape(15.dp)
    var expanded by rememberSaveable(run.began) { mutableStateOf(false) }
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
    val phase = when (run.outcome) {
        EtaRunOutcome.Completed -> stringResource(R.string.eta_run_completed)
        EtaRunOutcome.Failed -> stringResource(R.string.eta_run_failed)
        EtaRunOutcome.Stopped -> stringResource(R.string.eta_run_stopped)
        EtaRunOutcome.Paused -> stringResource(R.string.eta_run_paused)
        null -> when {
            run.phase == EtaPhase.Tools && run.toolCount > 0 -> stringResource(R.string.eta_run_tools, run.toolCount)
            run.phase == EtaPhase.FirstText && run.firstReply != null ->
                stringResource(R.string.eta_run_first_reply, runTime(run.firstReply - run.began))
            run.round > 0 -> stringResource(R.string.eta_run_round, run.round)
            else -> stringResource(R.string.eta_run_active)
        }
    }
    val statusInk = when (run.outcome) {
        EtaRunOutcome.Completed -> colors.success
        EtaRunOutcome.Failed -> colors.danger
        else -> colors.secondary
    }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 3.dp).clip(shape).background(colors.surface)
            .border(1.dp, colors.outline.copy(alpha = .46f), shape),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 45.dp).semantics { stateDescription = phase }
                .clickable(role = Role.Button, onClickLabel = details) { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (ended == null) EtaTypingIndicator() else Box(Modifier.size(7.dp).background(statusInk, CircleShape))
            Column(Modifier.weight(1f)) {
                EtaText(details, color = colors.text, size = 13, strong = true, maxLines = 1)
                EtaText(phase, color = statusInk, size = 11, maxLines = 1)
            }
            EtaText(elapsed, color = colors.secondary, size = 12, maxLines = 1)
            EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(13.dp).rotate(if (expanded) 180f else 0f))
        }
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 11.dp, end = 11.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                EtaText(stringResource(R.string.eta_run_elapsed, elapsed), color = colors.secondary, size = 13)
                run.firstReply?.let { first ->
                    EtaText(stringResource(R.string.eta_run_first_reply, runTime(first - run.began)), color = colors.secondary, size = 13)
                }
                if (run.summary.isNotBlank()) {
                    EtaText(stringResource(R.string.eta_run_summary), color = colors.text, size = 13, strong = true)
                    Box(Modifier.fillMaxWidth().heightIn(max = 164.dp).verticalScroll(rememberScrollState())) {
                        EtaMarkdown(run.summary)
                    }
                }
            }
        }
    }
}

@Composable
private fun runTime(milliseconds: Long): String {
    val seconds = (milliseconds.coerceAtLeast(0) / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return if (seconds >= 60) stringResource(R.string.eta_run_time_format, seconds / 60, seconds % 60)
    else stringResource(R.string.eta_run_seconds_format, seconds)
}
