// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatInputBar.kt#L336-L547
package dev.omalauncher.eta

import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeGestures
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import java.lang.ref.WeakReference

internal enum class EtaComposerRoute { Models, Settings, History }

private class EtaPanelRequest(model: EtaChatModel, val route: EtaComposerRoute) {
    val target = WeakReference(model)
    val created = SystemClock.elapsedRealtime()
}

private var panelRequest by mutableStateOf<EtaPanelRequest?>(null)

internal fun etaOpenFromPanel(model: EtaChatModel, route: EtaComposerRoute) {
    panelRequest = EtaPanelRequest(model, route)
}

@Composable
internal fun EtaComposerNavigation(
    model: EtaChatModel,
    onModels: () -> Unit,
    onSettings: () -> Unit,
    onHistory: () -> Unit,
) {
    val request = panelRequest ?: return
    if (model.loading || !LocalWindowInfo.current.isWindowFocused || request.target.get() !== model) return
    LaunchedEffect(model, request) {
        if (panelRequest !== request) return@LaunchedEffect
        panelRequest = null
        if (SystemClock.elapsedRealtime() - request.created > 10_000 || EtaTasks.current !== model) return@LaunchedEffect
        when (request.route) {
            EtaComposerRoute.Models -> if (model.canChooseOptions) onModels()
            EtaComposerRoute.Settings -> onSettings()
            EtaComposerRoute.History -> onHistory()
        }
    }
}

@Composable
internal fun EtaAgentChatInputBar(
    model: EtaChatModel,
    viewportDp: Float,
    onConfigure: () -> Unit,
    showModel: Boolean,
    onPermissions: () -> Unit,
    onAttach: () -> Unit,
    onCapture: () -> Unit,
    onSettings: () -> Unit = onConfigure,
    inlineTask: MutableState<Boolean>? = null,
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
    var reviewQueue by remember(model.sessionId, queued == null) { mutableStateOf(false) }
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
    val clarify = !hasAttachments && model.running && (model.controlAvailable ||
        model.consoleAgent == EtaConsoleAgent.Codex && model.telemetry?.codex?.checkingReply != true)
    val showAttachmentNotice = etaShowNextDraftNotice(model.running, hasAttachments || reuseReference, clarify, model.canQueueMessage)
    val run = model.telemetry
    var detailsExpanded by remember(model.sessionId, run?.began) { mutableStateOf(false) }
    val plan = if (model.running) etaProgressPlan(model.messages) else null
    val waiting = model.running && model.etaWaitingForInput()
    val streaming by remember(model) { derivedStateOf { model.streamed.isNotBlank() } }
    val status = if (model.running) etaRunningStatus(model, plan, waiting, streaming) else null
    val showReport = status != null && detailsExpanded
    val usage = model.codexContext.percent?.takeIf { showReport || it >= 70 }
    val compacting = model.compactingInCodex
    val reviewAccess = !model.running && !model.saving && !model.accessSelection.allowsSending
    val detailsScroll = rememberScrollState()
    val draftExtrasDp = (if (model.controlAvailable) 48f else 0f) + (if (reuseReference) 74f else 0f) + (if (hasAttachments) 52f else 0f) +
        (if (showScreen) maxOf(48f, 14f + 20f * density.fontScale) else 0f) +
        (if (showAttachmentNotice) 22f * density.fontScale else 0f) + (if (model.steerNotice != null) 23f * density.fontScale else 0f) +
        (if (reviewAccess) 52f else 0f) + (if (queued != null || model.canQueueMessage) 52f else 0f) + (if (model.quote != null) 48f else 0f) +
        (if (usage != null) 22f * density.fontScale else 0f) +
        (if (importing || overLimit && editing) 24f * density.fontScale else 0f)

    LaunchedEffect(imeVisible, focused, expanded) {
        if (imeVisible && focused) hadIme = true
        if (!imeVisible && hadIme) {
            hadIme = false
            if (focused && !expanded) focusManager.clearFocus()
        }
    }

    LaunchedEffect(showReport, queued?.id, reviewAccess) { detailsScroll.scrollTo(0) }

    BoxWithConstraints(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeGestures.only(WindowInsetsSides.Bottom))) {
        val available = minOf(maxHeight.value, viewportDp)
        val detailsHeight = etaComposerDetailsHeight(available, density.fontScale)
        val extras = if (showReport) detailsHeight else minOf(draftExtrasDp, detailsHeight)
        val lines = if (editing || model.draft.isNotBlank()) etaComposerLineLimit(available, density.fontScale, expanded, extras) else 1
        val gutter = if (maxWidth < 340.dp) 6.dp else 11.dp
        val compact = etaCompactChatControls(maxWidth.value, density.fontScale)
        val compactSteer = compact && clarify && model.draft.isNotBlank()
        val showExpand = editing && (expanded || !compactSteer && maxWidth >= 280.dp &&
            etaComposerLineLimit(available, density.fontScale, true, extras) > lines)
        val showCapture = editing && !compact && !model.checkingAccess && model.canAttachImages && !compacting &&
            etaFitsComposerSettings(maxWidth.value - 2 * gutter.value - 8f, density.fontScale,
                model.consoleAgent != null, capture = true, expand = showExpand)
        val showSettings = !model.running && !compacting && !model.checkingAccess &&
            etaFitsComposerSettings(maxWidth.value - 2 * gutter.value - 8f, density.fontScale,
                model.consoleAgent != null, showCapture, showExpand)
        val optionsWidth = maxWidth.value - 2 * gutter.value - 8f - 42f - 48f - 4f -
            (if (showSettings) 42f else 0f) - (if (showCapture) 48f else 0f) - (if (showExpand) 48f else 0f)
        Column(
            Modifier.fillMaxWidth().padding(start = gutter, end = gutter, top = 3.dp, bottom = 6.dp)
                .etaComposerSkin()
                .padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 3.dp),
        ) {
            Column(Modifier.fillMaxWidth().heightIn(max = detailsHeight.dp).verticalScroll(detailsScroll)) {
                if (reviewAccess) {
                    EtaPill(stringResource(R.string.eta_access_review), modifier = Modifier.fillMaxWidth(),
                        icon = EtaIcon.Alert, onClick = onPermissions)
                }
                if (inlineTask != null) EtaTaskOverview(model, sheet = inlineTask, inlineHeight = detailsHeight)
                if (usage != null) {
                    EtaText(stringResource(R.string.eta_codex_context_used, usage),
                        Modifier.padding(start = 9.dp, top = 4.dp), size = 12,
                        color = if (model.codexContext.high) colors.danger else colors.secondary)
                }
                if (inlineTask == null && model.running) EtaTurnControls(model, plan)
                if (status != null && detailsExpanded) EtaProgressDetails(status, plan, model.cards, run)
                if (model.localImageAnalysis && model.attachments.any { it is EtaAttachment.Image }) {
                    EtaText(stringResource(R.string.eta_visual_local), Modifier.padding(horizontal = 9.dp), size = 12, color = colors.secondary)
                }
                if (queued != null || model.canQueueMessage) {
                    EtaFollowUpActions(model, queueTitle, clarify) {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        reviewQueue = true
                    }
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
                model.steerNotice?.let {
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
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().testTag("eta_chat_input").animateContentSize(tween(145), Alignment.BottomStart).onFocusChanged {
                    focused = it.isFocused
                    if (!focused) expanded = false
                },
                textStyle = TextStyle(color = if (canInput || compacting) colors.text else colors.secondary, fontSize = 15.sp, lineHeight = 22.sp),
                cursorBrush = SolidColor(colors.accent),
                minLines = if (expanded) minOf(lines, 5) else 1,
                maxLines = lines,
                decorationBox = { input ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(start = 10.dp, end = 10.dp, top = 7.dp, bottom = 2.dp)) {
                        if (model.draft.isEmpty()) {
                            val placeholder = if (clarify) R.string.eta_console_steer else R.string.eta_surface_ask
                            EtaText(stringResource(placeholder), size = 15, color = colors.secondary, maxLines = 1)
                        }
                        input()
                    }
                },
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                EtaComposerAction(EtaIcon.Plus, stringResource(R.string.eta_chat_attach),
                    Modifier.testTag("eta_chat_attach"), enabled = canAttach, compact = true, onClick = onAttach)
                if (compacting) {
                    EtaText(stringResource(R.string.eta_context_codex_compact_running),
                        Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, size = 12, maxLines = 2)
                } else if (model.checkingAccess) {
                    EtaText(stringResource(R.string.eta_access_checking),
                        Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, size = 12, maxLines = 2)
                } else if (!model.running) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (showModel) EtaComposerModel(model, Modifier.weight(1f, fill = false).testTag("eta_chat_model"),
                            compact = true, onClick = onConfigure)
                        else EtaModeChip(model, Modifier.weight(1f, fill = false), onConfigure)
                        if (model.consoleAgent != null) {
                            val chip = etaAccessChip(optionsWidth, density.fontScale)
                            EtaAccessButton(model, showLabel = chip != EtaAccessChip.Icon,
                                compactLabel = chip == EtaAccessChip.Label,
                                modifier = Modifier.widthIn(max = etaAccessWidth(optionsWidth, density.fontScale).dp),
                                onClick = onPermissions)
                        }
                    }
                }
                if (model.consoleAgent != null && !compacting && (model.running || model.checkingAccess)) {
                    val showAccess = !model.checkingAccess && optionsWidth >= 214f * density.fontScale.coerceAtLeast(1f)
                    EtaAccessButton(model, showLabel = showAccess, compactLabel = showAccess, onClick = onPermissions)
                }
                if (showCapture) {
                    EtaIconButton(EtaIcon.Frame, stringResource(R.string.eta_chat_live_capture), canAttach, onClick = onCapture)
                }
                if (showExpand) {
                    EtaIconButton(
                        if (expanded) EtaIcon.Chevron else EtaIcon.Expand,
                        stringResource(if (expanded) R.string.eta_chat_input_collapse else R.string.eta_chat_input_expand),
                        canInput,
                    ) { expanded = !expanded }
                }
                if (status != null) {
                    val stageSheet = inlineTask?.takeUnless { etaTaskFitsInline(detailsHeight) }
                    EtaComposerWorkStatus(status, waiting, detailsExpanded && stageSheet == null, compact, run, Modifier.weight(1f)) {
                        if (stageSheet != null || !detailsExpanded && imeVisible && (plan != null || detailsHeight < 48f)) {
                            focusManager.clearFocus()
                            keyboard?.hide()
                        }
                        if (stageSheet != null) stageSheet.value = true else detailsExpanded = !detailsExpanded
                    }
                }
                if (showSettings) {
                    EtaComposerAction(EtaIcon.Settings, stringResource(R.string.eta_chat_drawer_settings),
                        Modifier.testTag("eta_chat_settings"), compact = true, onClick = onSettings)
                }
                if (compacting) {
                    EtaComposerAction(EtaIcon.Stop, stringResource(R.string.files_cancel), primary = true, onClick = model::cancelCodexCompaction)
                } else EtaComposerSend(model, canInput && !reviewAccess, clarify)
            }
        }
    }
    if (showScreen && reviewScreen) EtaScreenSheet(model) { reviewScreen = false }
    if (queued != null && reviewQueue) EtaFollowUpSheet(model) { reviewQueue = false }
}

@Composable
private fun EtaComposerWorkStatus(
    status: String, waiting: Boolean, expanded: Boolean, compact: Boolean, run: EtaRunTelemetry?, modifier: Modifier, toggle: () -> Unit,
) {
    val colors = etaUi
    val details = stringResource(R.string.eta_run_details)
    val ink = if (waiting) colors.accent else colors.secondary
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).testTag("eta_chat_stage")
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
private fun EtaComposerSend(model: EtaChatModel, canInput: Boolean, clarify: Boolean) {
    if (model.running) {
        EtaComposerAction(EtaIcon.Stop, stringResource(R.string.eta_run_stop), Modifier.testTag("eta_chat_stop"), primary = true, onClick = model::cancel)
        if (model.canQueueMessage && model.attachments.isNotEmpty()) {
            EtaComposerAction(EtaIcon.Send, stringResource(R.string.eta_queue_add), enabled = canInput, primary = true, onClick = model::queueMessage)
        } else if (clarify && model.draft.isNotBlank()) {
            EtaComposerAction(EtaIcon.Send, stringResource(R.string.eta_console_steer), Modifier.testTag("eta_chat_steer"), enabled = canInput && model.canSteer, primary = true, onClick = model::steer)
        }
    } else {
        EtaComposerAction(
            EtaIcon.Send, stringResource(R.string.voice_send), Modifier.testTag("eta_chat_send"),
            enabled = canInput && !model.checkingAccess && model.configured && (model.draft.isNotBlank() || model.attachments.isNotEmpty()),
            primary = true, onClick = model::send,
        )
    }
}

internal fun etaCompactChatControls(widthDp: Float, fontScale: Float): Boolean = widthDp < 365f * fontScale.coerceAtLeast(1f)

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

@Composable
internal fun Modifier.etaComposerSkin(compact: Boolean = false): Modifier {
    val shape = if (compact) RoundedCornerShape(18.dp) else RoundedCornerShape(24.dp)
    return clip(shape).background(etaUi.input).border(.5.dp, etaUi.outline.copy(alpha = .70f), shape)
}

@Composable
internal fun EtaComposerDivider() {
    Spacer(Modifier.width(1.dp).height(19.dp).background(etaUi.secondary.copy(alpha = .50f)))
}

@Composable
internal fun EtaComposerAction(
    icon: EtaIcon,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = etaUi
    Box(
        modifier.size(if (compact) 42.dp else 48.dp).clip(CircleShape)
            .semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (primary) {
            val fill by animateColorAsState(
                if (enabled) colors.text else colors.raised, tween(135), label = "sendFill")
            val ink by animateColorAsState(
                if (enabled) colors.background else colors.secondary.copy(alpha = .6f), tween(135), label = "sendInk")
            Box(Modifier.size(if (compact) 28.dp else 35.dp).background(fill, CircleShape),
                contentAlignment = Alignment.Center) {
                EtaMark(icon, ink, Modifier.size(if (compact) 16.dp else 18.dp))
            }
        } else {
            EtaMark(icon, if (enabled) colors.text else colors.secondary, Modifier.size(if (compact) 20.dp else 23.dp))
        }
    }
}

internal fun etaComposerModelName(config: EtaConfig, profiles: List<EtaConfig>): String {
    fun name(item: EtaConfig) = if (item.provider == EtaProviderId.CUSTOM) item.model else item.modelLabel
    val label = name(config)
    val matches = profiles.filter { name(it) == label }
    if (matches.none { it.conversationKey != config.conversationKey }) return label
    val same = matches.filter { it.provider == config.provider }
    val suffix = if (same.any { it.conversationKey != config.conversationKey }) {
        val index = same.indexOfFirst { it.conversationKey == config.conversationKey }
        if (index < 0) return config.modelLabel
        " ${index + 1}"
    } else ""
    return "${config.provider.label}$suffix · $label"
}

@Composable
internal fun etaCurrentModel(model: EtaChatModel): String {
    val console = model.consoleAgent
    val current = model.consoleSettings.model ?: model.consoleDefaultModel
    return when {
        console != null -> remember(current, console) {
            current?.let { etaHeaderModelName(etaCompactModelName(it)) }?.takeIf { it.isNotBlank() } ?: console.label
        }
        else -> model.config?.let { config ->
            val name = remember(config, model.profiles) {
                val label = etaComposerModelName(config, model.profiles)
                if (config.provider == EtaProviderId.CUSTOM) label else etaHeaderModelName(label)
            }
            if (model.apiRootEnabled) stringResource(R.string.eta_chrome_root) + " · " + name else name
        } ?: stringResource(R.string.eta_chat_select_model)
    }
}

@Composable
internal fun EtaComposerModel(model: EtaChatModel, modifier: Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val console = model.consoleAgent
    val current = model.consoleSettings.model ?: model.consoleDefaultModel
    val label = etaCurrentModel(model)
    val recipient = if (console != null) listOfNotNull(console.label, current).joinToString(" · ") else model.config?.modelLabel ?: label
    val action = stringResource(if (console == null) R.string.eta_chat_select_model else R.string.eta_console_options_title)
    Row(
        modifier.heightIn(min = if (compact) 42.dp else 48.dp).clip(RoundedCornerShape(16.dp))
            .semantics { stateDescription = recipient }
            .clickable(enabled = model.canChooseOptions, role = Role.Button, onClickLabel = action, onClick = onClick)
            .padding(horizontal = if (compact) 6.dp else 10.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EtaText(label, Modifier.weight(1f, fill = false), size = if (compact) 13 else 14, maxLines = 1)
        EtaMark(EtaIcon.Chevron, etaUi.text, Modifier.size(12.dp))
    }
}

internal fun etaFitsComposerSettings(
    rowWidth: Float, fontScale: Float, access: Boolean, capture: Boolean, expand: Boolean,
): Boolean {
    val sideControls = 3 + (if (access) 1 else 0) + (if (capture) 1 else 0) + (if (expand) 1 else 0)
    return rowWidth - sideControls * 48f >= 88f * fontScale.coerceAtLeast(1f)
}
