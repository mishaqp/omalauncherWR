package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

internal data class EtaTaskUsageSnapshot(
    val percent: Int?,
    val lastInput: Long?,
    val total: Long?,
    val reports: Int,
    val counts: EtaTokenBreakdown?,
) {
    val available get() = percent != null || lastInput != null || total != null
}

internal fun etaTaskUsage(
    telemetry: EtaRunTelemetry?, context: EtaCodexContext? = null, team: EtaTeamProgress? = null,
): EtaTaskUsageSnapshot {
    val extra = team?.retryUsage
    val run = when {
        team == null -> telemetry
        telemetry?.ended == null -> (telemetry ?: EtaRunTelemetry(0L)).including(team)
        extra == null || extra.reports == 0 -> telemetry
        else -> telemetry.copy(
            usageReports = telemetry.usageReports + extra.reports,
            reportedTokens = telemetry.reportedTokens + extra.tokens,
            breakdownReports = telemetry.breakdownReports + if (extra.breakdown != null) extra.reports else 0,
            breakdown = extra.breakdown?.let { telemetry.breakdown?.plus(it) ?: it } ?: telemetry.breakdown,
        )
    }
    val reports = run?.usageReports ?: 0
    val total = run?.reportedTokens?.takeIf { reports > 0 && it >= 0 }
    val counts = run?.breakdown?.takeIf {
        total != null && run.breakdownReports == reports && it.input in 0..total && it.output in 0..(total - it.input)
    }?.let { counts -> counts.copy(cached = counts.cached?.takeIf { it in 0..counts.input }) }
    return EtaTaskUsageSnapshot(context?.percent?.takeIf { it in 0..100 },
        run?.lastInputTokens?.takeIf { it >= 0 }, total, reports, counts)
}

internal fun EtaChatModel.ownsTaskProgress(): Boolean {
    val team = teamProgress ?: return true
    return team.owner == etaPersonalOwner(this)
}

@Composable
internal fun rememberTaskUsage(model: EtaChatModel): EtaTaskUsageSnapshot {
    val usage by remember(model) { derivedStateOf { etaTaskUsage(model.telemetry, model.codexContext, model.teamProgress) } }
    return usage
}

@Composable
internal fun EtaTaskUsage(model: EtaChatModel, preview: Boolean = false) {
    if (!model.ownsTaskProgress()) return
    val usage = rememberTaskUsage(model)
    if (preview && (!usage.available || model.profileMissing)) return
    val colors = etaUi
    Column(Modifier.fillMaxWidth().testTag("eta_task_usage").clip(EtaShapes.row).background(colors.raised).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        EtaText(stringResource(if (preview) R.string.eta_task_last_report else R.string.eta_task_usage),
            Modifier.semantics { heading() }, size = 14, strong = true)
        if (!usage.available) EtaText(stringResource(R.string.eta_task_no_usage), color = colors.secondary, size = 13)
        usage.percent?.let { percent ->
            val high = model.codexContext.high
            EtaText(stringResource(R.string.eta_codex_context_used, percent), size = 13,
                color = if (high) colors.danger else colors.text)
            EtaTaskBar(percent / 100f, high)
        }
        EtaTaskTokenReport(usage, compact = false)
    }
}

@Composable
internal fun EtaTaskTokenReport(usage: EtaTaskUsageSnapshot, compact: Boolean) {
    val colors = etaUi
    usage.lastInput?.let { input ->
        EtaText(stringResource(R.string.eta_task_last_input, input), size = if (compact) 12 else 13,
            color = if (compact) colors.secondary else colors.text)
    }
    usage.total?.let { total ->
        EtaText(stringResource(R.string.eta_control_tokens, total, usage.reports), size = if (compact) 12 else 13,
            color = colors.secondary)
    }
    usage.counts?.let { counts ->
        val parts = listOfNotNull(
            stringResource(R.string.eta_count_in, counts.input),
            stringResource(R.string.eta_count_out, counts.output),
            counts.cached?.let { stringResource(R.string.eta_count_cache, it) },
        )
        if (compact) EtaText(parts.joinToString("   "), size = 12, color = colors.secondary)
        else FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (part in parts) EtaText(part, Modifier.clip(EtaShapes.row).background(colors.surface)
                .padding(horizontal = 10.dp, vertical = 5.dp), size = 12)
        }
    }
}
