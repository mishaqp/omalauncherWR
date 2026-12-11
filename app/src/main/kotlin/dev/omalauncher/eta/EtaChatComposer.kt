// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt#L336-L547
package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R

@Composable
internal fun EtaAgentChatInputBar(
    model: EtaChatModel,
    viewportDp: Float,
    onConfigure: () -> Unit,
    onAttach: () -> Unit,
    onCapture: () -> Unit,
) {
    val colors = etaUi
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    var focused by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var hadIme by remember { mutableStateOf(false) }
    var overLimit by remember(model.activeConversationId) { mutableStateOf(false) }
    var reviewQueue by remember(model.sessionId) { mutableStateOf(false) }
    val editing = focused || expanded
    val importing = model.importingAttachment
    val canInput = !model.loading && !model.saving && !importing
    val canAttach = model.canEditAttachments
    val canEditImages = canAttach && model.supportsImages
    val hasAttachments = model.attachments.isNotEmpty()
    val showAttachmentNotice = model.running && hasAttachments && !model.canQueueMessage
    val reuseReference = model.willReuseReference
    val clarify = model.running && model.consoleAgent == EtaConsoleAgent.Codex
    val run = model.telemetry
    var detailsExpanded by remember(run?.began) { mutableStateOf(false) }
    val plan = if (model.running) model.messages.lastOrNull { it.role == "user" && !it.liveClarification }?.turnPlan
        ?.takeIf { it.outcome == null } else null
    val reportHeight = minOf(220f, viewportDp * .32f)
    val showReport = model.running && detailsExpanded
    val draftExtrasDp = (if (reuseReference) 68f else 0f) + (if (hasAttachments) 48f else 0f) +
        (if (showAttachmentNotice) 18f * density.fontScale else 0f) + (if (model.steerNotice != null) 18f * density.fontScale else 0f) +
        (if (showReport) reportHeight else 0f) + (if (model.queuedMessage != null || model.canQueueMessage) 48f else 0f) +
        (if (model.quote != null) 48f else 0f)
    val lines = if (editing) etaComposerLineLimit(viewportDp, density.fontScale, expanded, draftExtrasDp) else 1
    val shape = RoundedCornerShape(22.dp)

    LaunchedEffect(imeVisible, focused, expanded) {
        if (imeVisible && focused) hadIme = true
        if (!imeVisible && hadIme) {
            hadIme = false
            if (focused && !expanded) focusManager.clearFocus()
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gutter = if (maxWidth < 360.dp) 8.dp else 12.dp
        val compact = etaCompactChatControls(maxWidth.value, density.fontScale)
        Column(Modifier.fillMaxWidth().padding(start = gutter, end = gutter, top = 2.dp, bottom = 8.dp)) {
            if (showReport) {
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 5.dp).heightIn(max = reportHeight.dp)
                        .clip(RoundedCornerShape(14.dp)).background(colors.surface)
                        .verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    plan?.let { EtaTurnPlanSteps(it) }
                    for (tool in model.cards) EtaToolActivity(tool)
                    run?.let { EtaRunMetrics(it) }
                }
            }
            Column(
                Modifier.fillMaxWidth().clip(shape).background(colors.input).border(1.dp, colors.outline, shape)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            ) {
                if (model.queuedMessage != null) {
                    val title = when {
                        model.queuedSending -> R.string.eta_queue_sending
                        model.queuedNeedsReview -> R.string.eta_queue_review
                        model.queuedWaitingForNetwork -> R.string.eta_queue_waiting_network
                        else -> R.string.eta_queue_pending
                    }
                    EtaActionRow(stringResource(title), EtaIcon.Clock) { reviewQueue = true }
                } else if (model.canQueueMessage) {
                    EtaPill(stringResource(R.string.eta_queue_add), icon = EtaIcon.Clock, onClick = model::queueMessage)
                }
                if (showAttachmentNotice) {
                    EtaText(stringResource(R.string.eta_chat_next_draft), Modifier.padding(start = 9.dp, end = 9.dp, top = 4.dp),
                        size = 12, color = colors.secondary, maxLines = 2)
                }
                if (reuseReference) {
                    EtaText(stringResource(R.string.eta_chat_reference_will_use), Modifier.padding(start = 9.dp, top = 4.dp),
                        size = 12, color = colors.secondary)
                    EtaAttachmentTray(model.referenceImages, canAttach, { model.attachReferenceToNextReply() },
                        onAnalyze = (model::analyzeFrame).takeIf { model.canAnalyzeFrame },
                        onCrop = (model::addImageCrop).takeIf { canEditImages },
                        onMark = (model::addImageMarkup).takeIf { canEditImages })
                }
                if (hasAttachments) {
                    EtaAttachmentTray(model.attachments, canAttach, model::removeAttachment,
                        onAnalyze = (model::analyzeFrame).takeIf { model.canAnalyzeFrame },
                        onCrop = (model::addImageCrop).takeIf { canEditImages },
                        onMark = (model::addImageMarkup).takeIf { canEditImages })
                }
                model.quote?.let { EtaQuotePreview(it, onRemove = { model.chooseQuote(null) }) }
                if (importing) {
                    Row(
                        Modifier.padding(start = 8.dp, top = 5.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        EtaTypingIndicator()
                        val progress = if (model.capturingHome) R.string.eta_chat_capture_still_progress else R.string.eta_chat_attach_importing
                        EtaText(stringResource(progress), size = 13, color = colors.secondary)
                    }
                }
                model.steerNotice?.takeIf { model.consoleAgent != null }?.let {
                    EtaText(stringResource(it), Modifier.padding(start = 9.dp, top = 4.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }, size = 13, color = colors.danger)
                }
                if (overLimit && editing) {
                    EtaText(stringResource(R.string.eta_chat_input_limit, ETA_PROMPT_LIMIT),
                        Modifier.padding(start = 9.dp, top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        size = 13, color = colors.danger)
                }
                BasicTextField(
                    value = model.draft,
                    onValueChange = { value ->
                        overLimit = value.length > ETA_PROMPT_LIMIT
                        if (!overLimit) model.updateDraft(value, fromTyping = true)
                    },
                    enabled = canInput,
                    modifier = Modifier.fillMaxWidth().onFocusChanged {
                        focused = it.isFocused
                        if (!focused) expanded = false
                    },
                    textStyle = TextStyle(color = if (canInput) colors.text else colors.secondary, fontSize = 14.sp, lineHeight = 23.sp),
                    cursorBrush = SolidColor(colors.accent),
                    minLines = if (expanded) minOf(lines, 5) else 1,
                    maxLines = lines,
                    decorationBox = { input ->
                        Box(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 11.dp, end = 11.dp, top = 9.dp, bottom = 5.dp)) {
                            if (model.draft.isEmpty()) {
                                val placeholder = if (clarify) R.string.eta_console_steer else R.string.eta_chat_prompt
                                EtaText(stringResource(placeholder), size = 14, color = colors.secondary, maxLines = 1)
                            }
                            input()
                        }
                    },
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    EtaIconButton(EtaIcon.Plus, stringResource(R.string.eta_chat_attach), canAttach, onClick = onAttach)
                    if (!model.running) EtaModelControl(model, Modifier.weight(1f), onConfigure)
                    if (editing && !compact && model.supportsImages && !model.running) {
                        EtaIconButton(EtaIcon.Frame, stringResource(R.string.eta_chat_live_capture), canAttach, onClick = onCapture)
                    }
                    if (editing && (expanded || etaComposerLineLimit(viewportDp, density.fontScale, true, draftExtrasDp) > lines)) {
                        EtaIconButton(
                            if (expanded) EtaIcon.Chevron else EtaIcon.Expand,
                            stringResource(if (expanded) R.string.eta_chat_input_collapse else R.string.eta_chat_input_expand),
                            canInput,
                        ) { expanded = !expanded }
                    }
                    if (model.running) {
                        val waiting = model.localApproval != null
                        val status = etaLiveWorkStatus(plan, run, model.cards, waiting, model.streamed.isNotBlank())
                        EtaComposerWorkStatus(status, waiting, detailsExpanded, Modifier.weight(1f)) { detailsExpanded = !detailsExpanded }
                    }
                    EtaComposerSend(model, canInput, clarify)
                }
            }
        }
    }
    model.queuedMessage?.takeIf { reviewQueue }?.let { queued ->
        EtaQueuedMessageSheet(queued, model.queuedNeedsReview, model.canEditQueuedMessage, model.canSendQueuedMessage,
            model.canRemoveQueuedMessage,
            onClose = { reviewQueue = false },
            onEdit = { reviewQueue = false; model.editQueuedMessage() },
            onSend = { reviewQueue = false; model.sendQueuedMessage() },
            onRemove = { reviewQueue = false; model.removeQueuedMessage() })
    }
    LaunchedEffect(model.queuedMessage) {
        if (model.queuedMessage == null) reviewQueue = false
    }
}

@Composable
private fun EtaComposerWorkStatus(status: EtaLiveWorkStatus, waiting: Boolean, expanded: Boolean, modifier: Modifier, toggle: () -> Unit) {
    val colors = etaUi
    val details = stringResource(R.string.eta_run_details)
    val ink = if (waiting) colors.accent else colors.secondary
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
            .semantics {
                liveRegion = LiveRegionMode.Polite
                if (expanded) collapse { toggle(); true } else expand { toggle(); true }
            }
            .clickable(role = Role.Button, onClickLabel = details, onClick = toggle)
            .padding(start = 4.dp, end = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        EtaText(status.text(), Modifier.weight(1f), size = 12, color = ink, maxLines = 1)
        EtaMark(EtaIcon.Chevron, ink, Modifier.size(11.dp).rotate(if (expanded) 180f else 0f))
    }
}

@Composable
private fun EtaComposerSend(model: EtaChatModel, canInput: Boolean, clarify: Boolean) {
    if (model.running) {
        EtaIconButton(EtaIcon.Stop, stringResource(R.string.eta_run_stop), primary = !clarify, onClick = model::cancel)
        if (clarify && model.draft.isNotBlank()) {
            EtaIconButton(EtaIcon.Send, stringResource(R.string.eta_console_steer), model.canSteer, primary = true, onClick = model::steer)
        }
    } else {
        EtaIconButton(
            EtaIcon.Send, stringResource(R.string.voice_send),
            canInput && model.configured && (model.draft.isNotBlank() || model.attachments.isNotEmpty()),
            primary = true, onClick = model::send,
        )
    }
}

internal fun etaCompactChatControls(widthDp: Float, fontScale: Float): Boolean = widthDp < 365f * fontScale.coerceAtLeast(1f)

internal fun etaComposerLineLimit(viewportDp: Float, fontScale: Float, expanded: Boolean, draftExtrasDp: Float = 0f): Int =
    ((viewportDp * .44f - draftExtrasDp) / (23f * fontScale.coerceAtLeast(1f))).toInt().coerceIn(1, if (expanded) 12 else 5)
