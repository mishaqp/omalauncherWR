package dev.omalauncher.eta

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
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
) {
    val colors = etaUi
    val sessionId = model.sessionId
    var paneOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var pickerOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var consoleSettingsOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var pendingConsoleOptions by remember { mutableStateOf<EtaConsoleAgent?>(null) }
    var settingsOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var appearanceOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var configuration by remember(sessionId) { mutableStateOf(false) }
    var confirmClear by remember(sessionId) { mutableStateOf(false) }
    var attachmentOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var focusOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var workspaceOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var requestPreviewOpen by rememberSaveable(sessionId) { mutableStateOf(false) }
    var workPanel by rememberSaveable(sessionId) { mutableStateOf<EtaWorkPanel?>(null) }
    val canNavigate = !model.loading
    val canEditSettings = model.canChooseOptions
    val title = model.conversations.firstOrNull { it.id == sessionId }
        ?.let { etaConversationTitle(it.title, model::captureDisplayName) }
    val visibleNotice = model.notice?.takeUnless { it == R.string.eta_run_interrupted && model.hasInterruptedRun }
        ?: R.string.eta_chat_profile_missing.takeIf { model.profileMissing }
    val startScreen = model.activeConversationId == null && model.messages.isEmpty() && !model.running &&
        model.streamed.isEmpty() && model.cards.isEmpty() && model.telemetry == null
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val openModels = {
        model.clearConsoleFavoriteError()
        paneOpen = false
        if (model.consoleAgent == null) pickerOpen = true else consoleSettingsOpen = true
    }
    val openAgents = {
        model.clearConsoleFavoriteError()
        paneOpen = false
        consoleSettingsOpen = false
        pickerOpen = true
    }
    val openConfiguration = {
        paneOpen = false
        pickerOpen = false
        settingsOpen = false
        configuration = true
    }
    val openAttachments = { attachmentOpen = true }
    val openWorkspace = {
        pickerOpen = false
        consoleSettingsOpen = false
        workspaceOpen = true
    }
    BackHandler(enabled = paneOpen) { paneOpen = false }
    val overlayOpen = paneOpen || pickerOpen || consoleSettingsOpen || configuration || confirmClear ||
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
        val mainSemantics = if (paneOpen) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize().then(mainSemantics)) {
            EtaTopBarChatHeader(title, model.focusName, { paneOpen = true },
                onClose, onFocus = if (canEditSettings) ({ focusOpen = true }) else null, showClose = !paneOpen)
            if (startScreen) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                    EtaText(
                        stringResource(R.string.eta_chat_welcome),
                        Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 10.dp).semantics { heading() },
                        size = 22,
                        strong = true,
                    )
                    if (!model.loading) EtaEmptyChat(model, model.focusTarget, Modifier.padding(top = 12.dp))
                }
            } else key(sessionId) {
                EtaAgentChatBody(model, Modifier.weight(1f))
            }
            visibleNotice?.let { notice ->
                val httpStatus = model.httpStatus
                val text = if (notice == R.string.eta_chat_http_error && httpStatus != null) {
                    stringResource(notice, model.config?.provider?.label.orEmpty(), httpStatus)
                } else stringResource(notice)
                val info = notice == R.string.eta_chat_cancelled || notice == R.string.eta_chat_history_changed ||
                    notice == R.string.eta_chat_tool_limit || notice == R.string.eta_run_interrupted || notice == R.string.eta_chat_draft_saved
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    EtaText(text, size = 13, color = if (info) colors.secondary else colors.danger)
                    if (notice == R.string.eta_chat_codex_reconnect_notice) {
                        EtaPill(stringResource(R.string.eta_chat_codex_reconnect), canEditSettings, primary = true, onClick = onCodexLogin)
                    }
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
            if (model.hasInterruptedRun && !model.running) {
                EtaInterruptedRunCard(model.lastStep, canEditSettings && model.configured) { workPanel = EtaWorkPanel.Recovery }
            }
            key(sessionId) {
                EtaAgentChatInputBar(model, viewportDp, onConfigure = openModels, onPreview = { requestPreviewOpen = true },
                    onAttach = openAttachments, onCapture = onLiveCapture)
            }
        }
        EtaConversationPanePanel(
            visible = paneOpen,
            conversations = model.conversations,
            selected = sessionId,
            canNavigate = canNavigate,
            canEditSettings = canEditSettings,
            showClear = model.messages.isNotEmpty(),
            canClear = canEditSettings && model.activeConversationId != null,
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
            onNew = { paneOpen = false; onNewConversation(EtaChatSeed(restoreLegacyDraft = false)) },
            onAgents = openAgents,
            onSettings = { paneOpen = false; settingsOpen = true },
            onAskClear = {
                paneOpen = false
                confirmClear = true
            },
            onDismiss = { paneOpen = false },
        )
    }

    EtaAttachmentPicker(
        visible = attachmentOpen && model.canEditAttachments,
        sessionId = sessionId,
        visionAvailable = model.supportsImages,
        archAvailable = model.archAvailable,
        archDirectory = model.workspace ?: EtaWorkspace.HOME,
        listArch = model::listArchAttachments,
        onPick = model::addAttachments,
        onArch = model::addArchAttachment,
        onLiveCapture = onLiveCapture.takeIf { canEditSettings },
        onSaveDraft = model::saveDraft,
        onInspectRecent = model.reviewCandidate?.takeIf { model.canAnalyzeFrame }?.let { image -> { model.analyzeFrame(image) } },
        onForgetRecent = (model::forgetReference).takeIf { canEditSettings && model.referenceImages.isNotEmpty() },
        onDismiss = { attachmentOpen = false },
    )
    if (focusOpen && canEditSettings) {
        EtaChatFocusSheet(model.focusChoices(), model.focusTarget, onPick = { model.chooseFocus(it); focusOpen = false },
            onClose = { focusOpen = false })
    }

    if (pickerOpen) {
        EtaModelPickerSheetContent(
            model = model,
            onNew = onNewConversation,
            onSelect = { profile ->
                if (canEditSettings) {
                    model.selectProfile(profile, onNewConversation)
                    pickerOpen = false
                }
            },
            onWorkspace = openWorkspace,
            onSelectConsole = { agent ->
                if (canEditSettings) {
                    model.newConsoleConversation(agent) { seed ->
                        pendingConsoleOptions = agent
                        onNewConversation(seed)
                    }
                    pickerOpen = false
                    if (pendingConsoleOptions == null) consoleSettingsOpen = true
                }
            },
            onAdd = openConfiguration,
            onDismiss = { pickerOpen = false },
        )
    }
    val localAgent = model.consoleAgent
    if (consoleSettingsOpen && localAgent != null) key(sessionId) {
        EtaConsoleSettingsSheet(model, localAgent, onChangeAgent = openAgents, onWorkspace = openWorkspace,
            onNew = onNewConversation, onClose = { consoleSettingsOpen = false })
    }
    if (workspaceOpen) {
        EtaWorkspaceSheet(model, stringResource(R.string.eta_workspace_title)) { workspaceOpen = false }
    }
    if (requestPreviewOpen) {
        EtaRequestPreview(model) { requestPreviewOpen = false }
    }
    workPanel?.let { panel ->
        EtaChatWorkPanels(model, panel, onPanel = { workPanel = it }, onNewConversation = onNewConversation)
    }
    if (settingsOpen) {
        EtaChatSettingsSheet(canConfigure = canEditSettings, onAppearance = { settingsOpen = false; appearanceOpen = true },
            onProviders = openConfiguration, onClose = { settingsOpen = false })
    }
    if (appearanceOpen) {
        EtaChatAppearanceSheet(appearance, onAppearance, onBack = { appearanceOpen = false; settingsOpen = true },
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
    if (confirmClear) {
        Dialog(onDismissRequest = { confirmClear = false }) {
            val shape = RoundedCornerShape(22.dp)
            Column(
                Modifier.fillMaxWidth().background(colors.raised, shape).border(1.dp, colors.outline.copy(alpha = .68f), shape).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EtaText(stringResource(R.string.eta_chat_clear_question), size = 17, strong = true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    EtaPill(stringResource(R.string.files_cancel)) { confirmClear = false }
                    EtaPill(stringResource(R.string.eta_chat_clear_confirm), canEditSettings, primary = true) {
                        confirmClear = false
                        model.clearHistory()
                    }
                }
            }
        }
    }
}

@Composable
private fun EtaInterruptedRunCard(step: EtaSavedStep?, canResume: Boolean, onResume: () -> Unit) {
    val colors = etaUi
    val shape = RoundedCornerShape(15.dp)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(shape)
            .background(colors.surface).border(1.dp, colors.outline, shape).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        EtaText(stringResource(R.string.eta_run_interrupted), color = colors.secondary, size = 13)
        if (step != null) {
            val label = if (step.completed) R.string.eta_console_checkpoint_completed else R.string.eta_console_checkpoint_pending
            EtaText(stringResource(label, step.label), color = colors.text, size = 13, maxLines = 3)
        }
        EtaPill(stringResource(R.string.eta_recovery_review), canResume, primary = true,
            modifier = Modifier.align(Alignment.End), onClick = onResume)
    }
}

@Composable
private fun EtaProviderDialog(model: EtaChatModel, onDismiss: () -> Unit, onSaved: () -> Unit, onCodexLogin: () -> Unit) {
    val colors = etaUi
    var provider by remember { mutableStateOf(model.config?.provider ?: EtaProviderId.OPENROUTER) }
    val selected = model.config?.takeIf { it.provider == provider } ?: model.profiles.firstOrNull { it.provider == provider }
    var modelId by remember(provider) { mutableStateOf(selected?.model.orEmpty()) }
    var keyDraft by remember(provider) { mutableStateOf("") }
    val codex = provider == EtaProviderId.CODEX
    EtaMobileSheet(stringResource(R.string.eta_chat_settings), onClose = onDismiss, secure = true) {
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                EtaText(stringResource(R.string.eta_chat_provider_data), size = 13, color = colors.secondary)
                Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    EtaProviderId.entries.forEach { choice ->
                        val needsSignIn = choice == EtaProviderId.CODEX && model.notice == R.string.eta_chat_codex_reconnect_notice
                        EtaProviderChoice(choice, !needsSignIn && model.profiles.any { it.provider == choice }, provider == choice,
                            enabled = !model.saving && !model.signingIn, onClick = { provider = choice })
                    }
                }
                val form = RoundedCornerShape(15.dp)
                Column(
                    Modifier.fillMaxWidth().background(colors.surface, form).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    if (codex && selected == null) {
                        EtaPill(stringResource(R.string.eta_chat_codex_login), !model.saving, primary = true, onClick = onCodexLogin)
                    } else {
                        val modelLabel = stringResource(R.string.eta_chat_model)
                        EtaText(modelLabel, size = 13, color = colors.secondary)
                        LeftToRight {
                            EtaField(modelId, { if (it.length <= ETA_MODEL_ID_LIMIT) modelId = it }, modelLabel, enabled = !model.saving)
                        }
                        if (!codex) {
                            val keyLabel = stringResource(R.string.eta_chat_key)
                            EtaText(keyLabel, size = 13, color = colors.secondary)
                            LeftToRight {
                                EtaField(keyDraft, { if (it.length <= ETA_KEY_LIMIT) keyDraft = it }, keyLabel, enabled = !model.saving, password = true)
                            }
                            if (selected != null) EtaText(stringResource(R.string.eta_chat_key_saved), size = 13, color = colors.secondary)
                        }
                    }
                    val notice = model.notice
                    if (notice == R.string.eta_chat_config_invalid || notice == R.string.eta_chat_storage_error) {
                        EtaText(stringResource(notice), size = 13, color = colors.danger)
                    }
                    if (!codex || selected != null) {
                        EtaPill(stringResource(R.string.eta_chat_save), !model.saving && modelId.isNotBlank(), primary = true, modifier = Modifier.fillMaxWidth()) {
                            model.configure(provider, modelId, keyDraft, onSaved)
                        }
                    }
                }
                if (selected != null) {
                    if (codex) {
                        EtaPill(stringResource(R.string.eta_chat_codex_reconnect), !model.saving, onClick = onCodexLogin)
                    }
                    EtaPill(stringResource(if (codex) R.string.eta_chat_codex_disconnect else R.string.eta_chat_forget), !model.saving) {
                        model.forgetProfile(provider, onSaved)
                    }
                }
            }
    }
}

@Composable
private fun EtaProviderChoice(provider: EtaProviderId, connected: Boolean, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = etaUi
    val shape = RoundedCornerShape(13.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).heightIn(min = 50.dp)
            .background(if (selected) colors.accentSoft else colors.surface)
            .border(1.dp, if (selected) colors.accent else colors.outline.copy(alpha = .38f), shape)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            EtaText(provider.label, size = 15, strong = selected, maxLines = 1)
            EtaText(stringResource(if (connected) R.string.eta_chat_provider_connected else R.string.eta_chat_provider_not_configured),
                size = 12, color = if (connected) colors.success else colors.secondary, maxLines = 1)
        }
        if (selected) EtaMark(EtaIcon.Check, colors.accent, Modifier.size(19.dp).padding(end = 3.dp))
    }
}
