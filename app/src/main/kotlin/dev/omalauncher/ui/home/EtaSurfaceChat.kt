package dev.omalauncher.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.eta.*

internal fun etaPanelHeaderModel(width: Dp, scale: Float) = width >= 286.dp + 48.dp * (scale - 1f).coerceIn(0f, 1f)

internal fun etaHeaderFitsNewChat(width: Dp, fontScale: Float): Boolean =
    width >= 264.dp + 32.dp * (fontScale - 1f).coerceAtLeast(0f)

@Composable
internal fun EtaPanelBody(
    runtime: Runtime,
    state: LauncherState,
    model: EtaChatModel?,
    active: Boolean,
) {
    val context = LocalContext.current
    if (model == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EtaText(stringResource(R.string.eta_chat_running), size = 14, color = etaUi.secondary)
        }
        return
    }
    var workspace by remember(model) { mutableStateOf(false) }
    var tasks by remember(model) { mutableStateOf(false) }
    var menu by remember(model) { mutableStateOf(false) }
    val expand = { if (active && EtaTasks.current === model) EtaTasks.fullscreen(context, model) }
    val tools = { workspace = true }
    val navigate: (EtaComposerRoute) -> Unit = { route ->
        if (active && EtaTasks.current === model) {
            etaOpenFromPanel(model, route)
            expand()
        }
    }
    key(model.sessionId) {
        BoxWithConstraints(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp))) {
            if (maxHeight < 108.dp || maxWidth < 118.dp) {
                Box(Modifier.fillMaxSize().clickable(enabled = active, role = Role.Button, onClick = expand),
                    contentAlignment = Alignment.Center) {
                    PanelIcon(EtaIcon.Chat, R.string.eta_surface_expand, "expand", active, expand)
                }
                return@BoxWithConstraints
            }
            val wide = maxWidth >= 232.dp
            val scale = LocalDensity.current.fontScale
            val roomy = wide && maxHeight >= 225.dp
            val steering by remember(model) { derivedStateOf { model.canSteer && model.draft.isNotBlank() } }
            val composer = etaPanelControls(maxWidth.value, maxHeight.value, scale, model.attachments.isNotEmpty(), active && steering)
            val showTasks = maxWidth >= 164.dp
            val showNew = etaHeaderFitsNewChat(maxWidth, scale)
            val unified = etaPanelHeaderModel(maxWidth, scale)
            val openModels = { navigate(EtaComposerRoute.Models) }
            Column(Modifier.fillMaxSize().padding(horizontal = if (wide) 7.dp else 4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (showNew) PanelIcon(EtaIcon.ChatMenu, R.string.eta_chat_history, "history", active) {
                        navigate(EtaComposerRoute.History)
                    }
                    if (unified) PanelIcon(EtaIcon.Fullscreen, R.string.eta_surface_expand, "expand", active, expand)
                    Box(Modifier.weight(1f).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        if (unified) {
                            EtaModelChip(model, etaCurrentModel(model), openModels, onSelect = { profile ->
                                if (active && EtaTasks.current === model) {
                                    if (model.needsRecipientConfirmation) openModels()
                                    else model.selectProfile(profile, { seed -> EtaTasks.newChat(context, runtime, seed) })
                                }
                            }, onAgents = openModels, enabled = active)
                        } else PanelIcon(EtaIcon.Workspace, R.string.eta_surface_tools, "workspace", active, tools)
                    }
                    if (!unified) PanelIcon(EtaIcon.Fullscreen, R.string.eta_surface_expand, "expand", active, expand)
                    if (showTasks) Box {
                        PanelIcon(EtaIcon.More, R.string.eta_chat_actions, "more", active) { menu = true }
                        if (menu && active) Popup(Alignment.TopEnd, onDismissRequest = { menu = false },
                            properties = PopupProperties(focusable = true)) {
                            LazyColumn(Modifier.width(222.dp).heightIn(max = 374.dp).testTag("eta_surface_menu")
                                .clip(RoundedCornerShape(20.dp)).background(etaUi.raised), contentPadding = PaddingValues(5.dp)) {
                                item {
                                    EtaChatMoreRow(R.string.eta_chat_new, EtaIcon.MessagePlus, !model.loading, "eta_surface_new") {
                                        menu = false
                                        if (EtaTasks.current === model) EtaTasks.newChat(context, runtime, EtaChatSeed(restoreLegacyDraft = false))
                                    }
                                    if (!showNew) EtaChatMoreRow(R.string.eta_chat_history, EtaIcon.ChatMenu) {
                                        menu = false
                                        navigate(EtaComposerRoute.History)
                                    }
                                    EtaChatMoreRow(R.string.eta_surface_tasks, EtaIcon.Clock, tag = "eta_surface_tasks") {
                                        menu = false
                                        tasks = true
                                    }
                                    EtaChatMoreRow(R.string.eta_surface_tools, EtaIcon.Workspace, tag = "eta_surface_workspace") {
                                        menu = false
                                        tools()
                                    }
                                    if (!unified) EtaChatMoreRow(R.string.eta_chat_select_model, EtaIcon.Chat, model.canChooseOptions) {
                                        menu = false
                                        openModels()
                                    }
                                    EtaChatMoreRow(R.string.eta_chat_drawer_settings, EtaIcon.Preferences) {
                                        menu = false
                                        navigate(EtaComposerRoute.Settings)
                                    }
                                }
                            }
                        }
                    }
                    PanelIcon(EtaIcon.Close, R.string.home_news_close, "close", active, state::closeEta)
                }
                EtaPanelMessages(model, active, roomy, Modifier.weight(1f).fillMaxWidth(), expand, tools)
                if (roomy && active) EtaWorkspaceResult(model)
                EtaPanelComposer(model, state, active, wide, composer, unified, navigate, expand)
            }
        }
        if (active && workspace) EtaWorkspaceSheet(model) { workspace = false }
        if (active && tasks) EtaTaskManager(runtime) { tasks = false }
    }
}

@Composable
private fun PanelIcon(
    icon: EtaIcon,
    label: Int,
    tag: String,
    enabled: Boolean,
    click: () -> Unit,
) {
    val title = stringResource(label)
    Box(Modifier.size(38.dp).testTag("eta_surface_$tag").padding(3.dp).clip(CircleShape).background(etaUi.raised)
        .semantics { contentDescription = title }.clickable(enabled = enabled, role = Role.Button, onClick = click),
        contentAlignment = Alignment.Center) {
        val tint = if (enabled) etaUi.text else etaUi.secondary
        EtaMark(icon, tint, Modifier.size(19.dp).rotate(if (icon == EtaIcon.More) 90f else 0f))
    }
}

@Composable
private fun EtaPanelMessages(
    model: EtaChatModel,
    active: Boolean,
    roomy: Boolean,
    modifier: Modifier,
    expand: () -> Unit,
    tools: () -> Unit,
) {
    val messages = model.messages
    val indices = remember(messages) { etaPanelIndices(messages) }
    val list = rememberLazyListState()
    val viewport = remember(model) { EtaChatViewportEvents(model.revealLatest) }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(model.revealLatest) {
        if (viewport.reveal(model.revealLatest, jumping = model.historyJump != null) && active && focused) {
            list.scrollToItem(0)
        }
    }
    val status = when {
        model.localApproval != null || model.hasInterruptedRun || model.readFailed -> R.string.eta_surface_review
        model.loading -> R.string.eta_chat_running
        !model.configured -> if (roomy) R.string.eta_chat_setup else R.string.eta_chat_open_settings
        model.notice != null && !model.running -> R.string.eta_surface_review
        else -> null
    }
    if (!model.loading && indices.isEmpty() && !model.running) {
        Column(modifier) {
            EtaEmptyChat(model, model.focusTarget, Modifier.weight(1f).fillMaxWidth(), onWorkspace = tools, expand = expand)
            if (status != null) {
                EtaText(stringResource(status), Modifier.fillMaxWidth().clip(EtaShapes.row)
                    .clickable(enabled = active, onClick = expand).padding(horizontal = 10.dp, vertical = 6.dp),
                    size = if (roomy) 13 else 12, color = etaUi.secondary, maxLines = 2)
            }
        }
        return
    }
    val mapping = remember(indices, model.running, status) {
        buildList {
            if (status != null) add(-1)
            if (model.running) add(-1)
            addAll(indices)
        }
    }
    EtaSharedPosition(model, list, mapping, active)
    LazyColumn(modifier, state = list, reverseLayout = true, contentPadding = PaddingValues(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom)) {
        if (status != null) item {
            EtaText(stringResource(status), Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .clickable(enabled = active, onClick = expand).padding(horizontal = 9.dp, vertical = 7.dp),
                size = if (roomy) 13 else 12, color = etaUi.secondary)
        }
        if (model.running) item {
            val current = model.streamed.takeLast(1200)
            if (current.isNotBlank()) {
                EtaText(current, Modifier.fillMaxWidth().clickable(enabled = active, onClick = expand).padding(8.dp),
                    size = if (roomy) 15 else 13, maxLines = 8)
            }
            val label = model.apiControl?.phase?.label()
            if (label != null || current.isBlank() && model.cards.isEmpty()) {
                EtaText(stringResource(label ?: R.string.eta_chat_running), Modifier.padding(8.dp), size = 13, color = etaUi.secondary)
            }
            if (label == null) EtaPanelProgress(model, active, expand)
            if (active && roomy) EtaTurnControls(model, messages.lastOrNull { it.role == "user" && !it.liveClarification }?.turnPlan)
        }
        items(indices.size) { index -> EtaPanelMessage(messages[indices[index]], roomy, active, expand) }
    }
}

internal fun etaPanelIndices(messages: List<EtaMessage>) = messages.indices.reversed().filter { index ->
    val row = messages[index]
    when (row.role) {
        "user" -> row.text.isNotBlank() || row.attachmentNames.isNotEmpty()
        "assistant" -> row.text.isNotBlank()
        else -> false
    }
}

internal data class EtaPanelControls(val stacked: Boolean, val settings: Boolean, val lines: Int, val tray: Boolean, val model: Boolean, val steer: Boolean)

internal fun etaPanelControls(width: Float, height: Float, fontScale: Float, files: Boolean, steering: Boolean = false): EtaPanelControls {
    val scale = fontScale.coerceAtLeast(1f)
    val stacked = width >= 140f && height >= 160f + 36f * scale
    val steer = steering && width >= (if (stacked) 150f else 232f)
    val available = width - if (steer) 42f else 0f
    val model = stacked && available >= 156f + 37f * scale
    val settings = stacked && available >= 140f && (!model || available >= 160f + 82f * scale)
    val tray = stacked && files && height >= 222f + 36f * scale
    val space = height - 157f - if (tray) 52f else 0f
    val lines = if (stacked) (space / (22f * scale)).toInt().coerceIn(1, 4) else 1
    return EtaPanelControls(stacked, settings, lines, tray, model, steer)
}

@Composable
private fun EtaPanelComposer(
    model: EtaChatModel,
    state: LauncherState,
    active: Boolean,
    wide: Boolean,
    controls: EtaPanelControls,
    unified: Boolean,
    navigate: (EtaComposerRoute) -> Unit,
    expand: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val edit = active && model.canEditAttachments
    LaunchedEffect(model, edit, state.etaQuick) {
        if (edit && state.etaQuick && state.etaSeed.isEmpty()) {
            state.etaQuick = false
            focus.requestFocus()
        }
    }
    val files = model.attachments.size
    val needsReview = model.hasInterruptedRun || model.queuedMessage != null || model.quote != null ||
        model.accessMode.full || !model.accessSelection.allowsSending || model.nextRequestFiles.includesReference
    val compact = !controls.stacked
    if (!compact && (files > 0 && !controls.tray || needsReview)) {
        val label = when {
            needsReview -> stringResource(R.string.eta_surface_context)
            else -> stringResource(R.string.eta_surface_files, files) + " · " + model.attachments.joinToString { it.name }
        }
        EtaText(label, Modifier.fillMaxWidth().clickable(enabled = active, onClick = expand).padding(6.dp),
            color = etaUi.secondary, size = 12, maxLines = 1)
    }
    var attach by remember(model) { mutableStateOf(false) }
    val messageLabel = stringResource(R.string.eta_surface_entry)
    val field: @Composable (Modifier) -> Unit = { modifier ->
        BasicTextField(
            value = model.draft,
            onValueChange = { if (EtaTasks.current === model) model.updateDraft(it, fromTyping = true) },
            modifier = modifier.testTag("eta_surface_input").semantics { contentDescription = messageLabel }
                .focusRequester(focus).animateContentSize(tween(145), Alignment.BottomStart)
                .padding(start = if (compact && wide) 3.dp else 10.dp, end = 7.dp),
            enabled = edit,
            maxLines = controls.lines,
            textStyle = TextStyle(color = etaUi.text, fontSize = if (wide) 15.sp else 14.sp, lineHeight = 21.sp),
            cursorBrush = SolidColor(etaUi.text),
            decorationBox = { input ->
                Box(Modifier.heightIn(min = 34.dp).padding(vertical = 5.dp), contentAlignment = Alignment.CenterStart) {
                    if (model.draft.isEmpty()) EtaText(
                        stringResource(when {
                            wide && model.canSteer -> R.string.eta_console_steer
                            wide || !compact && LocalDensity.current.fontScale <= 1.1f -> R.string.eta_surface_ask
                            else -> R.string.eta_surface_name
                        }),
                        color = etaUi.secondary, size = if (wide) 15 else 13, maxLines = 1)
                    input()
                }
            },
        )
    }
    Column(Modifier.fillMaxWidth().padding(bottom = if (wide) 6.dp else 4.dp).etaComposerSkin(compact = true).padding(3.dp)) {
        EtaChatAttachments(model, attach && active) { attach = false }
        if (controls.tray) EtaAttachmentTray(model.attachments, edit, model::removeAttachment)
        if (!compact) field(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (!compact || wide) {
                EtaComposerAction(EtaIcon.Plus, stringResource(R.string.eta_chat_attach),
                    Modifier.testTag("eta_surface_attach"), enabled = edit, compact = true, onClick = { attach = true })
            }
            if (compact) {
                field(Modifier.weight(1f))
            } else {
                if (controls.model && unified) {
                    EtaModeChip(model, Modifier.weight(1f)) { navigate(EtaComposerRoute.Models) }
                } else if (controls.model) {
                    EtaComposerDivider()
                    EtaComposerModel(model, Modifier.weight(1f).testTag("eta_surface_model"), compact = true) {
                        navigate(EtaComposerRoute.Models)
                    }
                } else Spacer(Modifier.weight(1f))
                if (controls.settings) {
                    EtaComposerAction(EtaIcon.Settings, stringResource(R.string.eta_chat_drawer_settings),
                        Modifier.testTag("eta_surface_settings"), enabled = active, compact = true) {
                        navigate(EtaComposerRoute.Settings)
                    }
                }
                if (!controls.model) Spacer(Modifier.weight(1f))
            }
            if (model.running) {
                if (controls.steer) {
                    EtaComposerAction(EtaIcon.Send, stringResource(R.string.eta_console_steer),
                        Modifier.testTag("eta_surface_steer"), enabled = edit, primary = true, compact = true) {
                        if (EtaTasks.current === model) model.steer()
                    }
                }
                EtaComposerAction(EtaIcon.Stop, stringResource(R.string.eta_run_stop),
                    Modifier.testTag("eta_surface_stop"), enabled = active, primary = true, compact = true) { model.cancel() }
            } else {
                val review = needsReview || !model.configured || !controls.tray && files > 0
                val allowed = edit && !model.checkingAccess && (model.draft.isNotBlank() || files > 0 || review)
                EtaComposerAction(if (review) EtaIcon.Expand else EtaIcon.Send,
                    stringResource(if (review) R.string.eta_surface_review else R.string.voice_send),
                    Modifier.testTag("eta_surface_send"), enabled = allowed, primary = true, compact = true) {
                    if (EtaTasks.current === model) {
                        if (review) expand() else model.send()
                    }
                }
            }
        }
    }
}
