package dev.omalauncher.eta

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight

@Composable
internal fun EtaChatScreen(
    model: EtaChatModel,
    appearance: EtaChatAppearance,
    onAppearance: (EtaChatAppearance) -> Unit,
    onClose: () -> Unit,
    onCodexLogin: () -> Unit,
    onLiveCapture: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onHistoryHit: (EtaHistoryHit) -> Unit,
    onNewConversation: (EtaChatSeed) -> Unit,
    onWorkshop: (() -> Unit)? = null,
) {
    val colors = etaUi
    val sessionId = model.sessionId
    var paneOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var moreOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var permissionsOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var browsingOpen by remember(sessionId) { mutableStateOf(false) }
    var recallOpen by remember(sessionId) { mutableStateOf(false) }
    val recallRequest = model.recall.request
    var teamOpen by remember(sessionId) { mutableStateOf(false) }
    var skillsOpen by remember(sessionId) { mutableStateOf(false) }
    var peersOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var suggestionsOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var pickerOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var consoleSettingsOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var pendingConsoleOptions by remember { mutableStateOf<EtaConsoleAgent?>(null) }
    var settingsOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var appearanceOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var configuration by remember(sessionId) { mutableStateOf(false) }
    var confirmClear by remember(model, model.activeConversationId) { mutableStateOf(false) }
    var clearTarget by remember(model.historyTarget) { mutableStateOf<String?>(null) }
    LaunchedEffect(model, model.loading, clearTarget) {
        if (clearTarget == null || model.loading) return@LaunchedEffect
        if (sessionId == clearTarget && !model.readFailed && !model.running &&
            (model.activeConversationId == sessionId || model.hasUnsentChat)) confirmClear = true
        clearTarget = null
    }
    var confirmProfileKey by remember(model, model.activeConversationId) { mutableStateOf<String?>(null) }
    val confirmProfile = confirmProfileKey?.let { key -> model.profiles.firstOrNull { it.conversationKey == key } }
    var attachmentOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var focusOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var deskOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var workspaceOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var requestPreviewOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var workPanel by rememberSaveable(sessionId) { mutableStateOf<EtaWorkPanel?>(null) }
    val canNavigate = !model.loading
    val canEditSettings = model.canChooseOptions
    val title = model.conversations.firstOrNull { it.id == sessionId }
        ?.let { etaConversationTitle(it.title, model::captureDisplayName) }
    val visibleNotice = if (model.readFailed) R.string.eta_chat_read_retry else model.notice
        ?.takeUnless { it == R.string.eta_run_interrupted && model.hasInterruptedRun }
        ?.takeUnless { it == R.string.eta_chat_cancelled && model.telemetry?.outcome == EtaRunOutcome.Stopped && model.messages.any { row -> row.role == "user" } }
        ?: R.string.eta_chat_profile_missing.takeIf { model.profileMissing }
    val reviewRecovery: (() -> Unit)? = if (model.hasInterruptedRun && !model.running) {
        { workPanel = EtaWorkPanel.Recovery }
    } else null
    val startScreen = model.activeConversationId == null && model.messages.isEmpty() && !model.running &&
        model.streamed.isEmpty() && model.cards.isEmpty() && model.telemetry == null
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val openModels = {
        model.clearConsoleFavoriteError()
        paneOpen = false
        if (model.consoleAgent == null) pickerOpen = true else consoleSettingsOpen = true
    }
    EtaComposerNavigation(model, onModels = openModels, onSettings = { settingsOpen = true }, onHistory = { paneOpen = true })
    val openAgents = {
        model.clearConsoleFavoriteError()
        paneOpen = false
        consoleSettingsOpen = false
        pickerOpen = true
    }
    val openConfiguration = {
        paneOpen = false
        pickerOpen = false
        configuration = true
    }
    val newChat = { onNewConversation(EtaChatSeed(restoreLegacyDraft = false)) }
    val openAttachments = { attachmentOpen = true }
    val chooseModel: (EtaConfig) -> Unit = { profile ->
        if (canEditSettings) {
            if (model.needsRecipientConfirmation) confirmProfileKey = profile.conversationKey
            else model.selectProfile(profile, onNewConversation)
            pickerOpen = false
        }
    }
    val openWorkspace = {
        pickerOpen = false
        consoleSettingsOpen = false
        workspaceOpen = true
    }
    val openConsoleAgent: (EtaConsoleAgent) -> Unit = { agent ->
        if (canEditSettings) {
            model.newConsoleConversation(agent) { seed ->
                pendingConsoleOptions = agent
                onNewConversation(seed)
            }
            pickerOpen = false
            if (pendingConsoleOptions == null) consoleSettingsOpen = true
        }
    }
    BackHandler(enabled = paneOpen) { paneOpen = false }
    val overlayOpen = browsingOpen || recallOpen || recallRequest != null || peersOpen || teamOpen || skillsOpen || deskOpen || etaWorkspacePending(model) || paneOpen || moreOpen || permissionsOpen || suggestionsOpen || pickerOpen || consoleSettingsOpen || configuration || confirmClear || confirmProfile != null ||
        attachmentOpen || settingsOpen || appearanceOpen || focusOpen || workspaceOpen || requestPreviewOpen || workPanel != null
    LaunchedEffect(overlayOpen) {
        if (!overlayOpen) return@LaunchedEffect
        focus.clearFocus()
        keyboard?.hide()
    }
    LaunchedEffect(sessionId, model.loading) {
        if (!model.loading) {
            pendingConsoleOptions?.let { consoleSettingsOpen = model.consoleAgent == it }
            pendingConsoleOptions = null
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding()) {
        val viewportDp = maxHeight.value
        val windowDp = maxWidth.value
        val headerPx = with(LocalDensity.current) { etaChatHeaderHeight.roundToPx() }
        var headerFits by remember(headerPx) { mutableStateOf(true) }
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val shift = with(LocalDensity.current) { etaPaneWidth(maxWidth, fontScale).toPx() } * if (rtl) -1 else 1
        val opening = animateFloatAsState(if (paneOpen) 1f else 0f, tween(210), label = "history")
        val chatPlane = Modifier.graphicsLayer { translationX = shift * opening.value }
        val mainSemantics = if (paneOpen || settingsOpen) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize().then(chatPlane).then(mainSemantics)) {
            val chatArea = Modifier.weight(1f).onSizeChanged { headerFits = it.height >= headerPx }
            if (startScreen) {
                if (model.loading) Spacer(chatArea)
                else EtaEmptyChat(model, model.focusTarget, chatArea, onWorkspace = { deskOpen = true }, header = true, select = onSelectConversation)
            } else key(model.historyTarget, sessionId) {
                EtaAgentChatBody(model, reviewRecovery, onSelectConversation, chatArea)
            }
            val scale = LocalDensity.current.fontScale
            val limit = etaChatNoticeLimit(viewportDp, scale)
            val taskSheet = rememberEtaTaskSheet(model)
            val inlineTask = model.running && model.ownsTaskProgress() && etaInlineTaskControls(viewportDp, scale)
            val scroll = key(sessionId, visibleNotice, reviewRecovery != null, model.signingIn) { rememberScrollState() }
            Column(Modifier.fillMaxWidth().heightIn(max = limit.dp).verticalScroll(scroll)) {
                visibleNotice?.let { notice ->
                    val httpStatus = model.httpStatus
                    val text = if (notice == R.string.eta_chat_http_error && httpStatus != null) {
                        stringResource(notice, model.config?.provider?.label.orEmpty(), httpStatus)
                    } else stringResource(notice)
                    val info = notice == R.string.eta_chat_cancelled || notice == R.string.eta_chat_history_changed ||
                        notice == R.string.eta_api_no_progress || notice == R.string.eta_run_interrupted || notice == R.string.eta_chat_draft_saved
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        EtaText(text, size = 13, color = if (info) colors.secondary else colors.danger)
                        if (!info) EtaFailureHelp(model, notice, onAccount = openConfiguration, onAgent = openAgents,
                            onAccess = { if (model.consoleAgent != null) permissionsOpen = true else workPanel = EtaWorkPanel.Access })
                        if (notice == R.string.eta_chat_codex_reconnect_notice) {
                            EtaPill(stringResource(R.string.eta_chat_codex_reconnect), canEditSettings, primary = true, onClick = onCodexLogin)
                        } else if (model.readFailed) {
                            EtaPill(stringResource(R.string.settings_retry), primary = true, onClick = model::retryOpen)
                        } else if (notice == R.string.eta_chat_draft_limit) {
                            EtaPill(stringResource(R.string.eta_chat_draft_save), model.canEditAttachments, onClick = model::saveDraft)
                        }
                    }
                }
                if (reviewRecovery != null) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!overlayOpen) model.offeredRetry?.let { EtaRetryOffer(model, it) }
                        val limitFiles = model.codexLimitFiles
                        if (limitFiles != null && model.archAvailable) {
                            EtaPill(stringResource(R.string.eta_handoff_qwen_draft), enabled = canEditSettings, primary = true) {
                                model.handoffFiles.value = limitFiles
                                workPanel = EtaWorkPanel.LimitHandoff
                            }
                        }
                        if (model.codexNetworkInterrupted) {
                            EtaText(stringResource(R.string.eta_codex_network_interrupted), size = 13, color = colors.secondary)
                        }
                        model.lastStep?.let { step ->
                            val label = if (step.completed) R.string.eta_console_checkpoint_completed else R.string.eta_console_checkpoint_pending
                            EtaText(stringResource(label, step.label), size = 12, color = colors.secondary, maxLines = 2)
                        }
                        EtaPill(stringResource(R.string.eta_console_continue), enabled = !model.loading && !model.saving,
                            primary = limitFiles == null || !model.archAvailable, onClick = reviewRecovery)
                    }
                }
                if (model.signingIn) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        EtaTypingIndicator()
                        EtaText(stringResource(R.string.eta_chat_codex_waiting), Modifier.weight(1f), size = 13, color = colors.secondary)
                        EtaPill(stringResource(R.string.files_cancel), onClick = model::cancel)
                    }
                }
                if (!inlineTask) EtaTaskOverview(model, sheet = taskSheet, onReview = reviewRecovery)
                if (!inlineTask && canNavigate) EtaTaskSwitches(model, compact = true)
                EtaPeerStatus(model)
                EtaHandoffReturn(model, onSelectConversation)
                key(model.historyTarget, sessionId) { EtaWorkspaceResult(model) }
            }
            Box(Modifier.fillMaxWidth()) {
                EtaChatAttachments(model, attachmentOpen, onLiveCapture = onLiveCapture) { attachmentOpen = false }
                key(model.historyTarget, sessionId) {
                    EtaAgentChatInputBar(model, viewportDp, onConfigure = openModels, onPermissions = { permissionsOpen = true },
                        showModel = !headerFits, inlineTask = taskSheet.takeIf { inlineTask },
                        onAttach = openAttachments, onCapture = onLiveCapture, onSettings = { settingsOpen = true })
                }
            }
        }
        val connection = etaHeaderConnection(model.loading, model.archAvailable, model.waitingForNetwork,
            model.telemetry.takeIf { model.running })
        if (headerFits || moreOpen) Box(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxWidth().then(chatPlane).then(mainSemantics).background(colors.background)) {
            EtaTopBarChatHeader(model, title, model.focusName, connection,
                onHistory = { paneOpen = true }, onNew = newChat, onMore = { moreOpen = true },
                onModels = openModels, onSelect = chooseModel, onAgents = openAgents,
                moreMenu = {
                    if (moreOpen) EtaChatMoreMenu(model, canNavigate, startScreen, windowDp,
                        onNew = newChat, onDesk = { deskOpen = true }, onFocus = { focusOpen = true },
                        onDismiss = { moreOpen = false }, onActions = { workPanel = EtaWorkPanel.Actions },
                        onTasks = { workPanel = EtaWorkPanel.Tasks },
                        onSettings = { settingsOpen = true }, onPermissions = { permissionsOpen = true },
                        onWorkspace = openWorkspace, onBrowse = { browsingOpen = true }, onRecall = { recallOpen = true },
                        onTeam = { teamOpen = true }, onSkills = { skillsOpen = true },
                        onPeers = { peersOpen = true }, onRequest = { requestPreviewOpen = true },
                        onSuggestions = { suggestionsOpen = true }, onClose = onClose)
                })
        }
        EtaConversationPanePanel(
            model = model,
            onDelete = { id ->
                paneOpen = false
                if (sessionId == id) confirmClear = true else {
                    clearTarget = id
                    onSelectConversation(id)
                }
            },
            visible = paneOpen,
            conversations = model.conversations,
            selected = sessionId,
            canNavigate = canNavigate,
            canEditSettings = canEditSettings,
            showClear = model.messages.isNotEmpty() || model.hasUnsentChat,
            canClear = canEditSettings && (model.activeConversationId != null || model.hasUnsentChat),
            canPin = model::canPinConversation,
            captureDisplayName = model::captureDisplayName,
            historyStatus = model::historyStatus,
            scopeTarget = model.historyTarget,
            searchHistory = model::searchHistory,
            historicalSearchMessages = model::historicalSearchMessages,
            onSearchHit = { hit -> paneOpen = false; onHistoryHit(hit) },
            onChatActions = { paneOpen = false; workPanel = EtaWorkPanel.Actions },
            onPin = model::setConversationPinned,
            onSelect = { id -> paneOpen = false; onSelectConversation(id) },
            onNew = { paneOpen = false; newChat() },
            onWorkshop = onWorkshop?.let { open -> { paneOpen = false; open() } },
            onAgents = openAgents,
            onTasks = { paneOpen = false; workPanel = EtaWorkPanel.Tasks },
            onAccess = { paneOpen = false; workPanel = EtaWorkPanel.Access },
            onDesk = { paneOpen = false; deskOpen = true },
            onProject = { paneOpen = false; openWorkspace() },
            onSettings = { paneOpen = false; settingsOpen = true },
            onAskClear = {
                paneOpen = false
                confirmClear = true
            },
            onDismiss = { paneOpen = false },
        )
        EtaSettingsScreen(model, settingsOpen,
            onAppearance = { appearanceOpen = true },
            onProviders = openConfiguration, onAgents = openAgents,
            onWorkspace = { deskOpen = true }, onWork = { workPanel = it },
            onOptions = openModels, onPermissions = { permissionsOpen = true },
            onWorkshop = onWorkshop, onClose = { settingsOpen = false })
    }

    if (browsingOpen) EtaBrowsingSheet(model = model, onClose = { browsingOpen = false })
    if (recallOpen || recallRequest != null) EtaRecallSheet(model, recallRequest) { recallOpen = false }
    if (teamOpen) EtaTeamSheet(model) { teamOpen = false }
    if (skillsOpen) EtaSkillsSheet(model, { skillsOpen = false })
    if (peersOpen && model.consoleAgent == null) EtaPeerSheet(model) { peersOpen = false }
    if (permissionsOpen && model.consoleAgent != null) EtaArchAccessSheet(model) { permissionsOpen = false }
    if (suggestionsOpen && canEditSettings) {
        EtaMobileSheet(stringResource(R.string.eta_chat_suggestions), onClose = { suggestionsOpen = false }) {
            EtaEmptyChat(model, model.focusTarget, Modifier.padding(bottom = 12.dp), onPick = { suggestionsOpen = false },
                onWorkspace = { suggestionsOpen = false; deskOpen = true })
        }
    }

    model.pendingCapture?.let { request ->
        val activity = LocalActivity.current
        EtaMobileSheet(stringResource(R.string.eta_chat_live_capture), onClose = { request.complete(null) }) {
            EtaText(stringResource(if (model.localImageAnalysis) R.string.eta_visual_local else R.string.eta_share_frame),
                Modifier.padding(14.dp), size = 15)
            EtaActionRow(stringResource(R.string.eta_chat_live_capture_still), EtaIcon.Frame,
                prominent = true, enabled = activity != null) { request.complete(activity) }
            EtaActionRow(stringResource(R.string.files_cancel), EtaIcon.Close) { request.complete(null) }
        }
    }

    if (focusOpen && canEditSettings && model.canChangeFocus) {
        EtaChatFocusSheet(model.focusChoices(), model.focusTarget, onPick = { model.chooseFocus(it); focusOpen = false },
            onClose = { focusOpen = false })
    }

    if (pickerOpen) {
        EtaModelPickerSheetContent(
            model = model,
            onNew = onNewConversation,
            onSelect = chooseModel,
            onWorkspace = openWorkspace,
            onSelectConsole = openConsoleAgent,
            onAdd = openConfiguration,
            onDismiss = { pickerOpen = false },
        )
    }
    val localAgent = model.consoleAgent
    if (consoleSettingsOpen && localAgent != null) key(sessionId) {
        EtaConsoleSettingsSheet(model, localAgent, onChangeAgent = openAgents, onSelectConsole = openConsoleAgent, onWorkspace = openWorkspace,
            onNew = onNewConversation, onClose = { consoleSettingsOpen = false })
    }
    EtaPersonalShortcut(model.runtime, model, model.tools.desk::local)
    if (deskOpen) EtaWorkspaceSheet(model) { deskOpen = false }
    EtaWorkspaceApproval(model)
    if (workspaceOpen) {
        EtaProjectReviewSheet(model) { workspaceOpen = false }
    }
    if (requestPreviewOpen) {
        EtaRequestPreview(model) { requestPreviewOpen = false }
    }
    workPanel?.let { panel ->
        EtaChatWorkPanels(model, panel, onPanel = { workPanel = it }, onNewConversation = onNewConversation)
    }
    if (appearanceOpen) {
        EtaChatAppearanceSheet(appearance, onAppearance, onBack = { appearanceOpen = false },
            onClose = { appearanceOpen = false })
    }
    if (configuration) {
        EtaProviderDialog(
            model = model,
            onDismiss = { if (!model.saving) configuration = false },
            onSaved = { configuration = false },
            onCodexLogin = {
                configuration = false
                onCodexLogin()
            },
        )
    }
    if (confirmClear || confirmProfile != null) {
        fun dismissConfirmation() {
            confirmClear = false
            confirmProfileKey = null
        }
        Dialog(onDismissRequest = ::dismissConfirmation) {
            val shape = RoundedCornerShape(22.dp)
            Column(
                Modifier.fillMaxWidth().background(colors.raised, shape).border(1.dp, colors.outline.copy(alpha = .68f), shape).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val question = when {
                    confirmProfile != null -> stringResource(R.string.eta_chat_link_legacy, confirmProfile.provider.label, confirmProfile.modelLabel)
                    model.hasUnsentChat -> stringResource(R.string.eta_chat_discard_draft_question)
                    else -> stringResource(R.string.eta_chat_clear_question)
                }
                EtaText(question, Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), size = 17, strong = true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    EtaPill(stringResource(R.string.files_cancel)) { dismissConfirmation() }
                    val action = if (confirmProfile == null) R.string.eta_chat_clear_confirm else R.string.link_confirm
                    EtaPill(stringResource(action), canEditSettings, primary = true) {
                        dismissConfirmation()
                        if (confirmProfile != null) model.selectProfile(confirmProfile, onNewConversation, confirmLegacy = true)
                        else model.clearHistory()
                    }
                }
            }
        }
    }
}

@Composable
private fun EtaChatMoreMenu(
    model: EtaChatModel,
    canNavigate: Boolean,
    startScreen: Boolean,
    windowDp: Float,
    onNew: () -> Unit,
    onDesk: () -> Unit,
    onFocus: () -> Unit,
    onDismiss: () -> Unit,
    onActions: () -> Unit,
    onTasks: () -> Unit,
    onSettings: () -> Unit,
    onPermissions: () -> Unit,
    onWorkspace: () -> Unit,
    onBrowse: () -> Unit,
    onRecall: () -> Unit,
    onTeam: () -> Unit,
    onSkills: () -> Unit,
    onPeers: () -> Unit,
    onRequest: () -> Unit,
    onSuggestions: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = etaUi
    val context = LocalContext.current
    val down = with(LocalDensity.current) { 4.dp.roundToPx() }
    val shape = RoundedCornerShape(20.dp)
    var more by remember(model) { mutableStateOf(!startScreen) }
    Popup(Alignment.TopEnd, IntOffset(0, down), onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Column(
            Modifier.width(etaChatMenuWidth(windowDp, LocalDensity.current.fontScale, more).dp).heightIn(max = 456.dp).clip(shape).background(colors.raised)
                .border(.5.dp, colors.outline.copy(alpha = .64f), shape).verticalScroll(rememberScrollState()).padding(5.dp),
        ) {
            EtaChatMoreRow(R.string.eta_chat_new, EtaIcon.MessagePlus, canNavigate, "eta_action_new") { onDismiss(); onNew() }
            EtaChatMoreRow(R.string.eta_review_project, EtaIcon.File, canNavigate, "eta_project_review") { onDismiss(); onWorkspace() }
            EtaChatMoreRow(R.string.eta_team, EtaIcon.Models, model.canChooseOptions, "eta_team") { onDismiss(); onTeam() }
            EtaChatMoreRow(R.string.eta_skills_title, EtaIcon.Star, model.canChooseOptions, "eta_skills") { onDismiss(); onSkills() }
            if (model.consoleAgent == null && model.config != null) {
                EtaChatMoreRow(R.string.eta_peers, EtaIcon.Models, model.canChooseOptions, "eta_peers") { onDismiss(); onPeers() }
            }
            if (model.archAvailable) EtaChatMoreRow(R.string.eta_start_terminal, EtaIcon.Terminal, tag = "eta_action_terminal") {
                onDismiss()
                model.runtime.terminal(null, "Terminal")
            }
            EtaChatMoreRow(R.string.eta_browser_title, EtaIcon.Globe, tag = "eta_web_tab") { onDismiss(); onBrowse() }
            if (model.config?.conversationKey.etaRecipient() != null) {
                EtaChatMoreRow(R.string.eta_recall, EtaIcon.Clock, model.canChooseOptions && model.quote == null && !model.profileMissing,
                    "eta_recall") { onDismiss(); onRecall() }
            }
            EtaChatMoreRow(R.string.eta_control_browser, EtaIcon.Globe, tag = "eta_action_browser") {
                onDismiss()
                context.etaOpenBrowser()
            }
            if (!more) {
                EtaChatMoreRow(R.string.eta_chat_more, EtaIcon.More, tag = "eta_action_more") { more = true }
                return@Column
            }
            EtaRule()
            EtaChatMoreRow(R.string.eta_chat_actions, EtaIcon.Menu, tag = "eta_options_actions") { onDismiss(); onActions() }
            EtaChatMoreRow(R.string.eta_ws_tasks, EtaIcon.Clock, tag = "eta_options_tasks") { onDismiss(); onTasks() }
            EtaChatMoreRow(R.string.eta_ws_title, EtaIcon.Workspace, tag = "eta_workspace_button") { onDismiss(); onDesk() }
            EtaChatMoreRow(R.string.eta_chat_focus_title, EtaIcon.Frame, model.canChangeFocus) { onDismiss(); onFocus() }
            EtaChatMoreRow(R.string.eta_chat_drawer_settings, EtaIcon.Settings, tag = "eta_options_settings") { onDismiss(); onSettings() }
            if (model.consoleAgent != null) {
                EtaChatMoreRow(R.string.eta_console_permission_title, EtaIcon.Check) { onDismiss(); onPermissions() }
            }
            EtaChatMoreRow(R.string.eta_request_preview, EtaIcon.Info, canNavigate) { onDismiss(); onRequest() }
            if (startScreen && model.canChooseOptions) {
                EtaChatMoreRow(R.string.eta_chat_suggestions, EtaIcon.Search) { onDismiss(); onSuggestions() }
            }
            EtaChatMoreRow(R.string.eta_chat_back, EtaIcon.Close) { onDismiss(); onClose() }
        }
    }
}

@Composable
internal fun EtaChatMoreRow(label: Int, icon: EtaIcon, enabled: Boolean = true, tag: String? = null, onClick: () -> Unit) {
    val colors = etaUi
    val ink = if (enabled) colors.text else colors.secondary
    Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(RoundedCornerShape(14.dp))
        .then(if (tag == null) Modifier else Modifier.testTag(tag)).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 13.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        EtaMark(icon, ink, Modifier.size(18.dp))
        EtaText(stringResource(label), Modifier.weight(1f), size = 14, color = ink)
    }
}

@Composable
internal fun EtaProviderDialog(model: EtaChatModel, onDismiss: () -> Unit, onSaved: () -> Unit, onCodexLogin: () -> Unit) {
    val colors = etaUi
    var provider by remember { mutableStateOf(model.config?.provider ?: EtaProviderId.OPENROUTER) }
    val initial = model.config?.takeIf { it.provider == provider } ?: model.profiles.firstOrNull { it.provider == provider }
    val custom = provider == EtaProviderId.CUSTOM
    val codex = provider == EtaProviderId.CODEX
    var address by remember(provider) { mutableStateOf(initial?.baseUrl.orEmpty()) }
    val base = if (custom) etaNormalizeBaseUrl(address) else null
    val selected = if (custom) initial?.takeIf { it.baseUrl == base }
        ?: model.profiles.firstOrNull { it.provider == provider && it.baseUrl == base } else initial
    var keyDraft by remember(provider, address) { mutableStateOf("") }
    var modelId by remember(provider, base) { mutableStateOf(selected?.model.orEmpty()) }
    val validServer = !custom || base != null && model.profiles.none { it.hasSecretIn(base) }
    val keyValue = keyDraft.trim().ifEmpty { selected?.apiKey.orEmpty() }
    EtaMobileSheet(stringResource(R.string.eta_chat_settings), onClose = onDismiss, secure = true) {
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                EtaText(stringResource(R.string.eta_chat_provider_data), size = 13, color = colors.secondary)
                Column(Modifier.fillMaxWidth().selectableGroup()) {
                    EtaProviderId.entries.forEach { choice ->
                        val needsSignIn = choice == EtaProviderId.CODEX && model.notice == R.string.eta_chat_codex_reconnect_notice
                        EtaProviderChoice(choice, !needsSignIn && model.profiles.any { it.provider == choice }, provider == choice,
                            enabled = !model.saving && !model.signingIn, onClick = { provider = choice })
                    }
                }
                val form = EtaShapes.control
                Column(
                    Modifier.fillMaxWidth().background(colors.background, form).padding(13.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    if (codex && selected == null) {
                        EtaPill(stringResource(R.string.eta_chat_codex_login), !model.saving, primary = true, onClick = onCodexLogin)
                    } else {
                        if (custom) {
                            EtaServerAddress(address, model.profiles.mapNotNull { it.baseUrl }.distinct(), !model.saving) { address = it }
                        }
                        if (!codex) {
                            val keyLabel = stringResource(R.string.eta_chat_key)
                            EtaText(keyLabel, size = 13, color = colors.secondary)
                            LeftToRight {
                                EtaField(keyDraft, { if (it.length <= ETA_KEY_LIMIT) keyDraft = it }, keyLabel, enabled = !model.saving, password = true)
                            }
                            if (!selected?.apiKey.isNullOrEmpty()) EtaText(stringResource(R.string.eta_chat_key_saved), size = 13, color = colors.secondary)
                            key(provider, address, keyValue) {
                                EtaApiModels(provider, base, keyValue,
                                    autoLoad = validServer && selected != null && keyDraft.isEmpty() && address == initial?.baseUrl.orEmpty(),
                                    enabled = validServer && !model.saving, current = modelId) { modelId = it }
                            }
                        }
                        val modelLabel = stringResource(R.string.eta_chat_model)
                        EtaText(modelLabel, size = 13, color = colors.secondary)
                        LeftToRight {
                            EtaField(modelId, { if (it.length <= ETA_MODEL_ID_LIMIT) modelId = it }, modelLabel, enabled = !model.saving)
                        }
                    }
                    val notice = model.notice
                    if (notice == R.string.eta_chat_config_invalid || notice == R.string.eta_chat_storage_error) {
                        EtaText(stringResource(notice), size = 13, color = colors.danger)
                    }
                    if (!codex || selected != null) {
                        EtaPill(stringResource(R.string.eta_chat_save), !model.saving && validServer && modelId.isNotBlank(), primary = true, modifier = Modifier.fillMaxWidth()) {
                            model.configure(provider, modelId, keyDraft, base, onSaved)
                        }
                    }
                }
                if (selected != null) {
                    if (codex) {
                        EtaPill(stringResource(R.string.eta_chat_codex_reconnect), !model.saving, onClick = onCodexLogin)
                    }
                    EtaPill(stringResource(if (codex) R.string.eta_chat_codex_disconnect else if (custom) R.string.eta_api_forget_host else R.string.eta_chat_forget), !model.saving) {
                        model.forgetProfile(provider, base, onSaved)
                    }
                }
            }
    }
}

@Composable
private fun EtaProviderChoice(provider: EtaProviderId, connected: Boolean, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = etaUi
    val shape = EtaShapes.row
    Row(
        Modifier.fillMaxWidth().clip(shape).heightIn(min = 48.dp)
            .background(if (selected) colors.raised else colors.surface)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EtaProviderMark(provider, 24.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            EtaText(if (provider == EtaProviderId.CUSTOM) stringResource(R.string.eta_api_custom) else provider.label, size = 15, strong = selected, maxLines = 2)
            if (connected || selected) EtaText(stringResource(if (connected) R.string.eta_chat_provider_connected else R.string.eta_chat_provider_not_configured),
                size = 12, color = colors.secondary, maxLines = 2)
        }
        if (selected) EtaMark(EtaIcon.Check, colors.accent, Modifier.size(19.dp).padding(end = 3.dp))
    }
}

@Composable
internal fun EtaCodeDirection(content: @Composable () -> Unit) = LeftToRight(content)
