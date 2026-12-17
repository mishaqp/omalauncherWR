package dev.omalauncher.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.eta.*

@Composable
internal fun EtaEmbeddedChat(
    runtime: Runtime,
    state: LauncherState,
    input: Boolean,
    focused: Boolean,
    modifier: Modifier,
    sidebar: Boolean = false,
) {
    val model = rememberEtaTask(runtime, input)
    EtaLauncherColors {
        val surface = if (sidebar) Modifier.ownsWindowGesture(state) {
            runtime.widgets.hyprLayout(state.currentPage)?.let { runtime.windowSessions.blur(it) }
            if (runtime.terminals.linuxInput) runtime.terminals.deactivate()
        }.clip(RoundedCornerShape(20.dp)).background(etaUi.background) else Modifier.background(etaUi.background)
        Box(modifier.then(surface).etaHiddenInCaptures()) {
            if (input) EtaPanelBody(runtime, state, model, input, sidebar = sidebar, focused = focused)
            else EtaMark(EtaIcon.Chat, etaUi.secondary, Modifier.align(Alignment.Center).size(20.dp))
        }
    }
}

internal fun etaHeaderFitsNewChat(width: Dp, fontScale: Float, dismiss: Boolean): Boolean {
    val controls = if (dismiss) 264.dp else 232.dp
    return width >= controls + 32.dp * (fontScale - 1f).coerceAtLeast(0f)
}

@Composable
internal fun EtaPanelBody(
    runtime: Runtime,
    state: LauncherState,
    model: EtaChatModel?,
    active: Boolean,
    sheet: Boolean = false,
    sidebar: Boolean = false,
    focused: Boolean = false,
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
            val composer = etaPanelControls(maxWidth.value, maxHeight.value, scale, model.attachments.isNotEmpty())
            val showTasks = maxWidth >= 164.dp || !sidebar && !sheet
            val showNew = etaHeaderFitsNewChat(maxWidth, scale, sidebar || sheet)
            val actions = 1 + (if (sidebar || sheet) 1 else 0) + (if (showTasks) 1 else 0) + (if (showNew) 2 else 0)
            val titleSpace = maxWidth - 38.dp * actions - if (wide) 12.dp else 8.dp
            val showHeading = titleSpace >= 28.dp + 28.dp * scale
            Column(Modifier.fillMaxSize().padding(horizontal = if (wide) 6.dp else 4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (showNew) PanelIcon(EtaIcon.ChatMenu, R.string.eta_chat_history, "history", active) {
                        navigate(EtaComposerRoute.History)
                    }
                    val workspaceLabel = stringResource(R.string.eta_surface_tools)
                    Row(Modifier.weight(1f).height(42.dp).clip(CircleShape)
                        .testTag("eta_surface_workspace").semantics { contentDescription = workspaceLabel }
                        .clickable(enabled = active, role = Role.Button, onClick = tools).padding(horizontal = if (wide) 7.dp else 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (!showHeading) EtaMark(EtaIcon.Workspace, if (focused || sheet || sidebar) etaUi.text else etaUi.secondary, Modifier.size(20.dp))
                        if (showHeading) {
                            EtaText(stringResource(R.string.eta_surface_name), Modifier.weight(1f, fill = false),
                                size = if (wide) 17 else 15, strong = true, maxLines = 1)
                            EtaMark(EtaIcon.Chevron, etaUi.secondary, Modifier.size(12.dp))
                        }
                    }
                    if (showNew) PanelIcon(EtaIcon.NewChat, R.string.eta_chat_new, "new", active && !model.loading) {
                        EtaTasks.newChat(context, runtime)
                    }
                    if (showTasks) PanelIcon(EtaIcon.More, R.string.eta_surface_tasks, "more", active) { tasks = true }
                    PanelIcon(null, R.string.eta_surface_expand, "expand", active, expand)
                    if (sheet || sidebar) PanelIcon(EtaIcon.Close, R.string.window_hide, "close", active) {
                        if (sheet) state.closeEta() else context.setEtaEntry(EtaEntry.Side, false)
                    }
                }
                EtaPanelMessages(model, active, roomy, Modifier.weight(1f).fillMaxWidth(), expand, tools)
                if (roomy && active) EtaWorkspaceResult(model)
                EtaPanelComposer(model, state, active, sheet, wide, composer, navigate, expand)
            }
        }
        if (active && workspace) EtaWorkspaceSheet(model) { workspace = false }
        if (active && tasks) EtaTaskManager(runtime) { tasks = false }
    }
}

@Composable
private fun PanelIcon(
    icon: EtaIcon?,
    label: Int,
    tag: String,
    enabled: Boolean,
    click: () -> Unit,
) {
    val title = stringResource(label)
    Box(Modifier.size(38.dp).testTag("eta_surface_$tag").clip(CircleShape)
        .semantics { contentDescription = title }.clickable(enabled = enabled, role = Role.Button, onClick = click),
        contentAlignment = Alignment.Center) {
        val tint = if (enabled) etaUi.text else etaUi.secondary
        if (icon == null) WindowGlyph(WindowIcon.Expand, tint, Modifier.size(18.dp))
        else EtaMark(icon, tint, Modifier.size(21.dp))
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
            EtaEmptyChat(model, model.focusTarget, Modifier.weight(1f).fillMaxWidth(), onWorkspace = tools)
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
            } else if (model.cards.isEmpty()) {
                EtaText(stringResource(R.string.eta_chat_running), Modifier.padding(8.dp), size = 13, color = etaUi.secondary)
            }
            EtaPanelProgress(model, active, expand)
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

internal data class EtaPanelControls(val stacked: Boolean, val settings: Boolean, val lines: Int, val tray: Boolean, val model: Boolean)

internal fun etaPanelControls(width: Float, height: Float, fontScale: Float, files: Boolean): EtaPanelControls {
    val scale = fontScale.coerceAtLeast(1f)
    val stacked = width >= 140f && height >= 160f + 36f * scale
    val model = stacked && width >= 156f + 37f * scale
    val settings = stacked && (!model || width >= 160f + 82f * scale)
    val tray = stacked && files && height >= 222f + 36f * scale
    val space = height - 157f - if (tray) 52f else 0f
    val lines = if (stacked) (space / (22f * scale)).toInt().coerceIn(1, 4) else 1
    return EtaPanelControls(stacked, settings, lines, tray, model)
}

@Composable
private fun EtaPanelComposer(
    model: EtaChatModel,
    state: LauncherState,
    active: Boolean,
    sheet: Boolean,
    wide: Boolean,
    controls: EtaPanelControls,
    navigate: (EtaComposerRoute) -> Unit,
    expand: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val edit = active && model.canEditAttachments
    LaunchedEffect(model, edit, state.etaQuick) {
        if (edit && sheet && state.etaQuick && state.etaSeed.isEmpty()) {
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
    val attach = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (EtaTasks.current === model && uris.isNotEmpty()) model.addAttachments(uris)
    }
    val add = {
        try {
            attach.launch(arrayOf("text/*", "image/jpeg", "image/png", "image/webp"))
        } catch (_: android.content.ActivityNotFoundException) {
            expand()
        }
    }
    val messageLabel = stringResource(R.string.eta_surface_entry)
    val field: @Composable (Modifier) -> Unit = { modifier ->
        BasicTextField(
            value = model.draft,
            onValueChange = { if (EtaTasks.current === model) model.updateDraft(it, fromTyping = true) },
            modifier = modifier.testTag("eta_surface_input").semantics { contentDescription = messageLabel }
                .focusRequester(focus).animateContentSize(tween(145), Alignment.BottomStart)
                .padding(start = if (compact && wide && sheet) 3.dp else 10.dp, end = 7.dp),
            enabled = edit,
            maxLines = controls.lines,
            textStyle = TextStyle(color = etaUi.text, fontSize = if (wide) 15.sp else 14.sp, lineHeight = 21.sp),
            cursorBrush = SolidColor(etaUi.text),
            decorationBox = { input ->
                Box(Modifier.heightIn(min = 34.dp).padding(vertical = 5.dp), contentAlignment = Alignment.CenterStart) {
                    if (model.draft.isEmpty()) EtaText(
                        stringResource(if (wide || !compact && LocalDensity.current.fontScale <= 1.1f) R.string.eta_surface_ask else R.string.eta_surface_name),
                        color = etaUi.secondary, size = if (wide) 15 else 13, maxLines = 1)
                    input()
                }
            },
        )
    }
    Column(Modifier.fillMaxWidth().padding(bottom = if (wide) 6.dp else 4.dp).etaComposerSkin(compact = true).padding(3.dp)) {
        if (controls.tray) EtaAttachmentTray(model.attachments, edit, model::removeAttachment)
        if (!compact) field(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (!compact || wide && sheet) {
                EtaComposerAction(EtaIcon.Plus, stringResource(R.string.eta_chat_attach),
                    Modifier.testTag("eta_surface_attach"), enabled = edit, compact = true, onClick = add)
            }
            if (compact) {
                field(Modifier.weight(1f))
            } else {
                if (controls.model) {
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
