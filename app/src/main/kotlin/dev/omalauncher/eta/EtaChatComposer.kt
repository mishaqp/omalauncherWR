// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt#L336-L547
package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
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
    onAttach: () -> Unit,
) {
    val colors = etaUi
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val imeVisible = WindowInsets.ime.getBottom(density) > 0
    var focused by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var hadIme by remember { mutableStateOf(false) }
    var overLimit by remember(model.activeConversationId) { mutableStateOf(false) }
    val editing = focused || expanded
    val importing = model.importingAttachment
    val canInput = !model.loading && !model.saving && !importing
    val canAttach = model.canEditAttachments
    val canEditImages = canAttach && model.supportsImages
    val reuseReference = model.willReuseReference
    val clarify = model.running && model.consoleAgent == EtaConsoleAgent.Codex
    val draftExtrasDp = (if (reuseReference) 68f else 0f) + (if (model.attachments.isNotEmpty()) 48f else 0f) +
        (if (model.steerNotice != null) 18f * density.fontScale else 0f)
    val lines = if (editing) etaComposerLineLimit(viewportDp, density.fontScale, expanded, draftExtrasDp) else 1

    LaunchedEffect(imeVisible, focused, expanded) {
        if (imeVisible && focused) hadIme = true
        if (!imeVisible && hadIme) {
            hadIme = false
            if (focused && !expanded) focusManager.clearFocus()
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val gutter = if (maxWidth < 360.dp) 2.dp else 4.dp
        Column(Modifier.fillMaxWidth().background(colors.background)) {
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(colors.outline))
            Column(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 2.dp)) {
                if (reuseReference) {
                    EtaText(stringResource(R.string.eta_chat_reference_will_use), Modifier.padding(start = 9.dp, top = 4.dp),
                        size = 12, color = colors.secondary)
                    EtaAttachmentTray(model.referenceImages, canAttach, { model.attachReferenceToNextReply() },
                        onAnalyze = (model::analyzeFrame).takeIf { model.canAnalyzeFrame },
                        onCrop = (model::addImageCrop).takeIf { canEditImages },
                        onMark = (model::addImageMarkup).takeIf { canEditImages })
                }
                if (model.attachments.isNotEmpty()) {
                    EtaAttachmentTray(model.attachments, canAttach, model::removeAttachment,
                        onAnalyze = (model::analyzeFrame).takeIf { model.canAnalyzeFrame },
                        onCrop = (model::addImageCrop).takeIf { canEditImages },
                        onMark = (model::addImageMarkup).takeIf { canEditImages })
                }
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
                        if (!overLimit) model.draft = value
                    },
                    enabled = canInput,
                    modifier = Modifier.fillMaxWidth().onFocusChanged {
                        focused = it.isFocused
                        if (!focused) expanded = false
                    },
                    textStyle = TextStyle(color = if (canInput) colors.text else colors.secondary, fontFamily = colors.font, fontSize = 14.sp, lineHeight = 23.sp),
                    cursorBrush = SolidColor(colors.accent),
                    minLines = if (editing) minOf(lines, if (expanded) 5 else 2) else 1,
                    maxLines = lines,
                    decorationBox = { input ->
                        Column {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = if (editing) 0.dp else 52.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (!editing) {
                                    EtaIconButton(EtaIcon.Plus, stringResource(R.string.eta_chat_attach), canAttach, onClick = onAttach)
                                }
                                Box(Modifier.weight(1f).padding(
                                    start = if (editing) 10.dp else 1.dp,
                                    end = if (editing) 10.dp else 2.dp,
                                    top = if (editing) 8.dp else 3.dp,
                                    bottom = 3.dp,
                                )) {
                                    if (model.draft.isEmpty()) {
                                        val placeholder = if (clarify) R.string.eta_console_steer else R.string.eta_chat_prompt
                                        EtaText(stringResource(placeholder), size = 14, color = colors.secondary, maxLines = 1)
                                    }
                                    input()
                                }
                                if (!editing) EtaComposerSend(model, canInput, clarify)
                            }
                            if (editing) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    EtaIconButton(EtaIcon.Plus, stringResource(R.string.eta_chat_attach), canAttach, onClick = onAttach)
                                    Spacer(Modifier.weight(1f))
                                    if (expanded || etaComposerLineLimit(viewportDp, density.fontScale, true, draftExtrasDp) > lines) {
                                        EtaIconButton(
                                            if (expanded) EtaIcon.Chevron else EtaIcon.Expand,
                                            stringResource(if (expanded) R.string.eta_chat_input_collapse else R.string.eta_chat_input_expand),
                                            canInput,
                                        ) { expanded = !expanded }
                                    }
                                    EtaComposerSend(model, canInput, clarify)
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun EtaComposerSend(model: EtaChatModel, canInput: Boolean, clarify: Boolean) {
    if (model.running) {
        if (clarify && model.draft.isNotBlank()) {
            EtaIconButton(EtaIcon.Send, stringResource(R.string.eta_console_steer), model.canSteer, onClick = model::steer)
        }
        EtaIconButton(EtaIcon.Stop, stringResource(R.string.eta_run_stop), onClick = model::cancel)
    } else {
        EtaIconButton(
            EtaIcon.Send, stringResource(R.string.voice_send),
            canInput && model.configured && (model.draft.isNotBlank() || model.attachments.isNotEmpty()),
            onClick = model::send,
        )
    }
}

internal fun etaCompactChatControls(widthDp: Float, fontScale: Float): Boolean = widthDp < 365f * fontScale.coerceAtLeast(1f)

internal fun etaComposerLineLimit(viewportDp: Float, fontScale: Float, expanded: Boolean, draftExtrasDp: Float = 0f): Int =
    ((viewportDp * .44f - draftExtrasDp) / (23f * fontScale.coerceAtLeast(1f))).toInt().coerceIn(1, if (expanded) 12 else 5)
