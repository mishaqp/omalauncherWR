package dev.omalauncher.eta

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.Palette

@Composable
internal fun EtaChatScreen(
    model: EtaChatModel,
    target: String?,
    onClose: () -> Unit,
    onCodexLogin: () -> Unit,
) {
    var paneOpen by rememberSaveable { mutableStateOf(false) }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    var configuration by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val canChange = !model.loading && !model.saving && !model.running
    val title = model.conversations.firstOrNull { it.id == model.activeConversationId }?.title
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val openConfiguration = {
        paneOpen = false
        pickerOpen = false
        configuration = true
    }
    BackHandler(enabled = paneOpen) { paneOpen = false }
    LaunchedEffect(paneOpen) {
        if (paneOpen) {
            focus.clearFocus()
            keyboard?.hide()
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding().imePadding()) {
        val mainSemantics = if (paneOpen) Modifier.clearAndSetSemantics { hideFromAccessibility() } else Modifier
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 760.dp).fillMaxSize().then(mainSemantics)) {
            EtaTopBarChatHeader(title, model.config, canChange, { paneOpen = true }, { pickerOpen = true }, onClose)
            key(model.activeConversationId) {
                EtaAgentChatBody(model, openConfiguration, Modifier.weight(1f))
            }
            model.notice?.let { notice ->
                val httpStatus = model.httpStatus
                val text = if (notice == R.string.eta_chat_http_error && httpStatus != null) {
                    stringResource(notice, model.config?.provider?.label.orEmpty(), httpStatus)
                } else stringResource(notice)
                EtaText(
                    text,
                    Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                    size = 13,
                    color = if (notice == R.string.eta_chat_cancelled) Palette.muted else Palette.red,
                )
            }
            if (model.signingIn) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EtaTypingIndicator()
                    EtaText(stringResource(R.string.eta_chat_codex_waiting), Modifier.weight(1f), size = 13, color = Palette.muted)
                    EtaPill(stringResource(R.string.files_cancel), onClick = model::cancel)
                }
            }
            EtaAgentChatInputBar(model, target)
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
            Column(
                Modifier.fillMaxWidth().background(Palette.surface, RoundedCornerShape(24.dp)).padding(18.dp),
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
    var provider by remember { mutableStateOf(model.config?.provider ?: EtaProviderId.OPENROUTER) }
    val selected = model.config?.takeIf { it.provider == provider } ?: model.profiles.firstOrNull { it.provider == provider }
    var modelId by remember(provider) { mutableStateOf(selected?.model.orEmpty()) }
    var keyDraft by remember(provider) { mutableStateOf("") }
    val codex = provider == EtaProviderId.CODEX
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Column(
            Modifier.fillMaxWidth().background(Palette.surface, RoundedCornerShape(24.dp)).verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EtaText(stringResource(R.string.eta_chat_settings), size = 21, strong = true)
            EtaText(stringResource(R.string.eta_chat_provider_data), size = 13, color = Palette.muted)
            EtaText(stringResource(R.string.eta_chat_provider), size = 13, color = Palette.muted)
            LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(EtaProviderId.entries) { choice ->
                    EtaPill(choice.label, !model.saving, selected = provider == choice) {
                        provider = choice
                        if (provider == EtaProviderId.CODEX && model.profiles.none { it.provider == provider }) onCodexLogin()
                    }
                }
            }
            if (codex && selected == null) {
                EtaPill(stringResource(R.string.eta_chat_codex_login), !model.saving, primary = true, onClick = onCodexLogin)
            } else {
                val modelLabel = stringResource(R.string.eta_chat_model)
                EtaText(modelLabel, size = 13, color = Palette.muted)
                LeftToRight {
                    EtaField(modelId, { if (it.length <= ETA_MODEL_ID_LIMIT) modelId = it }, modelLabel, enabled = !model.saving)
                }
                if (codex) {
                    EtaText(stringResource(R.string.eta_chat_codex_connected), size = 13, color = Palette.muted)
                } else {
                    val keyLabel = stringResource(R.string.eta_chat_key)
                    EtaText(keyLabel, size = 13, color = Palette.muted)
                    LeftToRight {
                        EtaField(keyDraft, { if (it.length <= ETA_KEY_LIMIT) keyDraft = it }, keyLabel, enabled = !model.saving, password = true)
                    }
                    if (selected != null) EtaText(stringResource(R.string.eta_chat_key_saved), size = 13, color = Palette.muted)
                }
            }
            val notice = model.notice
            if (notice == R.string.eta_chat_config_invalid || notice == R.string.eta_chat_storage_error) {
                EtaText(stringResource(notice), size = 13, color = Palette.red)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                EtaPill(stringResource(R.string.files_cancel), !model.saving, onClick = onDismiss)
                if (!codex || selected != null) {
                    EtaPill(stringResource(R.string.eta_chat_save), !model.saving, primary = true) {
                        model.configure(provider, modelId, keyDraft, onSaved)
                    }
                }
            }
            if (selected != null) {
                EtaPill(stringResource(if (codex) R.string.eta_chat_codex_disconnect else R.string.eta_chat_forget), !model.saving) {
                    model.forgetProfile(provider, onSaved)
                }
            }
        }
    }
}
