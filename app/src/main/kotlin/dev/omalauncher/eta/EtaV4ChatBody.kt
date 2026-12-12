// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// Adapted for Omalauncher from https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L141-L225
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt#L380-L556
package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight
import kotlinx.coroutines.launch

@Composable
internal fun EtaAgentChatBody(model: EtaChatModel, onReviewRecovery: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = etaUi
    val visibleMessages = remember(model.messages) {
        model.messages.filter { row ->
            when (row.role) {
                "user" -> row.text.isNotBlank() || row.attachmentNames.isNotEmpty()
                "assistant" -> row.text.isNotBlank()
                "activity" -> row.journal.isNotEmpty()
                else -> false
            }
        }
    }
    val rows = remember(visibleMessages) { etaTimelineRows(visibleMessages) }
    val activeRequest = visibleMessages.indexOfLast { it.role == "user" && !it.liveClarification }
    val run = model.telemetry
    val approval = model.localApproval
    val questionForm = model.questionForm
    val pendingRequest = activeRequest.takeIf { model.running || approval != null || onReviewRecovery != null }
    val reportRows = remember(rows, visibleMessages, pendingRequest) { etaAnswerReportRows(rows, visibleMessages, pendingRequest) }
    val relocatedRequests = remember(reportRows) { reportRows.values.mapTo(HashSet()) { it.messageIndex } }
    val canEditImages = model.canEditAttachments && model.supportsImages
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val dragging by state.interactionSource.collectIsDraggedAsState()
    val viewport = remember(model) { EtaChatViewportEvents(model.revealLatest) }
    var followBottom by rememberSaveable { mutableStateOf(true) }
    var searchHighlight by remember { mutableStateOf<Pair<Int, EtaHistoryHit>?>(null) }
    var quoteHighlight by remember { mutableStateOf<Int?>(null) }
    val scrolling = dragging || state.isScrollInProgress
    LaunchedEffect(state.lastScrolledBackward) {
        if (state.lastScrolledBackward && state.canScrollForward) followBottom = false
    }
    LaunchedEffect(scrolling, state.canScrollForward) {
        if (scrolling) {
            searchHighlight = null
            quoteHighlight = null
        }
        followBottom = viewport.followAfterScroll(followBottom, scrolling, state.canScrollForward) &&
            searchHighlight == null && quoteHighlight == null
    }
    val latestImageRow = visibleMessages.lastOrNull { it.role == "user" && it.imageAttachmentNames.isNotEmpty() }
    val conversationId = model.activeConversationId
    val bottomTarget by remember(model, state) {
        derivedStateOf {
            val layout = state.layoutInfo
            val lastRow = layout.visibleItemsInfo.lastOrNull { it.index < layout.totalItemsCount - 1 }
            etaBottomTarget(layout.totalItemsCount, layout.viewportSize.height, lastRow?.size ?: 0,
                following = followBottom && !dragging && !state.isScrollInProgress && model.historyJump == null,
                canScrollForward = state.canScrollForward)
        }
    }
    LaunchedEffect(bottomTarget) {
        bottomTarget?.let { state.scrollToItem(it.index) }
    }
    LaunchedEffect(model.revealLatest) {
        if (viewport.reveal(model.revealLatest, jumping = model.historyJump != null)) {
            searchHighlight = null
            quoteHighlight = null
            followBottom = true
        }
    }
    LaunchedEffect(model.historyJump, model.loading) {
        val hit = model.historyJump ?: return@LaunchedEffect
        if (model.loading) return@LaunchedEffect
        val index = etaHistoryMessageIndex(hit, visibleMessages)
        if (index != null) {
            val answer = reportRows.entries.firstOrNull { index in it.value.journalIndices }?.key
            val row = rows.indexOfFirst { if (answer != null) it.messageIndex == answer else it.owns(index) }
            if (row >= 0) {
                followBottom = false
                quoteHighlight = null
                searchHighlight = index to hit
                state.scrollToItem(row)
            }
        }
        model.clearHistoryJump(hit)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gutter = if (maxWidth < 360.dp) 12.dp else 16.dp
        val header = if (maxHeight >= etaChatHeaderHeight) etaChatHeaderHeight else 0.dp
        LazyColumn(
            Modifier.fillMaxSize(), state = state,
            contentPadding = PaddingValues(start = gutter, end = gutter, top = header + 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(rows, key = { "message-${it.messageIndex}" }) { row ->
                val index = row.messageIndex
                val message = visibleMessages[index]
                val detailsRow = reportRows[index] ?: row.takeUnless { index in relocatedRequests }
                val journals = detailsRow?.journalIndices.orEmpty()
                val found = searchHighlight?.takeIf { it.first == index || it.first in journals }
                val archivedCards = journals.flatMap { visibleMessages[it].journal }
                val focusedTool = found?.let { (hitIndex, hit) ->
                    hit.toolIndex?.let { tool ->
                        journals.takeWhile { it != hitIndex }.sumOf { visibleMessages[it].journal.size } + tool
                    }
                }
                if (message.role == "activity") {
                    EtaActivityJournal(message.journal, focusedTool = found?.second?.toolIndex, onExpand = { followBottom = false })
                } else {
                    val setId = message.imageSetId
                    val images = if (conversationId != null && setId != null) {
                        key(conversationId, setId) {
                            val outgoing = model.outgoingImages(setId)
                            val saved by produceState(outgoing.orEmpty(), conversationId, setId, outgoing) {
                                value = outgoing ?: model.loadSentImages(conversationId, setId)
                            }
                            saved
                        }
                    } else if (message === latestImageRow &&
                        message.imageAttachmentNames == model.referenceImages.map(EtaAttachment.Image::name)) {
                        model.referenceImages
                    } else emptyList()
                    val latest = detailsRow?.messageIndex == activeRequest
                    val requestRun = run.takeIf { latest }
                    val plan = detailsRow?.messageIndex?.let { visibleMessages[it].turnPlan }
                    val cards = archivedCards.ifEmpty { if (latest) model.cards else emptyList() }
                    val review = onReviewRecovery.takeIf { latest }
                    val showPending = !model.running && review != null && plan?.outcome == null && requestRun == null
                    val liveInComposer = latest && model.running
                    val status = when {
                        liveInComposer -> null
                        showPending -> stringResource(R.string.eta_chat_progress_paused)
                        else -> etaTurnStatusText(plan, requestRun, cards, latest && approval != null)
                    }
                    val hasDetails = !liveInComposer && (plan != null || requestRun != null || cards.isNotEmpty() || review != null)
                    var expanded by rememberSaveable { mutableStateOf(false) }
                    LaunchedEffect(focusedTool) { if (focusedTool != null) expanded = true }
                    val toggle = {
                        expanded = !expanded
                        if (expanded) followBottom = false
                    }
                    val mark = if (found != null || quoteHighlight == index) {
                        Modifier.background(colors.accentSoft, RoundedCornerShape(9.dp))
                    } else Modifier
                    val quote = message.quote
                    val quoteSource = remember(quote, visibleMessages) {
                        quote?.sourceIndex(visibleMessages.subList(0, index))
                    }
                    val jumpToQuote: (() -> Unit)? = quoteSource?.let { source ->
                        {
                            val target = rows.indexOfFirst { it.messageIndex == source }
                            if (target >= 0) {
                                followBottom = false
                                searchHighlight = null
                                quoteHighlight = source
                                scope.launch { state.scrollToItem(target) }
                            }
                        }
                    }
                    val quoteMessage: (() -> Unit)? = if (!model.canEditAttachments || model.steerPending) null else ({
                        etaQuote(visibleMessages, index)?.let {
                            model.chooseQuote(it)
                            searchHighlight = null
                            quoteHighlight = null
                            followBottom = true
                        }
                    })
                    Column(Modifier.fillMaxWidth().then(mark)) {
                        EtaTimelineMessage(message, images,
                            onReattach = (model::reattachImage).takeIf { canEditImages },
                            onCrop = (model::addImageCrop).takeIf { canEditImages },
                            onMark = (model::addImageMarkup).takeIf { canEditImages },
                            onQuote = quoteMessage, onJumpToQuote = jumpToQuote)
                        if (status != null) EtaTurnProgressLine(status, expanded, toggle)
                        else if (hasDetails) EtaAnswerReportControl(expanded, toggle)
                        if (expanded && hasDetails) {
                            Column(Modifier.fillMaxWidth().padding(top = 3.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                plan?.let { EtaTurnPlanSteps(it) }
                                for ((toolIndex, tool) in cards.withIndex()) EtaToolActivity(tool, focused = toolIndex == focusedTool)
                                requestRun?.let { EtaRunMetrics(it) }
                                if (review != null) {
                                    val detail = model.lastStep?.let { step ->
                                        val label = if (step.completed) R.string.eta_console_checkpoint_completed else R.string.eta_console_checkpoint_pending
                                        stringResource(label, step.label)
                                    }
                                    EtaActionRow(stringResource(R.string.eta_recovery_review), EtaIcon.Search, detail = detail, onClick = review)
                                }
                            }
                        }
                    }
                }
            }
            if (model.streamed.isNotEmpty()) item { EtaTimelineMessage(EtaMessage("assistant", model.streamed)) }
            if (approval != null) item(key = "approval-${approval.id}") {
                if (approval.question != null) {
                    EtaQuestionCard(approval, questionForm, model.credentials) { model.answerLocalQuestion(approval, it) }
                } else {
                    EtaPermissionCard(approval.detail) { allow -> model.answerLocalApproval(approval, allow) }
                }
            }
            item(key = "chat-bottom") { Spacer(Modifier.height(1.dp)) }
        }
        if (!followBottom && !dragging && state.canScrollForward) {
            EtaPill(
                stringResource(R.string.eta_chat_latest), primary = true,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = gutter, bottom = 7.dp),
            ) {
                searchHighlight = null
                quoteHighlight = null
                followBottom = true
            }
        }
    }
}

internal fun etaAnswerReportRows(
    rows: List<EtaTimelineRow>,
    messages: List<EtaMessage>,
    pendingRequest: Int?,
): Map<Int, EtaTimelineRow> {
    val reports = mutableMapOf<Int, EtaTimelineRow>()
    var answer: Int? = null
    for (row in rows.asReversed()) {
        val message = messages[row.messageIndex]
        if (message.role == "assistant" && answer == null) {
            answer = row.messageIndex
        } else if (message.role == "user" && !message.liveClarification) {
            if (row.messageIndex != pendingRequest) answer?.let { reports[it] = row }
            answer = null
        }
    }
    return reports
}

@Composable
private fun EtaAnswerReportControl(expanded: Boolean, toggle: () -> Unit) {
    val label = stringResource(R.string.eta_chat_completed_details)
    Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp))
            .semantics { if (expanded) collapse { toggle(); true } else expand { toggle(); true } }
            .clickable(role = Role.Button, onClickLabel = label, onClick = toggle).padding(horizontal = 11.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        EtaText(label, size = 14, strong = true)
    }
}

@Composable
private fun EtaPermissionCard(detail: String, onDecision: (Boolean) -> Unit) {
    val colors = etaUi
    val title = stringResource(R.string.eta_console_approval)
    var open by rememberSaveable { mutableStateOf(false) }
    EtaActionRow(title, EtaIcon.Alert, prominent = true) { open = true }
    if (open) EtaMobileSheet(title, onClose = { open = false }, secure = true) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).padding(horizontal = 14.dp).clip(RoundedCornerShape(12.dp))
                .background(colors.input).verticalScroll(rememberScrollState()).padding(10.dp),
        ) {
            LeftToRight {
                SelectionContainer {
                    BasicText(detail, Modifier.fillMaxWidth(), style = TextStyle(color = colors.text, fontSize = 13.sp,
                        lineHeight = 19.sp, fontFamily = FontFamily.Monospace))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            EtaPill(stringResource(R.string.eta_console_deny), modifier = Modifier.weight(1f)) {
                open = false
                onDecision(false)
            }
            EtaPill(stringResource(R.string.eta_console_allow_once), primary = true, modifier = Modifier.weight(1f)) {
                open = false
                onDecision(true)
            }
        }
    }
}

@Composable
internal fun EtaEmptyChat(model: EtaChatModel, target: String?, modifier: Modifier = Modifier, onPick: () -> Unit) {
    val colors = etaUi
    if (model.saving || model.importingAttachment || model.draft.isNotBlank() || model.attachments.isNotEmpty()) return
    val suggestions = if (target == null) listOf(
        R.string.eta_chat_prompt_owl to EtaIcon.Plus,
        R.string.eta_chat_prompt_arch_status to EtaIcon.Check,
        R.string.eta_chat_prompt_linux_apps to EtaIcon.Search,
    ) else listOf(R.string.eta_chat_prompt_widget_review to EtaIcon.Search)
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for ((id, icon) in suggestions) {
            val prompt = stringResource(id)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) { model.updateDraft(prompt); onPick() }
                    .heightIn(min = 48.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                EtaMark(icon, colors.secondary, Modifier.size(16.dp))
                EtaText(prompt, Modifier.weight(1f), color = colors.text, size = 14)
            }
        }
    }
}

private val owlAnswerText = TextStyle(fontSize = 15.sp, lineHeight = 23.5.sp, letterSpacing = 0.2.sp)

@Composable
private fun EtaTimelineMessage(
    message: EtaMessage, images: List<EtaAttachment.Image> = emptyList(),
    onReattach: ((EtaAttachment.Image) -> Unit)? = null,
    onCrop: ((EtaAttachment.Image, EtaImageRegion) -> Int?)? = null,
    onMark: ((EtaAttachment.Image, List<EtaImageStroke>) -> Int?)? = null,
    onQuote: (() -> Unit)? = null,
    onJumpToQuote: (() -> Unit)? = null,
) {
    val colors = etaUi
    val quoteGesture = if (onQuote == null) Modifier else Modifier.etaQuoteLongPress(onQuote)
    if (message.role == "user") {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 5.dp)
            Column(
                Modifier.widthIn(max = minOf(maxWidth * .80f, 520.dp)).then(quoteGesture).background(colors.bubble, shape)
                    .padding(horizontal = 13.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                message.quote?.let { EtaQuoteExcerpt(it, onJump = onJumpToQuote) }
                if (message.text.isNotBlank()) SelectionContainer { EtaText(message.text, size = 15) }
                if (message.attachmentNames.isNotEmpty()) {
                    EtaSentAttachments(message.attachmentNames, images, message.imageAttachmentNames, onReattach, onCrop, onMark)
                }
            }
        }
    } else {
        val shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 5.dp, bottomEnd = 16.dp)
        EtaMarkdown(message.text, quoteGesture.background(colors.surface, shape).padding(horizontal = 13.dp, vertical = 9.dp),
            bodyStyle = owlAnswerText)
    }
}

@Composable
private fun EtaActivityJournal(cards: List<EtaToolCard>, focusedTool: Int? = null, onExpand: () -> Unit) {
    val colors = etaUi
    val label = stringResource(R.string.eta_chat_activity_log)
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(focusedTool) { if (focusedTool != null) expanded = true }
    fun showDetails(visible: Boolean): Boolean {
        if (expanded == visible) return false
        expanded = visible
        if (visible) onExpand()
        return true
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp))
                .semantics { if (expanded) collapse { showDetails(false) } else expand { showDetails(true) } }
                .clickable(role = Role.Button, onClickLabel = label) { showDetails(!expanded) }
                .padding(horizontal = 5.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            EtaMark(EtaIcon.Clock, colors.secondary, Modifier.size(16.dp))
            EtaText(label, Modifier.weight(1f), size = 13, color = colors.secondary)
            EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(13.dp).rotate(if (expanded) 180f else 0f))
        }
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                for ((index, tool) in cards.withIndex()) EtaToolActivity(tool, focused = index == focusedTool)
            }
        }
    }
}

@Composable
internal fun EtaToolActivity(tool: EtaToolCard, focused: Boolean = false) {
    val colors = etaUi
    val color = when (tool.status) {
        EtaToolStatus.Running -> colors.accent
        EtaToolStatus.Done -> colors.success
        EtaToolStatus.Failed -> colors.danger
        else -> colors.secondary
    }
    val output = remember(tool.text) { tool.text?.takeIf(String::isNotBlank)?.let(::formatEtaToolOutput) }
    var expanded by rememberSaveable(tool.name) { mutableStateOf(false) }
    LaunchedEffect(focused) { if (focused) expanded = true }
    val action = if (output == null) Modifier else {
        val label = stringResource(if (expanded) R.string.eta_chat_tool_hide_output else R.string.eta_chat_tool_show_output)
        Modifier.clickable(role = Role.Button, onClickLabel = label) { expanded = !expanded }
    }
    val highlight = if (focused) Modifier.background(colors.accentSoft, RoundedCornerShape(9.dp)) else Modifier
    Column(Modifier.fillMaxWidth().then(highlight)) {
        Row(
            Modifier.fillMaxWidth().then(action).heightIn(min = if (output == null) 28.dp else 48.dp)
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val icon = when (tool.status) {
                EtaToolStatus.Running -> null
                EtaToolStatus.Done -> EtaIcon.Check
                EtaToolStatus.Failed -> EtaIcon.Alert
                EtaToolStatus.Stopped -> EtaIcon.Stop
                EtaToolStatus.PackageMayContinue -> EtaIcon.Clock
            }
            if (icon == null) EtaTypingIndicator() else EtaMark(icon, color, Modifier.size(14.dp))
            val label = if (tool.status == EtaToolStatus.PackageMayContinue) stringResource(tool.status.label()) else stringResource(tool.status.label(), tool.name)
            EtaText(label, Modifier.weight(1f), size = 13, color = if (tool.status == EtaToolStatus.Failed) color else colors.secondary)
            if (output != null) EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(13.dp).rotate(if (expanded) 180f else 0f))
        }
        if (expanded && output != null) {
            SelectionContainer(Modifier.fillMaxWidth().padding(start = 13.dp, end = 2.dp, bottom = 8.dp)) {
                BasicText(output, style = TextStyle(color = colors.text, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = FontFamily.Monospace))
            }
        }
    }
}
