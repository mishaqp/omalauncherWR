// Copyright © 2026 Mangi-11 and contributors. SPDX-License-Identifier: GPL-3.0-only
// Adapted for Omalauncher from https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/AgentChatBody.kt#L141-L225
// https://github.com/Mangi-11/Eta/blob/26e98351cefaf1151b7cca649b2b04f0c860ec27/app/src/main/kotlin/io/github/mangi/eta/ui/components/chat/ChatMessageItem.kt#L380-L556
package dev.omalauncher.eta

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import kotlinx.coroutines.delay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.platform.testTag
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.R
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.ui.home.BarBindings
import dev.omalauncher.ui.home.missingBarRefs
import dev.omalauncher.ui.home.PromptBarSample
import dev.omalauncher.ui.home.PromptBarSettings
import dev.omalauncher.ui.home.PromptBarStyle
import dev.omalauncher.ui.settings.BarAppPicker
import dev.omalauncher.ui.settings.BarImagePicker
import dev.omalauncher.ui.settings.loadedBarImages
import dev.omalauncher.ui.BelowAnchorStart
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.widgets.lang.sha256Hex
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
internal fun EtaAgentChatBody(
    model: EtaChatModel, onReviewRecovery: (() -> Unit)?, onSelectConversation: (String) -> Unit, modifier: Modifier = Modifier,
) {
    val colors = etaUi
    val visibleIndices = remember(model.messages) {
        model.messages.indices.filter { index ->
            val row = model.messages[index]
            when (row.role) {
                "user" -> row.text.isNotBlank() || row.attachmentNames.isNotEmpty()
                "assistant" -> row.text.isNotBlank()
                "activity" -> row.journal.isNotEmpty()
                else -> false
            }
        }
    }
    val visibleMessages = remember(model.messages) { visibleIndices.map { model.messages[it] } }
    val evidence = etaAnswerEvidence(model, visibleMessages)
    val rows = remember(visibleMessages) { etaTimelineRows(visibleMessages) }
    val positionIndices = remember(rows, visibleIndices) { rows.map { visibleIndices[it.messageIndex] } }
    val activeRequest = remember(visibleMessages) { visibleMessages.indexOfLast { it.role == "user" && !it.liveClarification } }
    val owner = remember(model, model.config, model.consoleAgent, model.profileMissing) { EtaTasks.owner(model) }
    val archive = remember(EtaTasks.records, owner, model.sessionId, model.historyTarget) {
        EtaTasks.records.filter { it.owner == owner && it.sessionId == model.sessionId && it.target == model.historyTarget }
            .associateBy { it.turn }
    }
    val run = model.telemetry
    val approval = model.localApproval
    val questionForm = model.questionForm
    val pendingRequest = activeRequest.takeIf { model.running || approval != null || onReviewRecovery != null }
    val reportRows = remember(rows, visibleMessages, pendingRequest) { etaAnswerReportRows(rows, visibleMessages, pendingRequest) }
    val relocatedRequests = remember(reportRows) { reportRows.values.mapTo(HashSet()) { it.messageIndex } }
    val canEditImages = model.canEditAttachments && model.canAttachImages
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val dragging by state.interactionSource.collectIsDraggedAsState()
    val viewport = remember(model) { EtaChatViewportEvents(model.revealLatest) }
    var followBottom by rememberSaveable(model.sessionId) { mutableStateOf(model.readingPosition == null) }
    EtaSharedPosition(model, state, positionIndices, active = true) { followBottom = it }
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
    val latestImageRow = remember(visibleMessages) {
        visibleMessages.lastOrNull { it.role == "user" && it.imageAttachmentNames.isNotEmpty() }
    }
    val conversationId = model.activeConversationId
    val chatFiles = etaChatFiles(model)
    var reading by remember(model.sessionId, model.historyTarget) { mutableStateOf<EtaArtifact?>(null) }
    reading?.let { file -> EtaChatArtifact(model.artifactLibrary, file) { reading = null } }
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
    val hasStream by remember(model) { derivedStateOf { model.streamed.isNotEmpty() } }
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
        val gutter = if (maxWidth < 360.dp) 12.dp else 14.dp
        val header = if (maxHeight >= etaChatHeaderHeight) etaChatHeaderHeight else 0.dp
        LazyColumn(
            Modifier.fillMaxSize(), state = state,
            contentPadding = PaddingValues(start = gutter, end = gutter, top = header + 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(rows, key = { "message-${it.messageIndex}" }, contentType = { visibleMessages[it.messageIndex].role }) { row ->
                val index = row.messageIndex
                val message = visibleMessages[index]
                val detailsRow = reportRows[index] ?: row.takeUnless { index in relocatedRequests }
                val journals = detailsRow?.journalIndices.orEmpty()
                val found = searchHighlight?.takeIf { it.first == index || it.first in journals }
                val archivedCards = remember(journals, visibleMessages) { journals.flatMap { visibleMessages[it].journal } }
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
                    val active = latest && model.running
                    val fileTurn = detailsRow?.messageIndex?.let { visibleMessages[it].artifactTurnId }
                    val record = archive[fileTurn]
                    val outcome = plan?.outcome ?: requestRun?.outcome ?: record?.outcome
                    val status = when {
                        active && model.taskQueued -> stringResource(R.string.eta_tasks_queued)
                        active -> {
                            val status = etaLiveWorkStatus(plan, requestRun, cards, model.etaWaitingForInput(),
                                hasStream, model.consoleAgent, model.apiControl?.phase)
                            if (status is EtaLiveWorkStatus.Step && plan != null) plan.heading() else status.text()
                        }
                        else -> {
                            val result = outcome ?: EtaRunOutcome.Paused.takeIf { showPending }
                            val label = etaTurnStatusResource(result)?.let { stringResource(it) }
                                ?: etaTurnStatusText(plan, requestRun, cards, false)
                            val done = etaInterruptedActions(result, cards)
                            if (done == 0 && plan == null) label else listOfNotNull(
                                label,
                                if (done > 0) pluralStringResource(R.plurals.eta_steps_done, done, done) else null,
                                plan?.heading(),
                            ).joinToString(" · ")
                        }
                    }
                    val hasDetails = plan != null || cards.isNotEmpty() || review != null || requestRun != null
                    var expanded by rememberSaveable(active) { mutableStateOf(false) }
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
                    var rowLayout by remember { mutableStateOf<LayoutCoordinates?>(null) }
                    val anchor = if (message.role == "assistant") Modifier.onPlaced { rowLayout = it } else Modifier
                    Column(Modifier.fillMaxWidth().then(mark).then(anchor).animateItem(
                        fadeInSpec = tween(130), placementSpec = null, fadeOutSpec = null)) {
                        @Composable
                        fun Message() {
                            EtaTimelineMessage(message, images, promptBar = model.runtime.promptBar,
                                barScope = "$owner/${model.sessionId}/${model.historyTarget}/$fileTurn/${visibleIndices[index]}",
                                apps = model.runtime.androidApps.apps, files = chatFiles[message.artifactTurnId].orEmpty(),
                                evidence = evidence[index].orEmpty().takeIf { message.role == "assistant" },
                                onHeading = { heading ->
                                    val parent = rowLayout
                                    val target = rows.indexOf(row)
                                    if (target >= 0 && parent?.isAttached == true && heading.isAttached) {
                                        val offset = parent.localPositionOf(heading, Offset.Zero).y.roundToInt().coerceAtLeast(0)
                                        followBottom = false
                                        searchHighlight = null
                                        quoteHighlight = null
                                        scope.launch { state.scrollToItem(target, offset) }
                                    }
                                },
                                userMenu = if (message.role == "user" && model.branchRevision != null &&
                                    model.configured && model.canChooseOptions && !model.profileMissing &&
                                    !model.hasInterruptedRun && !model.readFailed) ({
                                    EtaAnswerActions(visibleMessages, index, model, null, null, onSelectConversation)
                                }) else null,
                                onRead = { reading = it },
                                onReattach = (model::reattachImage).takeIf { canEditImages },
                                onCrop = (model::addImageCrop).takeIf { canEditImages },
                                onMark = (model::addImageMarkup).takeIf { canEditImages },
                                onQuote = quoteMessage, onJumpToQuote = jumpToQuote)
                        }
                        val before = message.role == "assistant"
                        if (!before) Message()
                        val metricsOnly = before && plan == null && cards.isEmpty() && review == null && status == null
                        val separateMetrics = requestRun != null && (cards.isNotEmpty() || plan != null || review != null)
                        var showMetrics by rememberSaveable(expanded, active) { mutableStateOf(false) }
                        if (!hasDetails && !active && status != null && record != null) {
                            val elapsed = record.duration.takeIf { it > 0 }?.let { etaElapsedLabel(it) }
                            EtaText(listOfNotNull(status, elapsed).joinToString(" · "), Modifier.padding(vertical = 6.dp),
                                size = 14, color = if (outcome == EtaRunOutcome.Failed) colors.danger else colors.secondary)
                        }
                        if (hasDetails && !metricsOnly) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                EtaStepHeader(cards, status, requestRun, record, !active && outcome == EtaRunOutcome.Failed,
                                    expanded, toggle, Modifier.weight(1f))
                                if (separateMetrics && expanded) {
                                    EtaAnswerButton(EtaIcon.Clock, stringResource(R.string.eta_chat_completed_details),
                                        "eta_step_metrics") { showMetrics = !showMetrics }
                                }
                            }
                        }
                        if (hasDetails || record?.proof != null) {
                            Column(Modifier.fillMaxWidth().animateContentSize(tween(160))) {
                                if (!expanded && active && plan != null && !model.taskQueued) EtaPlanPreview(plan, toggle)
                                if (!active) record?.proof?.let { proof ->
                                    EtaText(proof.summary(LocalContext.current), Modifier.padding(start = 4.dp, bottom = 8.dp),
                                        size = 12, color = if (proof.needsReview) colors.danger else colors.secondary)
                                }
                                if (expanded) {
                                    val shape = RoundedCornerShape(14.dp)
                                    Column(Modifier.fillMaxWidth().clip(shape).background(colors.surface)
                                        .border(.5.dp, colors.outline.copy(alpha = .65f), shape)
                                        .padding(horizontal = 11.dp, vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        if (requestRun != null && (!separateMetrics || showMetrics)) {
                                            Box(Modifier.padding(vertical = 7.dp)) { EtaRunMetrics(requestRun) }
                                        }
                                        plan?.let { EtaTurnPlanSteps(it) }
                                        EtaActivityPanel(cards, focusedTool, flat = true, model = model,
                                            requestId = detailsRow?.messageIndex?.let { visibleMessages.getOrNull(it)?.requestId })
                                        if (review != null) {
                                            val detail = model.lastStep?.let { step ->
                                                val label = if (step.completed) R.string.eta_console_checkpoint_completed else R.string.eta_console_checkpoint_pending
                                                stringResource(label, etaCheckpointLabel(step.label))
                                            }
                                            EtaActionRow(stringResource(R.string.eta_recovery_review), EtaIcon.Search, detail = detail, onClick = review)
                                        }
                                    }
                                    if (before) Spacer(Modifier.height(12.dp))
                                }
                            }
                        }
                        if (before) {
                            Message()
                            EtaAnswerActions(visibleMessages, index, model, record,
                                if (metricsOnly && hasDetails) toggle else null, onSelectConversation)
                        }
                        for (file in chatFiles[fileTurn].orEmpty().filter { it.slot == null }) {
                            val item = file.artifact
                            EtaActionRow(item.name, EtaIcon.File, detail = stringResource(R.string.eta_file_read_only)) {
                                reading = item
                            }
                        }
                    }
                }
            }
            model.recoveredReply?.let { text ->
                item(key = "recovered") {
                    val context = LocalContext.current
                    val copy = stringResource(R.string.files_copy)
                    EtaText(stringResource(R.string.eta_recovered_reply), Modifier.testTag("eta_recovered_reply"),
                        size = 13, color = etaUi.secondary)
                    EtaTimelineMessage(EtaMessage("assistant", text))
                    EtaAnswerButton(EtaIcon.Copy, copy, "eta_copy_recovered") {
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(copy, text))
                    }
                }
            }
            if (hasStream) item(key = "live") {
                EtaTimelineMessage(EtaMessage("assistant", model.streamed))
            }
            if (approval != null) item(key = "approval-${approval.id}") {
                if (approval.question != null) {
                    EtaQuestionCard(approval, questionForm, model.credentials) { model.answerLocalQuestion(approval, it) }
                } else {
                    EtaPermissionCard(approval.detail) { allow -> model.answerLocalApproval(approval, allow) }
                }
            }
            item(key = "chat-bottom") { Spacer(Modifier.height(1.dp)) }
        }
        AnimatedVisibility(
            visible = !followBottom && !dragging && state.canScrollForward,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp),
            enter = fadeIn(tween(110)), exit = fadeOut(tween(90)),
        ) {
            val latest = stringResource(R.string.eta_chat_latest)
            Box(
                Modifier.size(44.dp).testTag("eta_chat_latest")
                    .clip(CircleShape).background(colors.raised).border(.5.dp, colors.outline, CircleShape)
                    .semantics { contentDescription = latest }
                    .clickable(role = Role.Button) {
                        searchHighlight = null
                        quoteHighlight = null
                        model.readingPosition = null
                        followBottom = true
                    },
                contentAlignment = Alignment.Center,
            ) { EtaMark(EtaIcon.Chevron, colors.text, Modifier.size(21.dp)) }
        }
    }
}

@Composable
private fun EtaAnswerActions(
    history: List<EtaMessage>, index: Int, model: EtaChatModel, record: EtaTaskRecord?, metrics: (() -> Unit)?,
    onSelectConversation: (String) -> Unit,
) {
    val message = history[index]
    val user = message.role == "user"
    val text = message.text.ifBlank { message.attachmentNames.joinToString() }
    val canChoose = model.canChooseOptions && !model.profileMissing && !model.hasInterruptedRun && !model.readFailed
    var action by remember(model.sessionId, index, text) { mutableStateOf<EtaAnswerAction?>(null) }
    action?.let { EtaAnswerSheet(it, model, history, index, onSelectConversation) { action = null } }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var copied by remember(text) { mutableStateOf(false) }
    var redrafting by remember(record) { mutableStateOf(false) }
    var changed by remember(record) { mutableStateOf(false) }
    if (copied) LaunchedEffect(Unit) { delay(1200); copied = false }
    Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        val copy = stringResource(R.string.files_copy)
        fun copyText() {
            context.getSystemService(ClipboardManager::class.java)?.let { clipboard ->
                clipboard.setPrimaryClip(ClipData.newPlainText(copy, text))
                copied = true
            }
        }
        if (!user) EtaAnswerButton(if (copied) EtaIcon.Check else EtaIcon.Copy, copy, "eta_answer_copy", ::copyText)
        val repeat = record?.takeIf { it.repeatable && it.outcome == EtaRunOutcome.Completed &&
            model.canChooseOptions && !model.hasInterruptedRun && !redrafting }
        if (canChoose || repeat != null || metrics != null) {
            var menu by remember(record, text) { mutableStateOf(false) }
            Box {
                EtaAnswerButton(if (user && copied) EtaIcon.Check else EtaIcon.More, stringResource(R.string.eta_chat_more),
                    if (user) "eta_user_more" else "eta_answer_more") { menu = true }
                if (menu) Popup(BelowAnchorStart, onDismissRequest = { menu = false },
                    properties = PopupProperties(focusable = true)) {
                    val shape = RoundedCornerShape(18.dp)
                    Column(Modifier.padding(horizontal = 8.dp).width(232.dp).heightIn(max = 186.dp).clip(shape).background(etaUi.raised)
                        .border(.5.dp, etaUi.outline, shape).verticalScroll(rememberScrollState()).padding(5.dp)) {
                        if (canChoose && model.branchRevision != null && model.configured) {
                            if (message.canEditPrompt()) EtaChatMoreRow(R.string.eta_edit77_prompt, EtaIcon.NewChat,
                                tag = "eta_user_edit") {
                                menu = false
                                action = EtaAnswerAction.EditPrompt
                            }
                            EtaChatMoreRow(R.string.eta_source_branch, EtaIcon.MessagePlus,
                                tag = if (user) "eta_user_branch" else "eta_answer_branch") {
                                menu = false
                                action = EtaAnswerAction.Branch
                            }
                        }
                        if (user) EtaChatMoreRow(R.string.files_copy, EtaIcon.Copy, tag = "eta_user_copy") {
                            menu = false
                            copyText()
                        } else if (canChoose) EtaChatMoreRow(R.string.eta_project_memory, EtaIcon.Star, tag = "eta_answer_memory") {
                            menu = false
                            action = EtaAnswerAction.Memory
                        }
                        if (repeat != null) EtaChatMoreRow(R.string.eta_tasks_redraft, EtaIcon.Retry,
                            tag = "eta_answer_redraft") {
                            menu = false
                            if (!redrafting) scope.launch {
                                redrafting = true
                                val fresh = EtaTasks.redraft(context, model.runtime, repeat)
                                redrafting = false
                                changed = fresh == null
                                if (fresh != null) EtaTasks.fullscreen(context, fresh)
                            }
                        }
                        if (metrics != null) EtaChatMoreRow(R.string.eta_chat_completed_details, EtaIcon.Clock,
                            tag = "eta_answer_metrics") {
                            menu = false
                            metrics()
                        }
                    }
                }
            }
        }
        if (changed) EtaText(stringResource(R.string.eta_chat_history_changed), color = etaUi.danger, size = 12)
    }
}

@Composable
private fun EtaAnswerButton(icon: EtaIcon, label: String, tag: String, action: () -> Unit) {
    Box(Modifier.size(40.dp).testTag(tag).clip(CircleShape).semantics { contentDescription = label }
        .clickable(role = Role.Button, onClick = action), contentAlignment = Alignment.Center) {
        EtaMark(icon, etaUi.secondary, Modifier.size(17.dp))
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
private fun EtaPlanPreview(plan: EtaTurnPlan, onClick: () -> Unit) {
    val rows = remember(plan) { plan.previewIndices() }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(etaUi.surface)
        .testTag("eta_turn_plan_preview").clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 13.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (index in rows) {
            val step = plan.steps[index]
            val current = step.status == EtaPlanStatus.Active
            val color = if (current) etaUi.text else etaUi.secondary
            val label = stringResource(plan.stepLabel(step.status))
            Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.widthIn(min = 24.dp).heightIn(min = 24.dp).semantics { contentDescription = label }
                    .background(if (current) etaUi.accentSoft else etaUi.surface, CircleShape),
                    contentAlignment = Alignment.Center) {
                    if (step.status == EtaPlanStatus.Done) EtaMark(EtaIcon.Check, color, Modifier.size(17.dp))
                    else EtaText((index + 1).toString(), size = 12, color = color, strong = current)
                }
                EtaText(step.text, Modifier.weight(1f), size = 13, color = color, maxLines = 2, strong = current)
            }
        }
    }
}

@Composable
private fun EtaStepHeader(
    cards: List<EtaToolCard>, status: String?, run: EtaRunTelemetry?, record: EtaTaskRecord?, failed: Boolean, expanded: Boolean, toggle: () -> Unit,
    modifier: Modifier,
) {
    val count = cards.size
    val error = failed || cards.any { it.status == EtaToolStatus.Failed }
    val complete = cards.all { it.status == EtaToolStatus.Done }
    val title = when {
        status != null -> status
        count > 0 && complete -> pluralStringResource(R.plurals.eta_steps_done, count, count)
        count > 0 -> stringResource(R.string.eta_activity_calls, count)
        else -> stringResource(R.string.eta_chat_completed_details)
    }
    val rotation by animateFloatAsState(if (expanded) 0f else -90f, tween(145), label = "steps")
    Row(
        modifier.heightIn(min = 45.dp).clip(RoundedCornerShape(10.dp)).testTag("eta_step_group")
            .semantics { if (expanded) collapse { toggle(); true } else expand { toggle(); true } }
            .clickable(role = Role.Button, onClickLabel = title, onClick = toggle),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EtaMark(EtaIcon.Chevron, etaUi.secondary, Modifier.size(16.dp).rotate(rotation))
        if (error) EtaMark(EtaIcon.Alert, etaUi.danger, Modifier.size(15.dp))
        EtaText(title, Modifier.weight(1f, fill = false), size = 14, color = etaUi.secondary, maxLines = 2)
        if (run != null || record != null && record.duration > 0L) {
            EtaText("·", size = 13, color = etaUi.secondary)
            if (run != null && run.ended == null) EtaRunClock(run)
            else {
                val duration = run?.ended?.let { it - run.began } ?: record?.duration ?: 0L
                EtaText(etaElapsedLabel(duration), size = 13, color = etaUi.secondary, maxLines = 1)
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
internal fun EtaPromptChoices(model: EtaChatModel, target: String?, modifier: Modifier = Modifier, onPick: () -> Unit) {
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

private val owlAnswerText = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, letterSpacing = 0.04.sp)

@Composable
private fun EtaTimelineMessage(
    message: EtaMessage, images: List<EtaAttachment.Image> = emptyList(),
    promptBar: PromptBarSettings? = null, apps: List<AndroidApp> = emptyList(), barScope: String = "",
    onReattach: ((EtaAttachment.Image) -> Unit)? = null,
    onCrop: ((EtaAttachment.Image, EtaImageRegion) -> Int?)? = null,
    onMark: ((EtaAttachment.Image, List<EtaImageStroke>) -> Int?)? = null,
    onQuote: (() -> Unit)? = null,
    onJumpToQuote: (() -> Unit)? = null,
    files: List<EtaChatFile> = emptyList(),
    onRead: ((EtaArtifact) -> Unit)? = null,
    compactSize: Int? = null,
    evidence: List<EtaAnswerSource>? = null,
    userMenu: (@Composable () -> Unit)? = null,
    onHeading: ((LayoutCoordinates) -> Unit)? = null,
) {
    val colors = etaUi
    val quoteGesture = if (onQuote == null) Modifier else Modifier.etaQuoteGestures(message, onQuote)
    if (message.planRevision && message.liveClarification && message.role == "user") {
        var open by rememberSaveable { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().animateContentSize(tween(150))) {
            val tap = if (compactSize == null) Modifier.clickable(role = Role.Button) { open = !open } else Modifier
            Row(verticalAlignment = Alignment.CenterVertically) {
                userMenu?.invoke()
                Row(Modifier.clip(EtaShapes.row).then(tap).heightIn(min = 40.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    EtaMark(EtaIcon.NewChat, colors.secondary, Modifier.size(15.dp))
                    EtaText(stringResource(R.string.eta_control_revised), size = 13, color = colors.secondary)
                    if (compactSize == null) EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(13.dp).rotate(if (open) 180f else 0f))
                }
            }
            if (open) SelectionContainer { EtaText(message.text, quoteGesture.padding(8.dp), size = 14) }
        }
        return
    }
    if (message.role == "user") {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            val shape = RoundedCornerShape(if (compactSize == null) 17.dp else 14.dp)
            val bubbleWidth = minOf(maxWidth * (if (compactSize == null) .80f else .93f), 520.dp)
            Row(verticalAlignment = Alignment.Bottom) {
                userMenu?.invoke()
                Column(
                    Modifier.widthIn(max = bubbleWidth).then(quoteGesture).background(colors.bubble, shape)
                        .padding(horizontal = if (compactSize == null) 14.dp else 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    message.quote?.let { EtaQuoteExcerpt(it, onJump = onJumpToQuote) }
                    if (message.text.isNotBlank()) SelectionContainer {
                        val size = compactSize ?: 15
                        BasicText(message.text, style = TextStyle(fontSize = size.sp, lineHeight = (size + 5).sp, color = colors.text))
                    }
                    if (message.attachmentNames.isNotEmpty()) {
                        EtaSentAttachments(message.attachmentNames, images, message.imageAttachmentNames, onReattach, onCrop, onMark,
                            files, onRead)
                    }
                }
            }
        }
    } else {
        EtaMarkdown(message.text, quoteGesture.fillMaxWidth(), evidence = evidence, onHeading = onHeading,
            renderBar = if (promptBar == null) null else { block -> EtaBarProposal(block, promptBar, apps, barScope) },
            bodyStyle = if (compactSize == null) owlAnswerText else owlAnswerText.copy(fontSize = compactSize.sp, lineHeight = (compactSize + 6).sp))
    }
}

@Composable
private fun EtaBarTemplate.choiceLabel(ref: String): String {
    val name = aliases[ref] ?: if (ref.startsWith("app:")) ref.removePrefix("app:") else ref.removePrefix("image:").take(8)
    val uses = mutableListOf(name)
    if (ref == "image:${design.image}") uses.add(stringResource(R.string.bar_image))
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val start = stringResource(if (rtl) R.string.editor_key_right else R.string.editor_key_left)
    val end = stringResource(if (rtl) R.string.editor_key_left else R.string.editor_key_right)
    for ((side, buttons) in listOf(start to design.left, end to design.right)) {
        for ((index, button) in buttons.withIndex()) {
            val fields = mutableListOf<String>()
            if (button.icon == ref) fields.add(stringResource(R.string.bar_icon))
            if (button.tap == ref) fields.add(stringResource(R.string.bar_tap))
            if (button.hold == ref) fields.add(stringResource(R.string.bar_hold))
            if (fields.isNotEmpty()) uses.add("$side ${index + 1} · ${fields.joinToString("/")}")
        }
    }
    return uses.joinToString(" · ")
}

private class EtaBarSelection {
    var choices by mutableStateOf(emptyMap<String, String>())
    var picking by mutableStateOf<String?>(null)
    var details by mutableStateOf(false)
}

private fun EtaBarTemplate.selectionSaver(identity: String) = listSaver<EtaBarSelection, String>(
    save = { state ->
        if (state.choices.isEmpty() && state.picking == null && !state.details) emptyList()
        else listOf(identity, state.picking.orEmpty(), state.details.toString()) + refs.map { state.choices[it].orEmpty() }
    },
    restore = { saved ->
        if (saved.size != refs.size + 3 || saved.first() != identity) null else EtaBarSelection().apply {
            picking = saved[1].takeIf(refs::contains)
            details = saved[2].toBoolean()
            choices = refs.zip(saved.drop(3)).filter { it.second.isNotEmpty() }.toMap()
        }
    },
)

@Composable
internal fun EtaBarProposal(
    block: EtaMd.Code, settings: PromptBarSettings, apps: List<AndroidApp> = emptyList(), scope: String = "",
) {
    val template = remember(block.text) { EtaBarTemplate.parse(block.text) }
    if (template == null) {
        EtaText(stringResource(R.string.prompt_bar_invalid), color = etaUi.secondary, size = 13)
        EtaMdCode(block)
        return
    }
    if (!settings.enabled) {
        EtaText(stringResource(R.string.prompt_bar_hidden), color = etaUi.secondary, size = 13)
        return
    }
    val identity = remember(scope, block.text) { sha256Hex("$scope\u0000${block.text}".toByteArray()) }
    val selection = rememberSaveable(identity, saver = template.selectionSaver(identity)) { EtaBarSelection() }
    val choices = selection.choices
    val details = selection.details
    val design = remember(template, choices) { template.bind(choices) }
    val style = remember(design) { PromptBarStyle.fromDesign(design) }
    val refs = remember(design) { design.refs() }
    val loaded = loadedBarImages(refs, settings)
    val pending = template.pending(choices, missingBarRefs(design, apps, loaded))
    if (style != null) {
        PromptBarSample(style)
        BarBindings(design)
    } else {
        EtaText(stringResource(R.string.prompt_bar_invalid), color = etaUi.danger, size = 13)
    }
    if (pending.isNotEmpty()) {
        EtaText(stringResource(R.string.eta_bar79_local), color = etaUi.secondary, size = 13)
    }
    for ((index, ref) in template.refs.withIndex()) {
        if (ref !in pending && !details && style != null) continue
        val title = if (ref.startsWith("app:")) R.string.eta_bar79_pick_app else R.string.eta_bar79_pick_image
        EtaPill(stringResource(title, template.choiceLabel(ref)),
            modifier = Modifier.fillMaxWidth().testTag("eta_bar_pick_$index")) { selection.picking = ref }
    }
    selection.picking?.let { ref ->
        key(identity, ref) {
            fun choose(value: String) {
                selection.choices = choices + (ref to value)
                selection.picking = null
            }
            if (ref.startsWith("app:")) {
                BarAppPicker(apps.toList(), { choose("app:${it.key}") }, { selection.picking = null })
            } else {
                BarImagePicker(settings, { choose("image:$it") }, { selection.picking = null }, refs)
            }
        }
    }
    val ready = style != null && pending.isEmpty()
    val applied = ready && settings.custom?.source == style?.source
    EtaPill(stringResource(if (applied) R.string.prompt_bar_applied else R.string.prompt_bar_apply),
        primary = ready && !applied, enabled = ready && !applied && selection.picking == null, icon = EtaIcon.Check,
        modifier = Modifier.fillMaxWidth().testTag("eta_apply_prompt_bar")) {
        if (settings.enabled && style != null && selection.choices == choices && selection.picking == null &&
            template.pending(choices, missingBarRefs(design, apps, loaded.intersect(settings.images))).isEmpty()) {
            settings.applyStyle(style)
        }
    }
    EtaPill(stringResource(if (details) R.string.eta_result_less else R.string.eta_result_details),
        icon = if (details) EtaIcon.Collapse else EtaIcon.Expand) { selection.details = !details }
    if (details) EtaMdCode(block)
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
                EtaActivityPanel(cards, focusedTool)
            }
        }
    }
}


@Composable
internal fun EtaPanelMessage(message: EtaMessage, roomy: Boolean, active: Boolean, expand: () -> Unit) {
    val compact = remember(message, roomy) {
        val text = message.text.ifBlank { message.attachmentNames.joinToString() }
        val excerpt = text.etaTextPrefix(if (roomy) 1800 else 680)
        EtaMessage(message.role, if (excerpt.length < text.length) "$excerpt…" else excerpt,
            liveClarification = message.liveClarification, planRevision = message.planRevision)
    }
    Box(Modifier.fillMaxWidth().clickable(enabled = active, onClick = expand).padding(horizontal = 7.dp, vertical = 3.dp)) {
        EtaTimelineMessage(compact, compactSize = if (roomy) 14 else 13)
    }
}

internal fun EtaChatModel.etaWaitingForInput() =
    apiControl?.phase?.label() != null || localApproval?.blocking == true || pendingCapture != null || etaWorkspacePending(this)

@Composable
internal fun etaRunningStatus(model: EtaChatModel, plan: EtaTurnPlan?, waiting: Boolean, streaming: Boolean): String =
    if (model.taskQueued) stringResource(R.string.eta_tasks_queued)
    else etaLiveWorkStatus(plan, model.telemetry, model.cards, waiting, streaming, model.consoleAgent, model.apiControl?.phase).text()

@Composable
internal fun EtaProgressDetails(status: String, plan: EtaTurnPlan?, cards: List<EtaToolCard>, run: EtaRunTelemetry?) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 5.dp).clip(RoundedCornerShape(14.dp))
            .background(etaUi.surface).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        EtaText(status, size = 13, strong = true)
        plan?.let { EtaTurnPlanSteps(it) }
        EtaActivityPanel(cards)
        run?.let { EtaRunMetrics(it) }
    }
}

@Composable
internal fun EtaPanelProgress(model: EtaChatModel, plan: EtaTurnPlan?, active: Boolean, expand: () -> Unit) {
    val run = model.telemetry
    val waiting = model.etaWaitingForInput()
    val streaming by remember(model) { derivedStateOf { model.streamed.isNotBlank() } }
    val label = etaRunningStatus(model, plan, waiting, streaming)
    val title = stringResource(R.string.eta_run_details)
    var details by remember(model.sessionId, run?.began) { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val showClock = maxWidth.value >= 176f * LocalDensity.current.fontScale
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(EtaShapes.row).testTag("eta_surface_stage")
            .clickable(enabled = active, role = Role.Button, onClickLabel = title) { details = true }
            .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            EtaText(label, Modifier.weight(1f), size = 13, color = if (waiting) etaUi.text else etaUi.secondary, maxLines = 2)
            if (showClock && run != null) EtaRunClock(run)
            EtaMark(EtaIcon.Chevron, etaUi.secondary, Modifier.size(14.dp))
        }
    }
    if (details && active) EtaMobileSheet(title, { details = false }, secure = true) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(10.dp)) {
            EtaActionRow(stringResource(R.string.eta_surface_expand), EtaIcon.Fullscreen) {
                details = false
                expand()
            }
            EtaProgressDetails(label, plan, model.cards, run)
        }
    }
}
