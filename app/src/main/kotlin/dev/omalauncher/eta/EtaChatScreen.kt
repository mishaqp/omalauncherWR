package dev.omalauncher.eta

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame

@Composable
internal fun EtaChatScreen(model: EtaChatModel, target: String?, onClose: () -> Unit) {
    var configuration by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val canChange = !model.loading && !model.saving && !model.running
    val configured = model.config != null

    OverlayPanel(
        stringResource(R.string.eta_chat_title), onClose, contentWidth = ReadingWidth,
        actions = {
            EtaAction(stringResource(R.string.eta_chat_settings), canChange) { configuration = true }
        },
    ) {
        Column(Modifier.fillMaxSize().imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            target?.let {
                BasicText(
                    stringResource(R.string.eta_chat_target, it),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
            model.config?.let { config ->
                BasicText(config.model, maxLines = 1, overflow = TextOverflow.Ellipsis, style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
            }
            if (model.messages.isEmpty() && !model.running && model.streamed.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val text = when {
                            model.loading -> R.string.settings_checking
                            !configured -> R.string.eta_chat_setup
                            else -> R.string.eta_chat_empty
                        }
                        BasicText(stringResource(text), style = Mono.copy(color = Palette.muted))
                        if (!configured && !model.loading) {
                            EtaAction(stringResource(R.string.eta_chat_open_settings), canChange, primary = true) { configuration = true }
                        }
                    }
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f).fillMaxWidth(),
                    reverseLayout = true,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    if (model.streamed.isNotEmpty()) item { EtaMessageCard(EtaMessage("assistant", model.streamed)) }
                    if (model.running && model.streamed.isEmpty() && model.cards.none { it.status == EtaToolStatus.Running }) {
                        item {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                EtaTypingIndicator()
                                BasicText(stringResource(R.string.eta_chat_running), style = Mono.copy(color = Palette.muted))
                            }
                        }
                    }
                    items(model.cards.asReversed()) { tool -> EtaToolCardView(tool) }
                    items(model.messages.asReversed()) { message -> EtaMessageCard(message) }
                }
            }
            model.notice?.let { notice ->
                val httpStatus = model.httpStatus
                val text = if (notice == R.string.eta_chat_http_error && httpStatus != null) stringResource(notice, httpStatus) else stringResource(notice)
                BasicText(
                    text,
                    style = Mono.copy(color = if (notice == R.string.eta_chat_cancelled) Palette.muted else Palette.red, fontSize = TextSize.Small),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                EtaField(
                    value = model.draft,
                    onChange = { if (it.length <= ETA_PROMPT_LIMIT) model.draft = it },
                    placeholder = stringResource(R.string.eta_chat_prompt),
                    modifier = Modifier.weight(1f),
                    enabled = configured && !model.loading && !model.saving,
                    multiline = true,
                )
                if (model.running) {
                    EtaAction(stringResource(R.string.voice_stop), primary = true, onClick = model::cancel)
                } else {
                    EtaAction(stringResource(R.string.voice_send), configured && canChange && model.draft.isNotBlank(), primary = true, onClick = model::send)
                }
            }
        }
    }

    if (configuration) {
        EtaConnectionDialog(
            model = model,
            onDismiss = { if (!model.saving) configuration = false },
            onAskClear = {
                configuration = false
                confirmClear = true
            },
        )
    }
    if (confirmClear) {
        DialogFrame(onDismiss = { confirmClear = false }) {
            BasicText(stringResource(R.string.eta_chat_clear_question), style = Mono.copy(fontWeight = FontWeight.Medium))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                EtaAction(stringResource(R.string.files_cancel)) { confirmClear = false }
                EtaAction(stringResource(R.string.eta_chat_clear_confirm), canChange, primary = true) {
                    confirmClear = false
                    model.clearHistory()
                }
            }
        }
    }
}

@Composable
private fun EtaConnectionDialog(model: EtaChatModel, onDismiss: () -> Unit, onAskClear: () -> Unit) {
    var modelId by remember { mutableStateOf(model.config?.model.orEmpty()) }
    var key by remember { mutableStateOf("") }
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val alreadySecure = window != null && window.attributes.flags and flag != 0
        window?.addFlags(flag)
        onDispose { if (!alreadySecure) window?.clearFlags(flag) }
    }
    DialogFrame(onDismiss = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BasicText(stringResource(R.string.eta_chat_settings), style = Mono.copy(fontSize = TextSize.Title, fontWeight = FontWeight.Medium))
            BasicText(stringResource(R.string.eta_chat_provider_data), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val label = stringResource(R.string.eta_chat_model)
                BasicText(label, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                LeftToRight {
                    EtaField(modelId, { if (it.length <= ETA_MODEL_ID_LIMIT) modelId = it }, label, enabled = !model.saving)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val label = stringResource(R.string.eta_chat_key)
                BasicText(label, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                LeftToRight {
                    EtaField(key, { if (it.length <= ETA_KEY_LIMIT) key = it }, label, enabled = !model.saving, password = true)
                }
                if (model.config != null) {
                    BasicText(stringResource(R.string.eta_chat_key_saved), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                }
            }
            val notice = model.notice
            if (notice == R.string.eta_chat_config_invalid || notice == R.string.eta_chat_storage_error) {
                BasicText(stringResource(notice), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                EtaAction(stringResource(R.string.files_cancel), !model.saving, onClick = onDismiss)
                EtaAction(stringResource(R.string.eta_chat_save), !model.saving, primary = true) {
                    model.configure(modelId, key, onDismiss)
                }
            }
            if (model.config != null) {
                EtaAction(stringResource(R.string.eta_chat_forget), !model.saving) { model.forgetKey(onDismiss) }
            }
            if (model.messages.isNotEmpty()) EtaAction(stringResource(R.string.eta_chat_clear), !model.saving, onClick = onAskClear)
        }
    }
}

@Composable
private fun EtaField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    multiline: Boolean = false,
    password: Boolean = false,
) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth().heightIn(min = 44.dp).frame(1.dp, Palette.border, Palette.background, 8.dp),
        enabled = enabled,
        textStyle = Mono,
        singleLine = !multiline,
        maxLines = if (multiline) 5 else 1,
        keyboardOptions = if (password) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        cursorBrush = SolidColor(Palette.accent),
        decorationBox = { input ->
            Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) BasicText(placeholder, style = Mono.copy(color = Palette.muted))
                input()
            }
        },
    )
}

@Composable
private fun EtaMessageCard(message: EtaMessage) {
    val user = message.role == "user"
    val color = if (user) Palette.accent else Palette.muted
    Box(Modifier.fillMaxWidth(), contentAlignment = if (user) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.fillMaxWidth(if (user) 0.88f else 1f).frame(1.dp, Palette.border, Palette.surface, 12.dp).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            BasicText(stringResource(if (user) R.string.eta_chat_user else R.string.eta_chat_assistant), style = Mono.copy(color = color, fontSize = TextSize.Small))
            SelectionContainer { BasicText(message.text, style = Mono) }
        }
    }
}

@Composable
private fun EtaToolCardView(tool: EtaToolCard) {
    val color = when (tool.status) {
        EtaToolStatus.Running -> Palette.accent
        EtaToolStatus.Failed -> Palette.red
        else -> Palette.muted
    }
    Column(
        Modifier.fillMaxWidth().frame(1.dp, Palette.border, Palette.background, 8.dp).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (tool.status == EtaToolStatus.Running) EtaTypingIndicator()
            val label = if (tool.status == EtaToolStatus.PackageMayContinue) stringResource(tool.status.label()) else stringResource(tool.status.label(), tool.name)
            BasicText(label, style = Mono.copy(color = color, fontSize = TextSize.Small))
        }
        tool.text?.let { text ->
            SelectionContainer { BasicText(text, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)) }
        }
    }
}

@Composable
private fun EtaAction(text: String, enabled: Boolean = true, primary: Boolean = false, onClick: () -> Unit) {
    val color = when {
        !enabled -> Palette.muted
        primary -> Palette.background
        else -> Palette.accent
    }
    Box(
        Modifier.heightIn(min = 44.dp)
            .frame(1.dp, if (enabled) Palette.accent else Palette.border, if (primary && enabled) Palette.accent else Palette.surface, 8.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text, style = Mono.copy(color = color, fontSize = TextSize.Small))
    }
}
