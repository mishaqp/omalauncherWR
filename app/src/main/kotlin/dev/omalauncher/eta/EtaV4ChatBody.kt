// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// Adapted for Omalauncher from https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L141-L225
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt#L380-L556
package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight
import kotlinx.coroutines.launch

@Composable
internal fun EtaAgentChatBody(model: EtaChatModel, modifier: Modifier = Modifier) {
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
    val run = model.telemetry
    val approval = model.localApproval
    val latestJournal = model.latestRunJournal?.takeIf { journal ->
        run != null && visibleMessages.any { it === journal }
    }
    val detachedRun = run?.takeIf { latestJournal == null }
    val runKey = run?.let { "run-${it.began}" }
    val canEditImages = model.canEditAttachments && model.supportsImages
    val waiting = run == null && model.running && model.streamed.isEmpty() && model.cards.none { it.status == EtaToolStatus.Running }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val dragging by state.interactionSource.collectIsDraggedAsState()
    var followBottom by remember { mutableStateOf(true) }
    var searchHighlight by remember { mutableStateOf<Pair<Int, EtaHistoryHit>?>(null) }
    LaunchedEffect(dragging, state.canScrollForward) {
        if (dragging) searchHighlight = null
        if (dragging || !state.canScrollForward) followBottom = if (searchHighlight == null) !state.canScrollForward else false
    }
    val trailing = visibleMessages.lastOrNull()?.takeIf { it.role == "assistant" && detachedRun?.outcome == EtaRunOutcome.Completed }
    val preceding = if (trailing == null) visibleMessages else visibleMessages.dropLast(1)
    val latestImageRow = preceding.lastOrNull { it.role == "user" && it.imageAttachmentNames.isNotEmpty() }
    val conversationId = model.activeConversationId
    val count = visibleMessages.size + (if (run == null) model.cards.size else if (detachedRun != null) 1 else 0) +
        (if (waiting) 1 else 0) + (if (model.streamed.isEmpty()) 0 else 1) +
        (if (approval == null) 0 else 1)
    LaunchedEffect(count, model.streamed.length) {
        if (count > 0 && followBottom && !dragging && model.historyJump == null) state.scrollToItem(count)
    }
    LaunchedEffect(model.revealLatest) {
        if (model.revealLatest > 0 && model.historyJump == null) {
            searchHighlight = null
            followBottom = true
            if (count > 0) state.scrollToItem(count)
        }
    }
    LaunchedEffect(model.historyJump, model.loading) {
        val hit = model.historyJump ?: return@LaunchedEffect
        if (model.loading) return@LaunchedEffect
        val index = etaHistoryMessageIndex(hit, visibleMessages)
        if (index != null) {
            followBottom = false
            searchHighlight = index to hit
            state.scrollToItem(if (index >= preceding.size && trailing != null) count - 1 else index)
        }
        model.clearHistoryJump(hit)
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val gutter = if (maxWidth < 360.dp) 12.dp else 16.dp
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(start = gutter, end = gutter, top = 14.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(15.dp),
        ) {
            itemsIndexed(preceding, key = { index, message ->
                if (message === latestJournal && runKey != null) runKey else "message-$index"
            }) { index, message ->
                val found = searchHighlight?.takeIf { it.first == index }?.second
                if (run != null && message === latestJournal && found == null) {
                    EtaTimelineRun(run, message.journal, onExpand = { followBottom = false })
                } else if (message.role == "activity") {
                    EtaActivityJournal(message.journal, focusedTool = found?.toolIndex, onExpand = { followBottom = false })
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
                    val mark = if (found != null) Modifier.background(colors.accentSoft, RoundedCornerShape(9.dp)) else Modifier
                    Column(Modifier.fillMaxWidth().then(mark)) {
                        EtaTimelineMessage(message, images,
                            onReattach = (model::reattachImage).takeIf { canEditImages },
                            onCrop = (model::addImageCrop).takeIf { canEditImages },
                            onMark = (model::addImageMarkup).takeIf { canEditImages })
                        message.turnPlan?.let {
                            EtaTurnPlanCard(it, onExpand = { followBottom = false }, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
            }
            if (detachedRun != null) {
                item(key = runKey) {
                    EtaTimelineRun(detachedRun, model.cards, waitingForUser = approval != null, onExpand = { followBottom = false })
                }
            } else if (run == null) {
                items(model.cards) { EtaToolActivity(it) }
            }
            if (waiting) {
                item {
                    Row(
                        Modifier.padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        EtaTypingIndicator()
                        EtaText(stringResource(R.string.eta_chat_running), size = 13, color = colors.secondary)
                    }
                }
            }
            if (model.streamed.isNotEmpty()) item { EtaTimelineMessage(EtaMessage("assistant", model.streamed)) }
            if (approval != null) item(key = "approval-${approval.id}") {
                if (approval.question != null) {
                    EtaQuestionCard(approval, onAnswer = { model.answerLocalQuestion(approval.id, it) })
                } else {
                    EtaPermissionCard(approval.detail) { allow ->
                        if (model.localApproval?.id == approval.id) model.answerLocalApproval(allow)
                    }
                }
            }
            trailing?.let { message -> item {
                val mark = if (searchHighlight?.first == visibleMessages.lastIndex) {
                    Modifier.background(colors.accentSoft, RoundedCornerShape(9.dp))
                } else Modifier
                Column(Modifier.fillMaxWidth().then(mark)) { EtaTimelineMessage(message) }
            } }
            item(key = "chat-bottom") { Spacer(Modifier.height(1.dp)) }
        }
        if (!followBottom && !dragging && state.canScrollForward) {
            EtaPill(
                stringResource(R.string.eta_chat_latest), primary = true,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = gutter, bottom = 7.dp),
            ) {
                followBottom = true
                scope.launch { state.scrollToItem(count) }
            }
        }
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
internal fun EtaEmptyChat(model: EtaChatModel, target: String?, modifier: Modifier = Modifier) {
    val colors = etaUi
    if (model.saving || model.importingAttachment || model.draft.isNotBlank() || model.attachments.isNotEmpty()) return
    val suggestions = if (target == null) listOf(
        R.string.eta_chat_prompt_owl to EtaIcon.Plus,
        R.string.eta_chat_prompt_arch_status to EtaIcon.Check,
        R.string.eta_chat_prompt_linux_apps to EtaIcon.Search,
    ) else listOf(R.string.eta_chat_prompt_widget_review to EtaIcon.Search)
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        EtaText(stringResource(R.string.eta_chat_suggestions), Modifier.padding(vertical = 5.dp).semantics { heading() },
            size = 13, color = colors.secondary)
        for ((id, icon) in suggestions) {
            val prompt = stringResource(id)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button) { model.draft = prompt }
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

@Composable
private fun EtaTimelineMessage(
    message: EtaMessage, images: List<EtaAttachment.Image> = emptyList(), onReattach: ((EtaAttachment.Image) -> Unit)? = null,
    onCrop: ((EtaAttachment.Image, EtaImageRegion) -> Int?)? = null,
    onMark: ((EtaAttachment.Image, List<EtaImageStroke>) -> Int?)? = null,
) {
    val colors = etaUi
    if (message.role == "user") {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            val shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 5.dp)
            Column(
                Modifier.widthIn(max = minOf(maxWidth * .86f, 520.dp)).background(colors.bubble, shape)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (message.attachmentNames.isNotEmpty()) {
                    EtaSentAttachments(message.attachmentNames, images, message.imageAttachmentNames, onReattach, onCrop, onMark)
                }
                if (message.text.isNotBlank()) SelectionContainer { EtaText(message.text, size = 16, color = colors.text) }
            }
        }
    } else {
        EtaMarkdown(message.text, Modifier.fillMaxWidth())
    }
}

@Composable
private fun EtaTimelineRun(
    run: EtaRunTelemetry, cards: List<EtaToolCard>, waitingForUser: Boolean = false, onExpand: () -> Unit,
) {
    EtaRunDetails(run, cards = cards, waitingForUser = waitingForUser, onExpand = onExpand) {
        for (tool in cards) EtaToolActivity(tool)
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
private fun EtaToolActivity(tool: EtaToolCard, focused: Boolean = false) {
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
