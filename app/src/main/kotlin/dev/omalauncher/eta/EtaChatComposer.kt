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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
    onPermissions: () -> Unit,
    onAttach: () -> Unit,
    onCapture: () -> Unit,
) {
    val colors = etaUi
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    var focused by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var hadIme by remember { mutableStateOf(false) }
    var overLimit by remember(model.activeConversationId) { mutableStateOf(false) }
    val queued = model.queuedMessage
    val queueTitle = etaQueueTitle(model.queuedSending, model.queuedNeedsReview, model.queuedWaitingForNetwork)
    var reviewQueue by remember(model.sessionId, queued?.id) { mutableStateOf(false) }
    val showScreen = (model.designer.draft != null || model.designer.stage != null || model.designer.installed != null || model.designer.failed ||
        (model.historyTarget == null && model.focusTarget == null && model.supportsImages && model.attachments.singleOrNull() is EtaAttachment.Image))
    var reviewScreen by remember(model.sessionId, showScreen) { mutableStateOf(false) }
    val editing = focused || expanded
    val importing = model.importingAttachment
    val canInput = model.canEditAttachments
    val canAttach = model.canEditAttachments
    val canEditImages = canAttach && model.canAttachImages
    val hasAttachments = model.attachments.isNotEmpty()
    val reuseReference = model.willReuseReference
    val clarify = !hasAttachments && model.running && model.consoleAgent == EtaConsoleAgent.Codex && model.telemetry?.codex?.checkingReply != true
    val liveSend = when {
        hasAttachments && model.canQueueMessage -> EtaLiveSend.Queue
        clarify && model.draft.isNotBlank() -> EtaLiveSend.Steer
        else -> null
    }
    val showAttachmentNotice = etaShowNextDraftNotice(model.running, hasAttachments || reuseReference, clarify, model.canQueueMessage)
    val run = model.telemetry
    var detailsExpanded by remember(model.sessionId, run?.began) { mutableStateOf(false) }
    val plan = if (model.running) model.messages.lastOrNull { it.role == "user" && !it.liveClarification }?.turnPlan
        ?.takeIf { it.outcome == null } else null
    val waiting = model.localApproval != null
    val status = if (model.running) {
        etaLiveWorkStatus(plan, run, model.cards, waiting, model.streamHasContent, model.consoleAgent).text()
    } else null
    val showReport = status != null && detailsExpanded
    val usage = model.codexContext.percent?.takeIf { showReport || it >= 70 }
    val compacting = model.compactingInCodex
    val reviewAccess = !model.running && !model.saving && !model.accessSelection.allowsSending
    val detailsScroll = rememberScrollState()
    val draftExtrasDp = (if (reuseReference) 74f else 0f) + (if (hasAttachments) 52f else 0f) +
        (if (showScreen) maxOf(48f, 14f + 20f * density.fontScale) else 0f) +
        (if (showAttachmentNotice) 22f * density.fontScale else 0f) + (if (model.steerNotice != null) 23f * density.fontScale else 0f) +
        (if (reviewAccess) 52f else 0f) + (if (queued != null || model.canQueueMessage) 52f else 0f) + (if (model.quote != null) 48f else 0f) +
        (if (usage != null) 22f * density.fontScale else 0f) +
        (if (importing || overLimit && editing) 24f * density.fontScale else 0f)
    val shape = RoundedCornerShape(22.dp)

    LaunchedEffect(imeVisible, focused, expanded) {
        if (imeVisible && focused) hadIme = true
        if (!imeVisible && hadIme) {
            hadIme = false
            if (focused && !expanded) focusManager.clearFocus()
        }
    }

    LaunchedEffect(showReport, queued?.id, reviewAccess) { detailsScroll.scrollTo(0) }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = minOf(maxHeight.value, viewportDp)
        val detailsHeight = etaComposerDetailsHeight(available, density.fontScale)
        val extras = if (showReport) detailsHeight else minOf(draftExtrasDp, detailsHeight)
        val lines = if (editing) etaComposerLineLimit(available, density.fontScale, expanded, extras) else 1
        val gutter = if (maxWidth < 360.dp) 8.dp else 12.dp
        val compact = etaCompactChatControls(maxWidth.value, density.fontScale)
        val showAccess = model.consoleAgent != null && !compacting
        val resize = editing && (expanded || etaComposerLineLimit(available, density.fontScale, true, extras) > lines)
        val controls = etaComposerControls(
            maxWidth.value - 2 * gutter.value - 8f, density.fontScale,
            buttons = 2 + (if (showAccess) 1 else 0) + (if (liveSend != null) 1 else 0),
            resize = resize,
            capture = editing && !compact && !model.checkingAccess && model.canAttachImages && !compacting,
        )
        val toggleSize = { expanded = !expanded }
        Column(
            Modifier.fillMaxWidth().padding(start = gutter, end = gutter, top = 2.dp, bottom = 8.dp)
                .clip(shape).background(colors.input).border(1.dp, colors.outline, shape)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            Column(Modifier.fillMaxWidth().heightIn(max = detailsHeight.dp).verticalScroll(detailsScroll)) {
                if (reviewAccess) {
                    EtaPill(stringResource(R.string.eta_access_review), modifier = Modifier.fillMaxWidth(),
                        icon = EtaIcon.Alert, onClick = onPermissions)
                }
                if (usage != null) {
                    EtaText(stringResource(R.string.eta_codex_context_used, usage),
                        Modifier.padding(start = 9.dp, top = 4.dp), size = 12,
                        color = if (model.codexContext.high) colors.danger else colors.secondary)
                }
                if (status != null && detailsExpanded) {
                    Column(
                        Modifier.fillMaxWidth().padding(bottom = 5.dp).clip(RoundedCornerShape(14.dp))
                            .background(colors.surface).padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        EtaText(status, size = 13, strong = true)
                        plan?.let { EtaTurnPlanSteps(it) }
                        EtaActivityPanel(model.cards)
                        run?.let { EtaRunMetrics(it) }
                    }
                }
                if (model.localImageAnalysis && model.attachments.any { it is EtaAttachment.Image }) {
                    EtaText(stringResource(R.string.eta_visual_local), Modifier.padding(horizontal = 9.dp), size = 12, color = colors.secondary)
                }
                if (queued != null) {
                    EtaActionRow(stringResource(queueTitle), EtaIcon.Clock) {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        reviewQueue = true
                    }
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
                if (showScreen) {
                    EtaPill(stringResource(model.designer.stage?.screenLabel() ?: R.string.eta_screen_title), icon = EtaIcon.Frame,
                        modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        reviewScreen = true
                    }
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
            }
            BasicTextField(
                value = model.draft,
                onValueChange = { value ->
                    overLimit = !value.etaPromptFits()
                    if (!overLimit) model.updateDraft(value, fromTyping = true)
                },
                enabled = canInput || compacting,
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().onFocusChanged {
                    focused = it.isFocused
                    if (!focused) expanded = false
                },
                textStyle = TextStyle(color = if (canInput || compacting) colors.text else colors.secondary, fontSize = 14.sp, lineHeight = 23.sp),
                cursorBrush = SolidColor(colors.accent),
                minLines = if (expanded) minOf(lines, 5) else 1,
                maxLines = lines,
                decorationBox = { input ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f).heightIn(min = 40.dp).padding(start = 11.dp, end = 11.dp, top = 9.dp, bottom = 5.dp)) {
                            if (model.draft.isEmpty()) {
                                val placeholder = if (clarify) R.string.eta_console_steer else R.string.eta_chat_prompt
                                EtaText(stringResource(placeholder), size = 14, color = colors.secondary, maxLines = 1)
                            }
                            input()
                        }
                        if (controls.resizeInEditor) EtaResizeInput(expanded, canInput, toggleSize)
                    }
                },
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                EtaIconButton(EtaIcon.Plus, stringResource(R.string.eta_chat_attach), canAttach, onClick = onAttach)
                if (showAccess) {
                    EtaAccessButton(model, showLabel = false, onClick = onPermissions)
                }
                if (compacting) {
                    EtaText(stringResource(R.string.eta_context_codex_compact_running),
                        Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, size = 12, maxLines = 2)
                } else if (model.checkingAccess) {
                    EtaText(stringResource(R.string.eta_access_checking),
                        Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, size = 12, maxLines = 2)
                } else if (!model.running) EtaModelControl(model, Modifier.weight(1f), onConfigure)
                if (controls.capture) {
                    EtaIconButton(EtaIcon.Frame, stringResource(R.string.eta_chat_live_capture), canAttach, onClick = onCapture)
                }
                if (resize && !controls.resizeInEditor) EtaResizeInput(expanded, canInput, toggleSize)
                if (status != null) {
                    EtaComposerWorkStatus(status, waiting, detailsExpanded, compact || controls.compactStatus, run, Modifier.weight(1f)) {
                        if (!detailsExpanded && imeVisible && detailsHeight < 48f) {
                            focusManager.clearFocus()
                            keyboard?.hide()
                        }
                        detailsExpanded = !detailsExpanded
                    }
                }
                if (compacting) {
                    EtaIconButton(EtaIcon.Stop, stringResource(R.string.files_cancel), onClick = model::cancelCodexCompaction)
                } else EtaComposerSend(model, canInput && !reviewAccess, liveSend)
            }
        }
    }
    if (showScreen && reviewScreen) EtaScreenSheet(model) { reviewScreen = false }
    if (queued != null && reviewQueue) {
        fun applyToQueue(action: () -> Unit) {
            reviewQueue = false
            if (model.queuedMessage?.id == queued.id) action()
        }
        EtaQueuedMessageSheet(queued, queueTitle, model.canEditQueuedMessage, model.canSendQueuedMessage,
            model.canRemoveQueuedMessage,
            onClose = { reviewQueue = false },
            onEdit = { applyToQueue(model::editQueuedMessage) },
            onSend = { applyToQueue(model::sendQueuedMessage) },
            onRemove = { applyToQueue(model::removeQueuedMessage) })
    }
}

@Composable
private fun EtaComposerWorkStatus(
    status: String, waiting: Boolean, expanded: Boolean, compact: Boolean, run: EtaRunTelemetry?, modifier: Modifier, toggle: () -> Unit,
) {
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
        if (!compact) {
            if (waiting) EtaMark(EtaIcon.Chat, ink, Modifier.size(14.dp)) else EtaTypingIndicator()
        }
        val lines = if (LocalDensity.current.fontScale > 1.3f) 1 else 2
        EtaText(status, Modifier.weight(1f), size = 12, color = ink, maxLines = lines)
        if (!compact && !expanded && !waiting && run != null && LocalDensity.current.fontScale <= 1.15f) EtaRunClock(run)
        EtaMark(EtaIcon.Chevron, ink, Modifier.size(11.dp).rotate(if (expanded) 180f else 0f))
    }
}

@Composable
private fun EtaResizeInput(expanded: Boolean, enabled: Boolean, toggle: () -> Unit) {
    EtaIconButton(
        if (expanded) EtaIcon.Chevron else EtaIcon.Expand,
        stringResource(if (expanded) R.string.eta_chat_input_collapse else R.string.eta_chat_input_expand),
        enabled, onClick = toggle,
    )
}

private enum class EtaLiveSend { Queue, Steer }

@Composable
private fun EtaComposerSend(model: EtaChatModel, canInput: Boolean, liveSend: EtaLiveSend?) {
    if (model.running) {
        EtaIconButton(EtaIcon.Stop, stringResource(R.string.eta_run_stop), primary = liveSend == null, onClick = model::cancel)
        when (liveSend) {
            EtaLiveSend.Queue -> EtaIconButton(EtaIcon.Send, stringResource(R.string.eta_queue_add),
                canInput, primary = true, onClick = model::queueMessage)
            EtaLiveSend.Steer -> EtaIconButton(EtaIcon.Send, stringResource(R.string.eta_console_steer),
                canInput && model.canSteer, primary = true, onClick = model::steer)
            null -> Unit
        }
    } else {
        EtaIconButton(
            EtaIcon.Send, stringResource(R.string.voice_send),
            canInput && !model.checkingAccess && model.configured && (model.draft.isNotBlank() || model.attachments.isNotEmpty()),
            primary = true, onClick = model::send,
        )
    }
}

internal fun etaCompactChatControls(widthDp: Float, fontScale: Float): Boolean = widthDp < 365f * fontScale.coerceAtLeast(1f)

internal data class EtaComposerControls(val resizeInEditor: Boolean, val capture: Boolean, val compactStatus: Boolean)

internal fun etaComposerControls(
    rowDp: Float, fontScale: Float, buttons: Int, resize: Boolean, capture: Boolean,
): EtaComposerControls {
    val scale = fontScale.coerceAtLeast(1f)
    val free = rowDp - 48f * buttons
    val resizeInEditor = resize && free - 48f < 100f * scale
    val afterResize = if (resize && !resizeInEditor) free - 48f else free
    val showCapture = capture && afterResize - 48f >= 100f * scale
    val label = if (showCapture) afterResize - 48f else afterResize
    return EtaComposerControls(resizeInEditor, showCapture, label < 184f * scale)
}

internal fun etaComposerBaseHeight(fontScale: Float): Float = 62f + maxOf(40f, 14f + 23f * fontScale.coerceAtLeast(1f))

internal fun etaComposerDetailsHeight(availableDp: Float, fontScale: Float): Float {
    val remaining = availableDp - etaComposerBaseHeight(fontScale)
    return minOf(availableDp * .44f, remaining, maxOf(48f, remaining - etaChatHeaderHeight.value)).coerceAtLeast(0f)
}

internal fun etaShowNextDraftNotice(running: Boolean, hasFiles: Boolean, clarify: Boolean, canQueue: Boolean) =
    running && hasFiles && (clarify || !canQueue)

internal fun etaComposerLineLimit(viewportDp: Float, fontScale: Float, expanded: Boolean, draftExtrasDp: Float = 0f): Int {
    val room = minOf(viewportDp * .44f, viewportDp - 62f - 14f) - draftExtrasDp
    return (room / (23f * fontScale.coerceAtLeast(1f))).toInt().coerceIn(1, if (expanded) 12 else 5)
}
