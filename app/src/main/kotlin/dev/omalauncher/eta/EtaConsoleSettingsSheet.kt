package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R

@Composable
internal fun EtaConsoleSettingsSheet(
    model: EtaChatModel,
    agent: EtaConsoleAgent,
    onChangeAgent: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = etaUi
    val saved = model.consoleSettings
    var modelId by rememberSaveable(agent, model.activeConversationId) { mutableStateOf(saved.model) }
    var reasoning by rememberSaveable(agent, model.activeConversationId) { mutableStateOf(saved.reasoning) }
    var speed by rememberSaveable(agent, model.activeConversationId) { mutableStateOf(saved.speed) }
    var showModels by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val catalogue = model.consoleCatalogue
    val offer = catalogue?.model(modelId)
    val activeModel = modelId ?: catalogue?.current?.model
    val loading = model.consoleOptionsLoading
    val error = model.consoleOptionsError
    val canChange = model.canChooseOptions
    val ready = !loading && error == null && (agent != EtaConsoleAgent.Qwen || catalogue?.current?.model == activeModel)
    val activeOptions = catalogue?.current?.takeIf { it.model == activeModel }
    val requested = EtaConsoleSettings(modelId ?: activeModel.takeIf { reasoning != null || speed != null }, reasoning, speed)
    val title = stringResource(if (showModels) R.string.eta_chat_models else R.string.eta_console_options_title)
    val close: () -> Unit = {
        if (!model.saving) {
            if (showModels) showModels = false else onClose()
        }
    }

    LaunchedEffect(agent, model.activeConversationId) {
        model.refreshConsoleOptions(modelId)
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            val dismiss = stringResource(R.string.eta_chat_back)
            Box(Modifier.fillMaxSize().clickable(role = Role.Button, onClickLabel = dismiss, onClick = close))
            val shape = RoundedCornerShape(topStart = 25.dp, topEnd = 25.dp)
            Column(
                Modifier.align(Alignment.BottomCenter).widthIn(max = 540.dp).fillMaxWidth()
                    .heightIn(max = maxHeight * .93f).clip(shape).background(colors.surface)
                    .border(1.dp, colors.outline, shape).semantics { paneTitle = title }
                    .pointerInput(Unit) { detectTapGestures {} },
            ) {
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp).size(28.dp, 3.dp).background(colors.outline, CircleShape))
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 7.dp, top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        EtaText(title, Modifier.semantics { heading() }, size = 21, strong = true)
                        EtaText(stringResource(agent.title), size = 13, color = colors.secondary)
                    }
                    EtaIconButton(EtaIcon.Close, dismiss, enabled = !model.saving, onClick = close)
                }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showModels) {
                        val needle = query.trim()
                        val offers = catalogue?.models.orEmpty().filter {
                            it.name.contains(needle, ignoreCase = true) || it.id.contains(needle, ignoreCase = true)
                        }
                        item { EtaField(query, { query = it.take(128) }, stringResource(R.string.eta_chat_search_models), icon = EtaIcon.Search) }
                        if (offers.isEmpty()) item {
                            EtaText(stringResource(R.string.eta_chat_no_matches), color = colors.secondary, size = 14)
                        }
                        items(offers, key = EtaConsoleModelOptions::id) { choice ->
                            EtaConsoleModelRow(choice.name, choice.id.takeUnless { it.equals(choice.name, true) },
                                selected = choice.id == activeModel, enabled = canChange) {
                                if (choice.id != activeModel || !ready) {
                                    modelId = choice.id
                                    reasoning = null
                                    speed = null
                                    if (agent == EtaConsoleAgent.Qwen) model.refreshConsoleOptions(choice.id)
                                }
                                showModels = false
                            }
                        }
                    } else {
                        item {
                            EtaConsoleModelRow(
                                stringResource(R.string.eta_console_model_label),
                                offer?.name ?: activeModel ?: stringResource(R.string.eta_console_cli_defaults),
                                enabled = canChange && catalogue?.allowModelSelection == true && catalogue.models.isNotEmpty(),
                                expand = true,
                            ) {
                                query = ""
                                showModels = true
                            }
                        }
                        if (loading) item {
                            Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                EtaTypingIndicator()
                                EtaText(stringResource(R.string.settings_checking), size = 13, color = colors.secondary)
                            }
                        }
                        if (error != null) item { EtaText(stringResource(error), Modifier.padding(horizontal = 4.dp), size = 14, color = colors.danger) }
                        if (ready && offer != null) {
                            if (offer.reasoning.isNotEmpty()) item {
                                EtaConsoleChoiceGroup(
                                    R.string.eta_reasoning_title, offer.reasoning,
                                    reasoning ?: activeOptions?.reasoning ?: offer.defaultReasoning,
                                    R.string.eta_reasoning_unsupported, canChange, isSpeed = false,
                                ) { reasoning = it }
                            }
                            if (offer.speed.isNotEmpty()) item {
                                EtaConsoleChoiceGroup(
                                    R.string.eta_console_speed_title, offer.speed,
                                    speed ?: activeOptions?.speed ?: offer.defaultSpeed ?: offer.speed.firstOrNull { it.id == "default" }?.id,
                                    R.string.eta_console_speed_unavailable, canChange, isSpeed = true,
                                ) { speed = it }
                            }
                        } else if (ready && catalogue?.models?.isEmpty() == true) {
                            item { EtaText(stringResource(R.string.eta_console_options_unavailable), size = 14, color = colors.secondary) }
                        }
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                EtaPill(stringResource(R.string.eta_console_choose_agent), canChange,
                                    modifier = Modifier.weight(1f), onClick = onChangeAgent)
                                EtaPill(stringResource(R.string.eta_reasoning_refresh), canChange && !loading,
                                    modifier = Modifier.weight(1f)) { model.refreshConsoleOptions(modelId, force = true) }
                            }
                        }
                    }
                }
                if (!showModels) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!saved.isEmpty || !requested.isEmpty) EtaPill(stringResource(R.string.eta_console_cli_defaults),
                            enabled = canChange && !loading, modifier = Modifier.weight(1f)) {
                            model.setConsoleSettings(EtaConsoleSettings(), onClose)
                        }
                        EtaPill(stringResource(R.string.eta_chat_save), enabled = canChange && ready &&
                            (requested.isEmpty || catalogue?.contains(requested) == true), primary = true) {
                            model.setConsoleSettings(requested, onClose)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EtaConsoleChoiceGroup(
    title: Int, choices: List<EtaConsoleChoice>, selected: String?, unsupported: Int, enabled: Boolean, isSpeed: Boolean,
    onSelect: (String) -> Unit,
) {
    val colors = etaUi
    Column(Modifier.fillMaxWidth().padding(horizontal = 3.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        EtaText(stringResource(title), Modifier.semantics { heading() }, size = 14, strong = true)
        if (choices.isEmpty()) {
            EtaText(stringResource(unsupported), size = 13, color = colors.secondary)
        } else {
            LazyRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                items(choices, key = EtaConsoleChoice::id) { choice ->
                    val known = EtaReasoningEffort.fromWire(choice.id)
                    val label = when {
                        isSpeed && (choice.id == "default" || choice.id == "false") -> stringResource(R.string.eta_console_speed_standard)
                        !isSpeed && known != null -> stringResource(known.label())
                        !isSpeed && choice.id == "ultra" -> stringResource(R.string.eta_console_reasoning_ultra)
                        else -> choice.name
                    }
                    EtaPill(label, enabled, selected = choice.id == selected) { onSelect(choice.id) }
                }
            }
            if (isSpeed) choices.firstOrNull { it.id == selected }?.description?.let {
                EtaText(it, color = colors.secondary, size = 12)
            }
        }
    }
}

@Composable
private fun EtaConsoleModelRow(
    title: String, subtitle: String?, enabled: Boolean, selected: Boolean = false, expand: Boolean = false, onPick: () -> Unit,
) {
    val colors = etaUi
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 49.dp).clip(shape)
            .background(if (selected) colors.accentSoft else colors.input)
            .border(1.dp, if (selected) colors.accent else colors.outline, shape)
            .then(if (expand) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onPick)
                else Modifier.selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onPick))
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            EtaText(title, size = 15, strong = true, maxLines = 1)
            subtitle?.let { EtaText(it, size = 13, color = colors.secondary, maxLines = 2) }
        }
        if (selected || (expand && enabled)) {
            EtaMark(if (selected) EtaIcon.Check else EtaIcon.Chevron, colors.secondary, Modifier.size(15.dp))
        }
    }
}
