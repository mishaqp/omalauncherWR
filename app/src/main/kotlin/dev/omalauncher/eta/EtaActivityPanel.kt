package dev.omalauncher.eta

import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R

@Composable
internal fun EtaActivityPanel(cards: List<EtaToolCard>, focusedTool: Int? = null, flat: Boolean = false) {
    if (cards.isEmpty()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(focusedTool) { if (focusedTool != null) expanded = true }
    val groups = remember(cards) { etaCompactActivity(cards) }
    val grouped = !flat && groups.isNotEmpty()
    if (grouped) {
        val colors = etaUi
        val label = stringResource(R.string.eta_chat_activity_log)
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
                .semantics {
                    if (expanded) collapse { expanded = false; true } else expand { expanded = true; true }
                }
                .clickable(role = Role.Button, onClickLabel = label) { expanded = !expanded }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EtaMark(EtaIcon.Clock, colors.secondary, Modifier.size(15.dp))
            EtaText(stringResource(R.string.eta_run_compact_status, label, cards.size.toString()), Modifier.weight(1f), size = 13, strong = true)
            EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(13.dp).rotate(if (expanded) 0f else -90f))
        }
    }
    if (!grouped || expanded) {
        for ((index, tool) in cards.withIndex()) {
            if (flat && index > 0) Box(Modifier.fillMaxWidth().padding(start = 24.dp).height(0.5.dp).background(etaUi.outline.copy(alpha = .55f)))
            EtaToolActivity(tool, focused = index == focusedTool)
        }
    } else {
        for (group in groups) {
            EtaActivityRow(group.label, group.status, group.count)
        }
    }
}

@Composable
internal fun etaCheckpointLabel(name: String): String =
    stringResource(EtaToolCard(name, EtaToolStatus.Stopped).activityLabel())

@Composable
internal fun etaElapsedLabel(duration: Long): String {
    val seconds = duration.coerceAtLeast(0L) / 1000
    return when {
        duration < 1000L -> stringResource(R.string.eta_elapsed_ms, duration.coerceAtLeast(0L))
        seconds < 60L -> stringResource(R.string.eta_run_seconds_format, seconds)
        else -> stringResource(R.string.eta_run_time_format, seconds / 60, seconds % 60)
    }
}

@Composable
private fun EtaToolActivity(tool: EtaToolCard, focused: Boolean) {
    val colors = etaUi
    var expanded by rememberSaveable(tool.name, tool.toolId) { mutableStateOf(false) }
    LaunchedEffect(focused) { if (focused) expanded = true }
    val label = stringResource(if (expanded) R.string.eta_chat_tool_hide_output else R.string.eta_chat_tool_show_output)
    val action = Modifier.testTag("eta_step_call").clickable(role = Role.Button, onClickLabel = label) { expanded = !expanded }
    val highlight = if (focused) Modifier.background(colors.accentSoft, RoundedCornerShape(9.dp)) else Modifier
    Column(Modifier.fillMaxWidth().then(highlight).animateContentSize(tween(145))) {
        val title = when (tool.name) {
            "workspace_state" -> R.string.eta_ws_title
            "workspace_change" -> R.string.eta_view_changes
            else -> tool.activityLabel()
        }
        EtaActivityRow(title, tool.status, 1, action, expanded)
        if (expanded) {
            val command = tool.commandLabel
            val output = remember(tool) { tool.activityOutput()?.let(::formatEtaToolOutput) }
            val detail = tool.durationMs?.let { etaElapsedLabel(it) }
            SelectionContainer(Modifier.fillMaxWidth().testTag("eta_step_output").padding(bottom = 8.dp)) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.raised).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val name = remember(tool.name) {
                            tool.name.etaTextPrefix(96).filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
                        }
                        val checkId = EtaArchCheck.storedId(tool.name, tool.toolId)
                        BasicText(checkId?.let { "$name · #${it.takeLast(8)}" } ?: name, Modifier.weight(1f), style = TextStyle(color = colors.secondary,
                            fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace))
                        if (detail != null) EtaText(detail, size = 12, color = colors.secondary)
                    }
                    val style = TextStyle(color = colors.text, fontSize = 12.sp, lineHeight = 17.sp,
                        fontFamily = FontFamily.Monospace)
                    tool.archCheck?.let { check ->
                        val latest by check.progress.collectAsState()
                        latest?.let { status ->
                            val bytes = android.text.format.Formatter.formatShortFileSize(LocalContext.current, status.bytes)
                            EtaText(stringResource(R.string.eta_arch_check_output, etaElapsedLabel(status.elapsedMs), bytes),
                                size = 12, color = colors.secondary)
                        }
                    }
                    if (command != null) BasicText(command, style = style)
                    if (output != null) BasicText(output, style = if (tool.status == EtaToolStatus.Failed)
                        style.copy(color = colors.danger) else style)
                }
            }
        }
    }
}

@Composable
private fun EtaActivityRow(
    @StringRes label: Int, status: EtaToolStatus, count: Int,
    modifier: Modifier = Modifier, expanded: Boolean? = null,
) {
    val colors = etaUi
    val color = when (status) {
        EtaToolStatus.Running -> colors.accent
        EtaToolStatus.Done -> colors.text
        EtaToolStatus.Failed -> colors.danger
        else -> colors.secondary
    }
    val state = when (status) {
        EtaToolStatus.Running -> stringResource(R.string.eta_chat_status_running)
        EtaToolStatus.Done -> stringResource(R.string.eta_chat_status_ready)
        else -> null
    }
    Row(
        modifier.fillMaxWidth()
            .semantics { if (state != null) stateDescription = state }
            .heightIn(min = if (expanded == null) 28.dp else 42.dp)
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val icon = when (status) {
            EtaToolStatus.Running -> null
            EtaToolStatus.Done -> EtaIcon.Check
            EtaToolStatus.Failed -> EtaIcon.Alert
            EtaToolStatus.Stopped -> EtaIcon.Stop
            EtaToolStatus.PackageMayContinue -> EtaIcon.Clock
        }
        if (icon == null) EtaTypingIndicator() else EtaMark(icon, color, Modifier.size(14.dp))
        val name = stringResource(label)
        val counted = if (count > 1) stringResource(R.string.eta_activity_group, name, count) else name
        val text = when (status) {
            EtaToolStatus.PackageMayContinue -> stringResource(status.label())
            EtaToolStatus.Running, EtaToolStatus.Done -> counted
            else -> stringResource(status.label(), counted)
        }
        EtaText(text, Modifier.weight(1f), size = 14, color = when (status) {
            EtaToolStatus.Failed -> colors.danger
            EtaToolStatus.Done -> colors.text.copy(alpha = .82f)
            else -> colors.text
        })
        if (expanded != null) {
            val angle by animateFloatAsState(if (expanded) 0f else -90f, tween(145), label = "activity")
            EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(13.dp).rotate(angle))
        }
    }
}
