package dev.omalauncher.eta

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R

@Composable
internal fun EtaWorkspaceControl(model: EtaChatModel, compact: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.eta_workspace_title)
    val name = model.workspace?.trimEnd('/')?.substringAfterLast('/')?.ifEmpty { "/" }
        ?: stringResource(R.string.eta_workspace_arch)
    EtaOptionButton(name, title, model.canChangeWorkspace, folder = true, compact = compact) { open = true }
    if (open) EtaWorkspaceSheet(model, title) { open = false }
}

@Composable
internal fun EtaArchAccessControl(model: EtaChatModel, showLabel: Boolean) {
    if (model.consoleAgent == null) return
    val colors = etaUi
    val title = stringResource(R.string.eta_console_permission_title)
    val inherit = stringResource(R.string.eta_console_permission_inherit)
    val full = stringResource(R.string.eta_console_permission_full)
    val hasFull = model.fullArchAccess
    val mode = if (hasFull) full else inherit
    val enabled = model.canChangeArchAccess
    var open by rememberSaveable(model.activeConversationId) { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) open = false }

    val shape = RoundedCornerShape(20.dp)
    val ink = when {
        hasFull -> colors.accent
        enabled -> colors.text
        else -> colors.secondary
    }
    Box(
        Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(shape)
            .semantics {
                contentDescription = title
                stateDescription = mode
            }
            .clickable(enabled = enabled, role = Role.Button) { open = true },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.widthIn(max = 166.dp).height(32.dp)
                .background(if (hasFull) colors.accentSoft else colors.raised, shape)
                .border(1.dp, if (hasFull) colors.accent else colors.outline.copy(alpha = .37f), shape)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EtaAccessMark(ink, hasFull)
            if (showLabel) {
                EtaText(stringResource(if (hasFull) R.string.eta_chat_access_full else R.string.eta_chat_access_short),
                    Modifier.weight(1f, fill = false), color = ink, size = 12, maxLines = 1)
                EtaMark(EtaIcon.Chevron, ink, Modifier.size(10.dp))
            }
        }
    }

    if (open && enabled) EtaArchAccessSheet(model) { open = false }
}

@Composable
internal fun EtaArchAccessSheet(model: EtaChatModel, onClose: () -> Unit) {
    val title = stringResource(R.string.eta_console_permission_title)
    val inherit = stringResource(R.string.eta_console_permission_inherit)
    val full = stringResource(R.string.eta_console_permission_full)
    val enabled = model.canChangeArchAccess
    val hasFull = model.fullArchAccess
    val select: (Boolean) -> Unit = { next ->
        if (model.canChangeArchAccess) {
            if (model.fullArchAccess != next) model.setFullArchAccess(next)
            onClose()
        }
    }
    EtaOptionSheet(title, onClose) {
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            EtaOptionRow(inherit, null, !hasFull, enabled) { select(false) }
            EtaOptionRow(full, stringResource(R.string.eta_console_permission_full_detail), hasFull, enabled,
                hintMaxLines = Int.MAX_VALUE) { select(true) }
        }
    }
}

@Composable
internal fun EtaWorkspaceSheet(model: EtaChatModel, title: String, onClose: () -> Unit) {
    val presetPaths = listOf(null, EtaWorkspace.HOME, EtaWorkspace.WIDGETS, EtaWorkspace.STYLE)
    var selected by rememberSaveable { mutableStateOf(model.workspace) }
    var editing by rememberSaveable { mutableStateOf(model.workspace !in presetPaths) }
    var custom by rememberSaveable { mutableStateOf(model.workspace?.takeIf { it !in presetPaths }.orEmpty()) }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    val close = { if (!model.checkingWorkspace) onClose() }
    EtaOptionSheet(title, close) {
        EtaText(stringResource(R.string.eta_workspace_background), color = etaUi.secondary, size = 13)
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            for (p in presetPaths) {
                val label = p?.substringAfterLast('/') ?: stringResource(R.string.eta_workspace_none)
                EtaOptionRow(label, p, !editing && selected == p, model.canChangeWorkspace, folder = p != null) {
                    selected = p
                    editing = false
                    error = null
                }
            }
            EtaOptionRow(stringResource(R.string.eta_workspace_choose), null, editing, model.canChangeWorkspace, folder = true) {
                editing = true
                error = null
            }
        }
        if (editing) EtaField(custom, { custom = it.take(1024); error = null }, stringResource(R.string.eta_workspace_folder),
            enabled = model.canChangeWorkspace)
        error?.let { EtaText(stringResource(it), size = 13, color = etaUi.danger) }
        EtaPill(stringResource(R.string.eta_workspace_done), enabled = model.canChangeWorkspace && (!editing || custom.isNotBlank()),
            primary = true, modifier = Modifier.fillMaxWidth()) {
            model.selectWorkspace(if (editing) custom else selected) { failure ->
                error = failure
                if (failure == null) onClose()
            }
        }
        EtaPill(stringResource(R.string.files_cancel), enabled = !model.checkingWorkspace, modifier = Modifier.fillMaxWidth(), onClick = close)
    }
}

@Composable
internal fun EtaReasoningControl(model: EtaChatModel, compact: Boolean) {
    if (model.consoleAgent != null) return
    val profile = model.config?.takeIf { it.provider == EtaProviderId.CODEX } ?: return
    var open by rememberSaveable(profile.profileKey) { mutableStateOf(false) }
    val title = stringResource(R.string.eta_reasoning_title)
    EtaOptionButton(stringResource(profile.effectiveReasoning.label()), title, model.canChooseOptions, folder = false, compact = compact) {
        open = true
    }
    if (open) {
        LaunchedEffect(profile.profileKey) { model.refreshCodexCatalog(force = false) }
        EtaOptionSheet(title, { open = false }) {
            EtaText(profile.modelLabel, size = 14, color = etaUi.secondary, maxLines = 2)
            Column(Modifier.fillMaxWidth().selectableGroup()) {
                for (value in listOf<EtaReasoningEffort?>(null) + profile.availableReasoning) {
                    EtaOptionRow(stringResource(value.label()), null, profile.effectiveReasoning == value, model.canChooseOptions) {
                        if (profile.effectiveReasoning != value) model.selectReasoning(value)
                        open = false
                    }
                }
            }
            when {
                model.checkingCatalog -> EtaText(stringResource(R.string.eta_reasoning_loading), color = etaUi.secondary, size = 13)
                model.catalogCheckFailed -> EtaText(stringResource(R.string.eta_reasoning_refresh_error), color = etaUi.danger, size = 13)
                profile.availableReasoning.isEmpty() -> EtaText(stringResource(R.string.eta_reasoning_unsupported), color = etaUi.secondary, size = 13)
            }
            EtaPill(stringResource(R.string.eta_reasoning_refresh), enabled = model.canChooseOptions) {
                model.refreshCodexCatalog(force = true)
            }
        }
    }
}

internal fun EtaReasoningEffort?.label(): Int = when (this) {
    null -> R.string.eta_reasoning_auto
    EtaReasoningEffort.NONE -> R.string.eta_reasoning_none
    EtaReasoningEffort.MINIMAL -> R.string.eta_reasoning_minimal
    EtaReasoningEffort.LOW -> R.string.eta_reasoning_low
    EtaReasoningEffort.MEDIUM -> R.string.eta_reasoning_medium
    EtaReasoningEffort.HIGH -> R.string.eta_reasoning_high
    EtaReasoningEffort.XHIGH -> R.string.eta_reasoning_xhigh
    EtaReasoningEffort.MAX -> R.string.eta_reasoning_max
}

@Composable
private fun EtaOptionSheet(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    val back = stringResource(R.string.eta_chat_back)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            Box(Modifier.fillMaxSize().clickable(role = Role.Button, onClickLabel = back, onClick = onClose))
            val shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 16.dp, bottomEnd = 16.dp)
            Column(
                Modifier.align(Alignment.BottomCenter).widthIn(max = 540.dp).fillMaxWidth().heightIn(max = maxHeight * .96f)
                    .padding(horizontal = 8.dp, vertical = 4.dp).clip(shape).background(etaUi.raised)
                    .semantics { paneTitle = title }.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).size(28.dp, 3.dp).background(etaUi.outline, CircleShape))
                EtaText(title, Modifier.padding(bottom = 2.dp).semantics { heading() }, size = 21, strong = true)
                content()
            }
        }
    }
}

@Composable
private fun EtaOptionRow(
    text: String,
    hint: String?,
    selected: Boolean,
    enabled: Boolean,
    folder: Boolean = false,
    hintMaxLines: Int = 2,
    onClick: () -> Unit,
) {
    val colors = etaUi
    val shape = RoundedCornerShape(13.dp)
    Row(Modifier.fillMaxWidth().heightIn(min = 49.dp).clip(shape)
        .background(if (selected) colors.accentSoft else colors.raised)
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (folder) EtaFolderMark()
        Column(Modifier.weight(1f)) {
            EtaText(text, color = colors.text, size = 15, maxLines = 2)
            hint?.let { EtaText(it, color = colors.secondary, size = 12, maxLines = hintMaxLines) }
        }
        if (selected) EtaMark(EtaIcon.Check, colors.accent, Modifier.size(19.dp))
    }
}

@Composable
private fun EtaOptionButton(text: String, title: String, enabled: Boolean, folder: Boolean, compact: Boolean, onClick: () -> Unit) {
    val colors = etaUi
    val shape = RoundedCornerShape(20.dp)
    Box(Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(shape)
        .semantics { contentDescription = title; stateDescription = text }.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Row(Modifier.widthIn(max = 104.dp).height(32.dp)
            .background(colors.raised, shape).border(1.dp, colors.outline.copy(alpha = .37f), shape).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (folder) EtaFolderMark() else EtaMark(EtaIcon.Settings, colors.secondary, Modifier.size(12.dp))
            if (!compact) {
                EtaText(text, Modifier.weight(1f, fill = false), color = if (enabled) colors.text else colors.secondary,
                    size = 12, maxLines = 1)
                EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(10.dp))
            }
        }
    }
}

@Composable
private fun EtaFolderMark() {
    val ink = etaUi.secondary
    Canvas(Modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val outline = Path().apply {
            moveTo(w * .10f, h * .31f)
            lineTo(w * .40f, h * .31f)
            lineTo(w * .51f, h * .42f)
            lineTo(w * .89f, h * .42f)
            lineTo(w * .89f, h * .82f)
            lineTo(w * .10f, h * .82f)
            close()
        }
        drawPath(outline, ink, style = Stroke(1.3.dp.toPx()))
    }
}

@Composable
private fun EtaAccessMark(ink: Color, full: Boolean) {
    Canvas(Modifier.size(16.dp)) {
        val w = size.width
        val h = size.height
        val shield = Path().apply {
            moveTo(w * .50f, h * .10f)
            lineTo(w * .84f, h * .24f)
            lineTo(w * .80f, h * .60f)
            lineTo(w * .72f, h * .74f)
            lineTo(w * .50f, h * .88f)
            lineTo(w * .28f, h * .74f)
            lineTo(w * .20f, h * .60f)
            lineTo(w * .16f, h * .24f)
            close()
        }
        val stroke = 1.4.dp.toPx()
        drawPath(shield, ink, style = Stroke(stroke, join = StrokeJoin.Round))
        if (full) {
            val bend = Offset(w * .45f, h * .60f)
            drawLine(ink, Offset(w * .34f, h * .48f), bend, stroke, StrokeCap.Round)
            drawLine(ink, bend, Offset(w * .67f, h * .39f), stroke, StrokeCap.Round)
        }
    }
}
