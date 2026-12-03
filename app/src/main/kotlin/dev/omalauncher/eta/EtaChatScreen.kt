package dev.omalauncher.eta

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight

@Composable
internal fun EtaChatScreen(
    model: EtaChatModel,
    target: String?,
    onClose: () -> Unit,
    onCodexLogin: () -> Unit,
) {
    val colors = etaUi
    var paneOpen by rememberSaveable { mutableStateOf(false) }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    var configuration by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var attachmentOpen by rememberSaveable { mutableStateOf(false) }
    val canChange = !model.loading && !model.saving && !model.running && !model.importingAttachment
    val title = model.conversations.firstOrNull { it.id == model.activeConversationId }?.title
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val openConfiguration = {
        paneOpen = false
        pickerOpen = false
        configuration = true
    }
    BackHandler(enabled = paneOpen) { paneOpen = false }
    LaunchedEffect(paneOpen, pickerOpen, configuration, confirmClear, attachmentOpen) {
        if (paneOpen || pickerOpen || configuration || confirmClear || attachmentOpen) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }

    Box(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding()) {
        val mainSemantics = if (paneOpen) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize().then(mainSemantics)) {
            EtaTopBarChatHeader(title, model.config, canChange, { paneOpen = true }, { pickerOpen = true }, onClose, showClose = !paneOpen)
            key(model.activeConversationId) {
                EtaAgentChatBody(model, openConfiguration, Modifier.weight(1f), target = target)
            }
            model.notice?.let { notice ->
                val httpStatus = model.httpStatus
                val text = if (notice == R.string.eta_chat_http_error && httpStatus != null) {
                    stringResource(notice, model.config?.provider?.label.orEmpty(), httpStatus)
                } else stringResource(notice)
                val info = notice == R.string.eta_chat_cancelled || notice == R.string.eta_chat_history_changed ||
                    notice == R.string.eta_chat_tool_limit || notice == R.string.eta_run_interrupted
                val shape = RoundedCornerShape(14.dp)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
                        .background(colors.surface, shape)
                        .border(1.dp, if (info) colors.outline.copy(alpha = .46f) else colors.danger.copy(alpha = .65f), shape)
                        .padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    EtaText(text, size = 13, color = if (info) colors.secondary else colors.danger)
                    if (notice == R.string.eta_chat_codex_reconnect_notice) {
                        EtaPill(stringResource(R.string.eta_chat_codex_reconnect), canChange, primary = true, onClick = onCodexLogin)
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
            model.telemetry?.let { EtaRunDetails(it) }
            EtaAgentChatInputBar(model, target, onConfigure = openConfiguration, onAttach = { attachmentOpen = true })
        }
        EtaConversationPanePanel(
            visible = paneOpen,
            conversations = model.conversations,
            selected = model.activeConversationId,
            canChange = canChange,
            canClear = model.messages.isNotEmpty(),
            onSelect = { id -> model.selectConversation(id); paneOpen = false },
            onNew = { model.newConversation(); paneOpen = false },
            onProviders = openConfiguration,
            onAskClear = {
                paneOpen = false
                confirmClear = true
            },
            onDismiss = { paneOpen = false },
        )
    }

    EtaAttachmentPicker(
        visible = attachmentOpen && canChange && model.config != null,
        visionAvailable = model.config?.provider != EtaProviderId.DEEPSEEK,
        onPick = model::addAttachment,
        onDismiss = { attachmentOpen = false },
    )

    if (pickerOpen) {
        EtaModelPickerSheetContent(
            profiles = model.profiles,
            selected = model.config,
            onSelect = { profile ->
                if (canChange) {
                    model.selectProfile(profile)
                    pickerOpen = false
                }
            },
            onAdd = openConfiguration,
            onDismiss = { pickerOpen = false },
        )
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
                    EtaPill(stringResource(R.string.eta_chat_clear_confirm), canChange, primary = true) {
                        confirmClear = false
                        model.clearHistory()
                    }
                }
            }
        }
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
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn, usePlatformDefaultWidth = false)) {
        Box(Modifier.widthIn(max = 540.dp).fillMaxWidth().safeDrawingPadding().imePadding().padding(12.dp)) {
            val sheet = RoundedCornerShape(23.dp)
            Column(
                Modifier.fillMaxWidth().clip(sheet).background(colors.raised)
                    .border(1.dp, colors.outline.copy(alpha = .66f), sheet)
                    .verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EtaText(stringResource(R.string.eta_chat_settings), Modifier.weight(1f), size = 21, strong = true)
                    EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_back), enabled = !model.saving, onClick = onDismiss)
                }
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
