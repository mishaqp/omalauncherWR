package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
    onSelectConsole: (EtaConsoleAgent) -> Unit,
    onWorkspace: () -> Unit,
    onNew: (EtaChatSeed) -> Unit,
    onClose: () -> Unit,
) {
    val colors = etaUi
    val saved = model.consoleSettings
    var modelId by rememberSaveable(agent, model.activeConversationId) { mutableStateOf(saved.model) }
    var reasoning by rememberSaveable(agent, model.activeConversationId) { mutableStateOf(saved.reasoning) }
    var speed by rememberSaveable(agent, model.activeConversationId) { mutableStateOf(saved.speed) }
    var showModels by rememberSaveable(agent) { mutableStateOf(false) }
    var showAdvanced by rememberSaveable(agent) { mutableStateOf(false) }
    var query by rememberSaveable(agent) { mutableStateOf("") }
    val settingsList = rememberLazyListState()
    val modelList = rememberLazyListState()
    val catalogue = model.consoleCatalogue
    val offer = catalogue?.model(modelId)
    val activeModel = modelId ?: catalogue?.current?.model
    val loading = model.consoleOptionsLoading
    val error = model.consoleOptionsError
    val canChange = model.canChooseOptions
    val ready = !loading && error == null && (agent == EtaConsoleAgent.Codex || catalogue?.current?.model == activeModel)
    val activeOptions = catalogue?.current?.takeIf { it.model == activeModel }
    val requested = EtaConsoleSettings(modelId ?: activeModel.takeIf { reasoning != null || speed != null }, reasoning, speed)
    val favorite = catalogue?.favoriteSettings(requested)?.takeIf { ready }?.let { EtaConsoleFavorite(agent, it) }
    val title = stringResource(if (showModels) R.string.eta_chat_models else R.string.eta_chat_main_model)
    val close: () -> Unit = {
        if (!model.saving || model.cancelFavoriteLookup()) {
            if (showModels) showModels = false else onClose()
        }
    }

    LaunchedEffect(showModels, query) {
        if (showModels) modelList.scrollToItem(0)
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
                Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 18.dp, bottom = 17.dp)
                    .size(32.dp, 4.dp).background(colors.secondary, CircleShape))
                if (showModels) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        EtaText(title, Modifier.weight(1f).semantics { heading() }, size = 16, strong = true)
                        EtaIconButton(EtaIcon.Close, dismiss, enabled = !model.saving, onClick = close)
                    }
                } else {
                    EtaText(title, Modifier.padding(horizontal = 16.dp).semantics { heading() }, size = 16, strong = true)
                    EtaText(stringResource(R.string.eta_chat_main_model_note), Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        size = 13, color = colors.secondary)
                }
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f, fill = false),
                    state = if (showModels) modelList else settingsList,
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (showModels) {
                        val needle = query.trim()
                        val offers = catalogue?.models.orEmpty().filter {
                            it.name.contains(needle, ignoreCase = true) || it.id.contains(needle, ignoreCase = true)
                        }
                        if (catalogue?.models.orEmpty().size > 5 || needle.isNotEmpty()) item {
                            EtaField(query, { query = it.etaTextPrefix(128) }, stringResource(R.string.eta_chat_search_models), icon = EtaIcon.Search)
                        }
                        if (loading) item {
                            EtaText(stringResource(R.string.settings_checking), color = colors.secondary, size = 13)
                        } else if (error != null) item {
                            EtaText(stringResource(error), color = colors.danger, size = 13)
                        } else if (offers.isEmpty()) item {
                            EtaText(stringResource(R.string.eta_chat_no_matches), color = colors.secondary, size = 14)
                        }
                        items(offers, key = EtaConsoleModelOptions::id) { choice ->
                            EtaConsoleModelRow(choice.name, choice.id.takeUnless { it.equals(choice.name, true) },
                                selected = choice.id == activeModel,
                                enabled = canChange && !loading &&
                                    (catalogue?.allowModelSelection == true || choice.id == activeModel)) {
                                if (choice.id != activeModel || !ready) {
                                    modelId = choice.id
                                    reasoning = null
                                    speed = null
                                    if (agent != EtaConsoleAgent.Codex) model.refreshConsoleOptions(choice.id)
                                }
                                showModels = false
                            }
                        }
                    } else {
                        item {
                            Column(Modifier.fillMaxWidth().selectableGroup()) {
                                for (choice in EtaConsoleAgent.entries) {
                                    val label = "${choice.label} · ${stringResource(R.string.app_name)}"
                                    EtaConsoleAgentRadio(label, choice == agent, canChange && model.archAvailable) {
                                        if (choice != agent) onSelectConsole(choice)
                                    }
                                    if (choice != EtaConsoleAgent.entries.last()) {
                                        Box(Modifier.fillMaxWidth().padding(start = 36.dp).height(1.dp).background(colors.outline))
                                    }
                                }
                            }
                        }
                        item {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 3.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                EtaText(stringResource(R.string.eta_console_model_label), Modifier.semantics { heading() }, size = 14, strong = true)
                                EtaPill(offer?.name ?: activeModel ?: stringResource(R.string.eta_console_cli_defaults),
                                    enabled = canChange && catalogue?.allowModelSelection == true && catalogue.models.isNotEmpty(),
                                    selected = activeModel != null) {
                                    query = ""
                                    showModels = true
                                }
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
                            if (showAdvanced && offer.speed.isNotEmpty()) item {
                                EtaConsoleChoiceGroup(
                                    R.string.eta_console_speed_title, offer.speed,
                                    speed ?: activeOptions?.speed ?: offer.defaultSpeed ?: offer.speed.firstOrNull { it.id == "default" }?.id,
                                    R.string.eta_console_speed_unavailable, canChange, isSpeed = true,
                                ) { speed = it }
                            }
                        } else if (ready && catalogue?.models?.isEmpty() == true) {
                            item { EtaText(stringResource(R.string.eta_console_options_unavailable), size = 14, color = colors.secondary) }
                        }
                        if (model.consoleFavorites.isNotEmpty()) item {
                            EtaConsoleFavorites(model, onNew, onClose)
                        }
                        if (showAdvanced && favorite != null) item {
                            val savedFavorite = favorite in model.consoleFavorites
                            EtaPill(
                                stringResource(if (savedFavorite) R.string.eta_console_favorite_remove else R.string.eta_console_favorite_add),
                                enabled = canChange, selected = savedFavorite, icon = EtaIcon.Star,
                            ) { model.toggleConsoleFavorite(favorite) }
                        }
                        item {
                            EtaConsoleAgentRadio(stringResource(R.string.eta_chat_other_models), false, canChange, onChangeAgent)
                        }
                        item {
                            EtaActionRow(stringResource(R.string.eta_console_options_title), EtaIcon.Settings,
                                enabled = !model.saving) { showAdvanced = !showAdvanced }
                        }
                        if (showAdvanced) {
                            item {
                                EtaPill(stringResource(R.string.eta_reasoning_refresh), enabled = canChange && !loading) {
                                    model.refreshConsoleOptions(modelId, force = true)
                                }
                            }
                            item {
                                EtaActionRow(stringResource(R.string.eta_workspace_title), EtaIcon.File,
                                    enabled = model.canChangeWorkspace, onClick = onWorkspace)
                            }
                            item { EtaArchAccessControl(model, showLabel = true) }
                            item {
                                EtaActionRow(stringResource(R.string.eta_console_open_terminal), EtaIcon.Terminal,
                                    enabled = model.canOpenConsoleTerminal) {
                                    onClose()
                                    model.openConsoleTerminal()
                                }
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
private fun EtaConsoleAgentRadio(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = etaUi
    val ink = if (enabled) colors.text else colors.secondary
    Row(Modifier.fillMaxWidth().heightIn(min = 51.dp)
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 3.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(22.dp).border(if (selected) 6.dp else 2.dp, if (selected) ink else colors.outline, CircleShape))
        EtaText(label, Modifier.weight(1f), size = 15, color = ink)
    }
}

@Composable
internal fun EtaConsoleFavorites(
    model: EtaChatModel, onNew: (EtaChatSeed) -> Unit, onApplied: () -> Unit,
    favorites: List<EtaConsoleFavorite> = model.consoleFavorites,
) {
    val colors = etaUi
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        EtaText(stringResource(R.string.eta_console_favorites), Modifier.semantics { heading() }, size = 14, strong = true)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            items(favorites) { favorite ->
                val options = favorite.settings
                val shape = RoundedCornerShape(14.dp)
                val active = favorite.agent == model.consoleAgent && favorite.settings == model.consoleSettings
                val description = listOfNotNull(
                    options.reasoning?.let { etaConsoleOptionLabel(it, it, isSpeed = false) },
                    options.speed?.let {
                        if (favorite.isFast) stringResource(R.string.eta_console_speed_fast) else etaConsoleOptionLabel(it, it, isSpeed = true)
                    },
                    stringResource(R.string.eta_chat_new).takeIf { favorite.agent != model.consoleAgent },
                ).joinToString(" · ")
                Row(
                    Modifier.widthIn(max = 254.dp).clip(shape).background(if (active) colors.accentSoft else colors.raised)
                        .border(1.dp, if (active) colors.accent else colors.outline, shape),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f, fill = false).heightIn(min = 52.dp)
                            .clickable(enabled = model.canChooseOptions, role = Role.Button) { model.applyConsoleFavorite(favorite, onNew, onApplied) }
                            .padding(start = 9.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        EtaConsoleMark(favorite.agent, 18.dp)
                        Column(Modifier.weight(1f, fill = false)) {
                            EtaText("${favorite.agent.label} · ${etaCompactModelName(options.model.orEmpty())}", size = 14, strong = true, maxLines = 1)
                            if (description.isNotEmpty()) EtaText(description, size = 12, color = colors.secondary, maxLines = 1)
                        }
                    }
                    EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_console_favorite_remove), model.canChooseOptions) {
                        model.toggleConsoleFavorite(favorite)
                    }
                }
            }
        }
        if (model.saving && model.consoleFavoriteError == null) {
            EtaText(stringResource(R.string.settings_checking), size = 13, color = colors.secondary)
        }
        model.consoleFavoriteError?.let { EtaText(stringResource(it), size = 13, color = colors.danger) }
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
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                choices.forEach { choice ->
                    val label = etaConsoleOptionLabel(choice.id, choice.name, isSpeed)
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
private fun etaConsoleOptionLabel(id: String, name: String, isSpeed: Boolean): String {
    val known = EtaReasoningEffort.fromWire(id)
    return when {
        isSpeed && id in setOf("default", "false") -> stringResource(R.string.eta_console_speed_standard)
        !isSpeed && known != null -> stringResource(known.label())
        !isSpeed && id == "ultra" -> stringResource(R.string.eta_console_reasoning_ultra)
        else -> name
    }
}

@Composable
private fun EtaConsoleModelRow(
    title: String, subtitle: String?, enabled: Boolean, selected: Boolean, onPick: () -> Unit,
) {
    val colors = etaUi
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 49.dp).clip(shape)
            .background(if (selected) colors.accentSoft else colors.input)
            .border(1.dp, if (selected) colors.accent else colors.outline, shape)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onPick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            EtaText(title, size = 15, strong = true, maxLines = 1)
            subtitle?.let { EtaText(it, size = 13, color = colors.secondary, maxLines = 2) }
        }
        if (selected) {
            EtaMark(EtaIcon.Check, colors.secondary, Modifier.size(15.dp))
        }
    }
}
