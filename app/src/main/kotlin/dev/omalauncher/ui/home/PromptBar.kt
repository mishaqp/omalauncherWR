package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.State
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.AGENT_ENTRY
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.agentInvocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.ColorFilter
import dev.omalauncher.system.hasPermission
import dev.omalauncher.ui.ChoicePopup
import dev.omalauncher.ui.ClearTextButton
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.keyActivated
import dev.omalauncher.SettingsPage
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.runtime.WidgetInstance
import dev.omalauncher.voice.Speech
import dev.omalauncher.apps.recentApps
import dev.omalauncher.ui.rememberPixelPainter

internal fun matchingDrawerSelection(
    text: String,
    displayed: String?,
    chosen: Double?,
    explicit: Boolean = false,
) = !displayed.isNullOrBlank() && displayed == text.trim() && chosen != null &&
    ((chosen >= 0.0 && chosen % 1.0 == 0.0) || (explicit && chosen == -1.0))

private fun WidgetInstance.canSubmit(text: String, explicit: Boolean): Boolean {
    val slots = program.globals
    val choice = slots.indexOfFirst { it is Global.Let && it.name == "chosen" }
    val typed = slots.indexOfFirst { it is Global.Let && it.name == "typed" }
    if (choice < 0 && typed < 0) return true
    if (choice < 0 || typed < 0) return explicit
    return matchingDrawerSelection(text, (read(typed) as? Str)?.v, (read(choice) as? Num)?.v, explicit)
}

enum class PromptRequest { Type, Send, Listen, Release }

val PromptBarHeight = 48.dp

@Composable
internal fun PromptBar(
    runtime: Runtime,
    state: LauncherState,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val speech = remember { Speech(context.applicationContext) }
    DisposableEffect(speech) { onDispose { speech.cancel() } }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = LocalHapticFeedback.current
    val text = state.query
    var focused by remember { mutableStateOf(false) }
    val panelShown by remember(state) { derivedStateOf { state.drawer.value > 0.01f } }
    val agent = runtime.agents.default
    val linux = linuxPhase(runtime) == LinuxPhase.Installed
    val opensVoice = rememberOpensVoice(runtime, agent, linux)

    fun offerLinux() {
        focusManager.clearFocus()
        keyboard?.hide()
        state.closeNow()
        state.show(SettingsPage.Linux)
    }

    fun send(prompt: String) {
        val p = prompt.trim()
        if (p.isEmpty()) return
        if (!linux) return offerLinux()
        val target = runtime.agents.default
        if (target == null) {
            state.query = p
            state.show(SettingsPage.Agents)
            return
        }
        runtime.terminal("${agentInvocation(target.bin, p)}; exec bash", target.name, target)
        val staysUntilCovered = runtime.builtInTerminal && panelShown
        if (!staysUntilCovered) state.query = ""
        focusManager.clearFocus()
        keyboard?.hide()
        if (!staysUntilCovered) state.closeNow()
    }

    fun drawer() = if (panelShown) runtime.widgets.drawerPanel()?.let { runtime.widgets.panelInstance(it)?.second } else null

    fun submit(explicit: Boolean = false) {
        if (state.query != text) return
        val target = drawer()
        if (target != null && !target.canSubmit(text, explicit)) return
        if (target?.submit(text) == true) state.query = ""
        else if (explicit && target?.enterHint() == null) send(text)
    }

    fun drawerKey(key: String) = drawer()?.key(key) == true

    val custom = runtime.promptBar.custom
    val look = custom?.look ?: PromptBarLook.of(drawer())
    val design = custom?.design ?: look.layout
    val dispatch = rememberBarAction(runtime, state)
    val actionWidth = with(LocalDensity.current) {
        (LocalWindowInfo.current.containerSize.width.toDp() * 0.21f).coerceIn(48.dp, 120.dp)
    }

    var agentsOpen by remember { mutableStateOf(false) }

    fun manageAgents() = if (linux) state.show(SettingsPage.Agents) else offerLinux()

    var sendWhenDone by remember { mutableStateOf(false) }

    fun listen(hold: Boolean) {
        focusManager.clearFocus()
        keyboard?.hide()
        sendWhenDone = hold
        val typed = text
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        speech.start(hold) { heard ->
            if (!runtime.promptBar.enabled) return@start
            val full = listOf(typed, heard).filter { it.isNotBlank() }.joinToString(" ") { it.trim() }
            if (sendWhenDone && heard.isNotEmpty()) send(full) else state.query = full
        }
    }

    // A press that had to ask Android for the mic first can't still be held.
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted && runtime.promptBar.enabled) listen(hold = false)
        }

    fun talk(hold: Boolean) {
        if (!linux) return offerLinux()
        if (context.hasPermission(Manifest.permission.RECORD_AUDIO)) {
            listen(hold)
        } else {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun tapMic() {
        val talker = agent?.takeIf { linux && runtime.voice.opensFor(it) } ?: return talk(hold = false)
        runtime.voice.prefer(talker)
        runtime.openVoice()
    }

    LaunchedEffect(state.promptRequest) {
        when (state.promptRequest) {
            PromptRequest.Type -> {
                focus.requestFocus()
                keyboard?.show()
            }
            PromptRequest.Send -> send(text)
            PromptRequest.Listen -> tapMic()
            PromptRequest.Release -> {
                focusManager.clearFocus()
                keyboard?.hide()
            }
            null -> {}
        }
        state.promptRequest = null
    }
    LaunchedEffect(panelShown) {
        // Focusing the field can raise the soft keyboard.
        if (panelShown && !speech.listening) {
            focus.requestFocus()
            if (runtime.widgets.drawerPanel()?.let { runtime.widgets.panelInstance(it) }?.second?.program?.keyboard != false) keyboard?.show() else keyboard?.hide()
        } else if (!panelShown && focused) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    BackHandler(enabled = speech.listening) { speech.cancel() }

    val listening = speech.listening
    val level = remember { Animatable(0f) }
    LaunchedEffect(speech, listening) {
        snapshotFlow { if (listening) speech.level else 0f }.collectLatest { level.animateTo(it) }
    }
    var frame by remember { mutableIntStateOf(0) }
    val gap = with(LocalDensity.current) { HomeGap.roundToPx() }
    val edge = with(LocalDensity.current) { EdgeGap.roundToPx() }
    Column(
        modifier
            .fillMaxWidth()
            // Compose's focus search passes over home's tiles from the bar: the pages span the whole screen, under the bar too.
            .focusProperties { if (!panelShown && !(LauncherStyle.recentApps && recentApps(runtime, 1).isNotEmpty())) up = state.homeEntry }
            .pointerInput(Unit) {
                detectTapGestures {
                    focus.requestFocus()
                    keyboard?.show()
                }
            }.padding(start = EdgeGap, top = HomeGap, end = EdgeGap, bottom = EdgeGap),
    ) {
        speech.error?.takeIf { !listening }?.let {
            BasicText(
                it,
                Modifier
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints)
                        layout(p.width, 0) { p.placeRelative(0, -p.height) }
                    }.background(Palette.background)
                    .clickable { speech.error = null }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = Mono.copy(color = Palette.red, fontSize = TextSize.Small),
            )
        }
        val entries = LocalEtaEntries.current
        var extra by remember { mutableIntStateOf(0) }
        val quick = design.eta && EtaEntry.Quick in entries
        if (quick && !panelShown) {
            EtaQuickLine(state, Modifier.onSizeChanged { extra = it.height })
        }
        LaunchedEffect(extra, quick, frame, panelShown, gap, edge) {
            if (frame > 0 && !panelShown) state.barHeight = frame + gap + edge + if (quick) extra else 0
        }
        val showEta = design.eta && !listening && (if (panelShown) EtaEntry.Search else EtaEntry.Panel) in entries
        val showMic = design.mic || listening
        val typing = text.isNotEmpty() && !listening
        val moreButtons = design.left.isNotEmpty() || design.right.isNotEmpty()
        val managerWidth = if (moreButtons && typing) minOf(actionWidth, 56.dp) else actionWidth
        val occupied = barOccupied(design.agent, showEta, showMic, managerWidth, typing, actionWidth)
        BarSurface(Modifier.fillMaxWidth().onSizeChanged { frame = it.height }, look, design, occupied,
            focused = focused || listening, typing = typing) { slots ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = design.height.dp)
                    .padding(start = if (slots.left.isEmpty() && !design.agent && !showEta) 12.dp else 2.dp,
                        end = if (!showMic && slots.right.isEmpty() && slots.more.isEmpty()) 12.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!listening) BarButtons(slots.left, look.text, design.animation, dispatch)
                if (showEta) EtaBarButton(state, panelShown, look.text)
                if (design.agent) AgentName(runtime, look, managerWidth, agentsOpen, onToggle = { agentsOpen = !agentsOpen }, onManage = ::manageAgents)
                val shown = if (listening) speech.text else text
                BasicTextField(
                    value = shown,
                    onValueChange = {
                        if (!listening) state.query = it
                        speech.error = null
                    },
                    readOnly = listening,
                    maxLines = 5,
                    textStyle = look.style(if (listening) look.accent else look.text, TextSize.Item),
                    cursorBrush = SolidColor(look.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                    modifier =
                        Modifier
                            .weight(1f)
                            .focusRequester(focus)
                            .onFocusChanged {
                                focused = it.isFocused
                                if (it.isFocused && !panelShown) state.open()
                            }
                            // The soft keyboard would otherwise keep Esc to itself.
                            .onInterceptKeyBeforeSoftKeyboard { e ->
                                if (e.key != Key.Escape || !panelShown) return@onInterceptKeyBeforeSoftKeyboard false
                                if (e.type == KeyEventType.KeyUp) {
                                    focusManager.clearFocus()
                                    state.close()
                                }
                                true
                            }
                            .onPreviewKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                val oneLine = '\n' !in text
                                when {
                                    e.key == Key.Enter && !e.isShiftPressed -> submit()
                                    text.isEmpty() && panelShown && (e.key == Key.Tab || e.key == Key.DirectionUp) ->
                                        focusManager.moveFocus(if (e.key == Key.Tab && e.isShiftPressed) FocusDirection.Previous else FocusDirection.Up)
                                    text.isEmpty() && e.key == Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Right)
                                    e.key == Key.Tab -> return@onPreviewKeyEvent drawerKey(if (e.isShiftPressed) "shift-tab" else "tab")
                                    e.key == Key.DirectionUp && oneLine -> return@onPreviewKeyEvent drawerKey("up")
                                    e.key == Key.DirectionDown && oneLine -> return@onPreviewKeyEvent drawerKey("down")
                                    else -> return@onPreviewKeyEvent false
                                }
                                true
                            },
                    decorationBox = { inner ->
                        Box(Modifier.padding(vertical = 12.dp)) {
                        if (shown.isEmpty()) {
                            val hint =
                                when {
                                    listening -> stringResource(R.string.prompt_listening)
                                    !linux || agent == null || !design.agent -> stringResource(R.string.prompt_hint_apps)
                                    else -> stringResource(R.string.prompt_hint_ask, agent.bin)
                                }
                            BasicText(hint, style = look.style(look.muted, TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        inner()
                        }
                    },
                )
                if (text.isNotEmpty() && !listening) ClearTextButton(look.muted) { state.query = "" }
                val shownDrawer = drawer()
                val hint = shownDrawer?.enterHint()
                val enter = hint ?: stringResource(R.string.prompt_enter_ask)
                if (text.isNotBlank() && !listening && enter.isNotEmpty()) {
                    Box(
                        Modifier.widthIn(max = actionWidth).clickable {
                            if (shownDrawer === drawer() && shownDrawer?.enterHint() == hint) submit(explicit = true)
                        }.padding(horizontal = 10.dp, vertical = 12.dp),
                    ) { BasicText(enter, style = look.style(look.accent), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                if (design.eta && !panelShown && !focused && !listening && !agentsOpen && text.isEmpty()) {
                    val after = slots.right.size + if (slots.more.isEmpty()) 0 else 1
                    EtaPromptCapsule((if (showMic) PromptBarHeight else 0.dp) + (after * BAR_CELL).dp)
                }
                if (!listening) BarOverflow(slots.more, look.text, design.animation, dispatch)
                if (showMic) MicButton(
                    color = look.text,
                    listening = listening,
                    voice = opensVoice,
                    onTap = { if (speech.listening) speech.stop() else tapMic() },
                    onHold = { talk(hold = true) },
                    onRelease = { if (speech.listening) speech.stop() },
                    onCancel = {
                        speech.cancel()
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    },
                )
                if (!listening) BarButtons(slots.right, look.text, design.animation, dispatch)
            }
            if (design.agent && agentsOpen) AgentsMenu(runtime, onDismiss = { agentsOpen = false }, onManage = ::manageAgents)
            if (listening) {
                val accent = look.accent
                Box(
                    Modifier.matchParentSize().drawBehind {
                        val h = 3.dp.toPx()
                        drawRect(accent, Offset(0f, size.height - h), Size(size.width * (0.05f + 0.95f * level.value), h))
                    },
                )
            }
        }
    }
}

private const val HOLD_MILLIS = 250L

@Composable
private fun MicButton(
    color: Color,
    listening: Boolean,
    voice: Boolean,
    onTap: () -> Unit,
    onHold: () -> Unit,
    onRelease: () -> Unit,
    onCancel: () -> Unit,
) {
    val tap by rememberUpdatedState(onTap)
    val hold by rememberUpdatedState(onHold)
    val release by rememberUpdatedState(onRelease)
    val cancel by rememberUpdatedState(onCancel)
    Box(
        Modifier
            .size(PromptBarHeight)
            .background(if (listening) Palette.red else Color.Transparent)
            .keyActivated({ tap() }, null, ring = true)
            .pointerInput(Unit) {
                val slop = 64.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val early =
                        withTimeoutOrNull<Boolean>(HOLD_MILLIS) {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                                if (change.isConsumed) return@withTimeoutOrNull false
                                if (!change.pressed) return@withTimeoutOrNull true
                                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@withTimeoutOrNull false
                            }
                            @Suppress("UNREACHABLE_CODE")
                            false
                        }
                    when (early) {
                        true -> tap()
                        false -> return@awaitEachGesture
                        null -> {
                            hold()
                            var cancelled = false
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) {
                                    if (!cancelled) release()
                                    break
                                }
                                val p = change.position
                                val outside = p.x < -slop || p.y < -slop || p.x > size.width + slop || p.y > size.height + slop
                                if (outside && !cancelled) {
                                    cancelled = true
                                    cancel()
                                }
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) { if (voice && !listening) VoiceIcon(color) else MicIcon(if (listening) Palette.background else color) }
}

@Composable
internal fun VoiceIcon(color: Color) {
    if (LauncherStyle.pixelIcons) return Image(rememberPixelPainter("voice"), null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(color))
    Canvas(Modifier.size(22.dp)) {
        val u = size.width / 24f
        // x and half-height of each bar, as in art/icons/voice.svg.
        for ((x, h) in listOf(4.5f to 2f, 8.25f to 5f, 12f to 8.5f, 15.75f to 5f, 19.5f to 2f)) {
            drawLine(color, androidx.compose.ui.geometry.Offset(x * u, (12f - h) * u), androidx.compose.ui.geometry.Offset(x * u, (12f + h) * u), 2.4f * u, StrokeCap.Round)
        }
    }
}

@Composable
internal fun MicIcon(color: Color, side: Dp = 22.dp) {
    if (LauncherStyle.pixelIcons) return Image(rememberPixelPainter("mic"), null, Modifier.size(side), colorFilter = ColorFilter.tint(color))
    Canvas(Modifier.size(side)) {
        val u = size.width / 24f
        val stroke = Stroke(2 * u, cap = StrokeCap.Round)
        drawRoundRect(
            color,
            topLeft = androidx.compose.ui.geometry.Offset(9f * u, 2f * u),
            size = androidx.compose.ui.geometry.Size(6f * u, 12f * u),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f * u),
            style = stroke,
        )
        drawArc(
            color,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(5f * u, 7f * u),
            size = androidx.compose.ui.geometry.Size(14f * u, 11f * u),
            style = stroke,
        )
        drawPath(
            Path().apply {
                moveTo(12f * u, 18f * u)
                lineTo(12f * u, 22f * u)
                moveTo(8f * u, 22f * u)
                lineTo(16f * u, 22f * u)
            },
            color,
            style = stroke,
        )
    }
}

@Composable
private fun AgentName(
    runtime: Runtime,
    look: PromptBarLook,
    actionWidth: Dp,
    open: Boolean,
    onToggle: () -> Unit,
    onManage: () -> Unit,
) {
    val agent = runtime.agents.default
    Row(
        Modifier
            .widthIn(max = actionWidth)
            .clickable { if (agent == null) onManage() else onToggle() }
            .padding(start = 10.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(agent?.bin ?: stringResource(R.string.prompt_agent), Modifier.weight(1f, fill = false),
            style = look.style(if (agent == null) look.muted else look.accent), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, look.muted, Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun AgentsMenu(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onManage: () -> Unit,
) {
    val store = runtime.agents
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    ChoicePopup(
        store.installed,
        store.installed.firstOrNull { it.bin == store.default?.bin },
        remember(gap) { AboveAnchor(gap) },
        onDismiss = onDismiss,
        onPick = store::choose,
        label = { it.name },
        minWidth = 200.dp,
        sublabel = { it.bin },
        icon = { runtime.linuxApps.icon(AGENT_ENTRY + it.bin, LauncherStyle.monochromeIcons) },
    ) {
        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(Palette.border))
        Box(
            Modifier
                .fillMaxWidth()
                .clickable {
                    onDismiss()
                    onManage()
                }.padding(horizontal = 10.dp, vertical = 10.dp),
        ) { BasicText(stringResource(R.string.prompt_manage_agents), style = Mono.copy(color = Palette.muted)) }
    }
}

private class AboveAnchor(
    private val gap: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ) = IntOffset(
        (if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width).coerceAtMost(windowSize.width - popupContentSize.width).coerceAtLeast(0),
        (anchorBounds.top - popupContentSize.height - gap).coerceAtLeast(0),
    )
}

@Composable
internal fun rememberOpensVoice(
    runtime: Runtime,
    agent: Agent?,
    linux: Boolean,
): Boolean {
    return linux && runtime.voice.talksTo(agent) && rememberRecognizer().value
}

private var recognizerFound = false

/** Asking means package manager calls; a recognizer may have been installed or picked meanwhile. */
@Composable
internal fun rememberRecognizer(): State<Boolean> {
    val context = LocalContext.current.applicationContext
    val recognizer = remember { mutableStateOf(recognizerFound) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(context) {
        val lookup = scope.launch {
            val available = withContext(Dispatchers.IO) { Speech.available(context) }
            recognizerFound = available
            recognizer.value = available
        }
        onPauseOrDispose { lookup.cancel() }
    }
    return recognizer
}
