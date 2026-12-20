package dev.omalauncher.eta

import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

private val EtaAccessMode.label get() = when (this) {
    EtaAccessMode.Default -> R.string.eta_access_default
    EtaAccessMode.Auto -> R.string.eta_access_auto
    EtaAccessMode.ReadOnly -> R.string.eta_access_read
    EtaAccessMode.Arch -> R.string.eta_console_permission_full
    EtaAccessMode.Android -> R.string.eta_access_android
}

private val EtaAccessMode.description get() = when (this) {
    EtaAccessMode.Default -> R.string.eta_console_permission_inherit
    EtaAccessMode.Auto -> R.string.eta_access_auto_detail
    EtaAccessMode.ReadOnly -> R.string.eta_access_read_detail
    EtaAccessMode.Arch -> R.string.eta_console_permission_full_detail
    EtaAccessMode.Android -> R.string.eta_access_android_detail
}

private val EtaAccessScope.label get() = when (this) {
    EtaAccessScope.Task -> R.string.eta_access_task
    EtaAccessScope.Chat -> R.string.eta_access_chat
    EtaAccessScope.Always -> R.string.eta_access_always
}

private val EtaAccessEvent.label get() = when (this) {
    EtaAccessEvent.Granted -> R.string.eta_access_granted
    EtaAccessEvent.Started -> R.string.eta_access_started
    EtaAccessEvent.Tool -> R.string.eta_access_tool
    EtaAccessEvent.Stopped -> R.string.eta_chat_progress_stopped
    EtaAccessEvent.Revoked -> R.string.eta_access_revoked
    EtaAccessEvent.Denied -> R.string.eta_access_denied
    EtaAccessEvent.Finished -> R.string.eta_access_finished
}

private fun EtaUiColors.accessColor(mode: EtaAccessMode): Color = when {
    monochrome -> text
    mode == EtaAccessMode.Android -> if (raised.luminance() < .35f) Color(0xffffc044) else Color(0xff864800)
    mode == EtaAccessMode.Arch -> danger
    mode == EtaAccessMode.Auto -> success
    mode == EtaAccessMode.ReadOnly -> accent
    else -> text
}

@Composable
internal fun EtaAccessButton(
    model: EtaChatModel,
    showLabel: Boolean,
    compactLabel: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = etaUi
    val mode = model.accessMode
    val title = stringResource(R.string.eta_access_title, model.accessAgentLabel)
    val state = if (model.checkingAccess) stringResource(R.string.eta_access_checking)
        else if (mode == EtaAccessMode.Default) stringResource(mode.label)
        else stringResource(mode.label) + " · " + stringResource(if (model.inheritsRoot) R.string.eta_device_root else model.accessScope.label)
    val shape = RoundedCornerShape(20.dp)
    val ink = colors.accessColor(mode)
    Box(
        modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(shape).testTag("eta_chat_access")
            .semantics { contentDescription = title; stateDescription = state }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.widthIn(max = 200.dp).heightIn(min = 32.dp)
                .background(if (mode.full) ink.copy(alpha = .09f) else colors.raised, shape)
                .border(1.dp, if (mode.full) ink.copy(alpha = .55f) else colors.outline.copy(alpha = .37f), shape)
                .padding(horizontal = if (compactLabel) 5.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (model.checkingAccess) EtaMark(EtaIcon.Clock, colors.secondary, Modifier.size(19.dp))
            else if (!compactLabel) EtaAccessMark(mode)
            if (showLabel) {
                val label = when (mode) {
                    EtaAccessMode.Default -> R.string.eta_chat_access_short
                    EtaAccessMode.Auto -> R.string.eta_reasoning_auto
                    EtaAccessMode.ReadOnly -> R.string.eta_chrome_read
                    EtaAccessMode.Arch -> R.string.eta_workspace_arch
                    EtaAccessMode.Android -> R.string.eta_chrome_root
                }
                EtaText(stringResource(label), Modifier.weight(1f, fill = false), color = ink, size = 12, maxLines = 1)
                EtaMark(EtaIcon.Chevron, ink, Modifier.size(10.dp))
            }
        }
    }
}

@Composable
internal fun EtaArchAccessSheet(model: EtaChatModel, returnToOptions: (() -> Unit)? = null, onClose: () -> Unit) {
    val agent = model.consoleAgent ?: return
    val current = model.accessMode
    val canChoose = model.canPrepareAccess
    var history by remember(model.sessionId, agent) { mutableStateOf(false) }
    val choice = model.accessSelection.pending
    val title = stringResource(R.string.eta_access_title, model.accessAgentLabel)
    EtaMobileSheet(
        title, onClose,
        onBack = when {
            history -> ({ history = false })
            choice != null && !model.saving -> model::discardAccessSelection
            else -> returnToOptions
        },
    ) {
        if (model.running || model.checkingAccess || (canChoose && current != EtaAccessMode.Default && choice == null)) {
            EtaPill(stringResource(if (model.running) R.string.eta_access_stop else R.string.eta_access_revoke),
                icon = EtaIcon.Stop, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                model.revokeAccess()
                if (choice == null && model.running) onClose()
            }
        }
        if (history) EtaAccessLog(model.accessLog)
        else key(choice?.mode) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (model.running) {
                    EtaText(stringResource(R.string.eta_access_wait_turn), Modifier.padding(horizontal = 10.dp), size = 14)
                }
                model.accessSelection.error?.let {
                    EtaText(stringResource(it), Modifier.padding(horizontal = 10.dp), size = 14, color = etaUi.danger)
                }
                when {
                    model.checkingAccess -> EtaText(stringResource(R.string.eta_access_checking))
                    choice != null -> EtaAccessDuration(choice, model)
                    else -> {
                        Column(Modifier.fillMaxWidth().selectableGroup()) {
                            for (mode in EtaAccessMode.entries) {
                                if (mode.android && !model.androidAccessSupported && current != mode) continue
                                val selected = current == mode
                                val available = mode.supportedBy(agent, model.androidAccessSupported)
                                EtaAccessRow(mode, selected, if (model.inheritsRoot) R.string.eta_device_root else model.accessScope.label, available, canChoose) {
                                    if (mode == EtaAccessMode.Default && selected) onClose()
                                    else model.prepareAccess(mode)
                                }
                            }
                        }
                        if (model.accessLog.isNotEmpty()) {
                            EtaActionRow(stringResource(R.string.eta_access_log), EtaIcon.Clock) { history = true }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EtaAccessRow(
    mode: EtaAccessMode, selected: Boolean, scopeLabel: Int, available: Boolean, canChoose: Boolean, onClick: () -> Unit,
) {
    val enabled = available && canChoose
    val colors = etaUi
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (selected) colors.raised else colors.surface)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EtaAccessMark(mode)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            EtaText(stringResource(mode.label), strong = true, color = if (enabled || selected) colors.text else colors.secondary)
            EtaText(stringResource(if (available) mode.description else R.string.eta_access_blocked), color = colors.secondary, size = 13)
            if (selected && mode != EtaAccessMode.Default) EtaText(stringResource(scopeLabel), color = colors.accessColor(mode), size = 12)
        }
        if (selected) EtaMark(EtaIcon.Check, colors.text, Modifier.size(20.dp))
    }
}

@Composable
private fun EtaAccessDuration(choice: EtaAccessGrant, model: EtaChatModel) {
    val colors = etaUi
    val mode = choice.mode
    val scope = choice.scope
    Column(
        Modifier.fillMaxWidth().background(colors.raised, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaAccessMark(mode)
            EtaText(stringResource(mode.label), strong = true)
        }
        EtaText(stringResource(mode.description), size = 14)
        if (mode.android) EtaText(stringResource(R.string.eta_access_warning), color = colors.accessColor(mode), size = 13)
    }
    if (mode != EtaAccessMode.Default) {
        EtaText(stringResource(R.string.eta_access_scope), Modifier.padding(start = 4.dp).semantics { heading() }, size = 14, strong = true)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            for (item in EtaAccessScope.entries) {
                if (!choice.copy(scope = item).validScope) continue
                EtaPill(stringResource(item.label), enabled = model.canPrepareAccess, selected = item == scope,
                    modifier = Modifier.fillMaxWidth(), icon = if (item == scope) EtaIcon.Check else null) {
                    model.prepareAccessScope(item)
                }
            }
        }
        if (scope == EtaAccessScope.Task) {
            EtaText(stringResource(R.string.eta_access_once_hint), Modifier.padding(horizontal = 5.dp), color = colors.secondary, size = 13)
        }
    }
    EtaPill(stringResource(if (mode.full) R.string.eta_access_grant else R.string.eta_workspace_done),
        enabled = model.canChangeArchAccess, primary = true, modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
        icon = if (mode.full) EtaIcon.Alert else null, onClick = model::confirmAccess)
    EtaPill(stringResource(R.string.files_cancel), enabled = !model.saving, modifier = Modifier.fillMaxWidth(),
        onClick = model::discardAccessSelection)
}

@Composable
private fun EtaAccessLog(entries: List<EtaAccessEntry>) {
    val context = LocalContext.current
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item { EtaText(stringResource(R.string.eta_access_log), Modifier.semantics { heading() }, size = 15, strong = true) }
        items(entries) { entry ->
            val date = remember(context, entry.time) {
                DateUtils.formatDateTime(context, entry.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                EtaAccessMark(entry.mode)
                Column(Modifier.weight(1f)) {
                    EtaText(stringResource(entry.category?.activityLabel() ?: entry.event.label), size = 14, strong = true)
                    EtaText(entry.agent.label + " · " + stringResource(entry.mode.label) + " · " + date, color = etaUi.secondary, size = 12)
                }
            }
        }
    }
}

@Composable
private fun EtaAccessMark(mode: EtaAccessMode) {
    val ink = etaUi.accessColor(mode)
    val modifier = Modifier.size(20.dp)
    when (mode) {
        EtaAccessMode.ReadOnly -> EtaMark(EtaIcon.File, ink, modifier)
        EtaAccessMode.Arch -> EtaMark(EtaIcon.Terminal, ink, modifier)
        else -> Canvas(modifier) {
            val w = size.width
            val h = size.height
            val stroke = 1.6.dp.toPx()
            val outline = Path().apply {
                moveTo(w * .50f, h * .09f)
                if (mode.android) {
                    lineTo(w * .94f, h * .85f)
                    lineTo(w * .06f, h * .85f)
                } else {
                    lineTo(w * .86f, h * .24f)
                    lineTo(w * .82f, h * .60f)
                    quadraticTo(w * .78f, h * .77f, w * .50f, h * .92f)
                    quadraticTo(w * .22f, h * .77f, w * .18f, h * .60f)
                    lineTo(w * .14f, h * .24f)
                }
                close()
            }
            drawPath(outline, ink, style = Stroke(stroke, join = StrokeJoin.Round))
            if (mode.android) {
                drawLine(ink, Offset(w / 2, h * .37f), Offset(w / 2, h * .55f), stroke, StrokeCap.Round)
                drawCircle(ink, stroke * .58f, Offset(w / 2, h * .70f))
            } else if (mode == EtaAccessMode.Auto) {
                val bend = Offset(w * .45f, h * .61f)
                drawLine(ink, Offset(w * .33f, h * .48f), bend, stroke, StrokeCap.Round)
                drawLine(ink, bend, Offset(w * .68f, h * .38f), stroke, StrokeCap.Round)
            }
        }
    }
}
