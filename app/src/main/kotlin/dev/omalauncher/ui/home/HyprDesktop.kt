package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import dev.omalauncher.widgets.HyprMotion
import dev.omalauncher.widgets.MotionProfile
import dev.omalauncher.widgets.MotionEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.ExtraKeysHeight
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.widgets.BarModule
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import kotlin.math.abs

private val noMotion = HyprMotion(MotionProfile.Off)

internal enum class WindowPanel { Menu, Add, Style }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HyprDesktop(
    runtime: Runtime,
    state: LauncherState,
    scene: HyprLayout,
    active: Boolean,
    extraKeys: Boolean,
    save: (HyprLayout) -> Unit,
) {
    val id = scene.id
    var panel by remember(id) { mutableStateOf(WindowPanel.Menu) }
    val menu = state.windowMenuId == id
    val ink = remember(scene.style) { windowInk(scene.style) }
    val density = LocalDensity.current
    val linuxTyping = active && runtime.terminals.linuxInput
    val app = runtime.androidWindows.tile?.takeIf { it.pageId == id }
    val androidTyping = active && !menu && app != null && scene.focus == app.kind && runtime.androidWindows.live &&
        !runtime.terminals.typing && WindowInsets.imeAnimationTarget.getBottom(density) > 0
    val typing = linuxTyping || androidTyping || active && runtime.windowSessions.typing
    val ime = when {
        linuxTyping || androidTyping -> WindowInsets.imeAnimationTarget.getBottom(density)
        typing -> WindowInsets.ime.getBottom(density)
        else -> 0
    }
    val keys = with(density) {
        if (typing && extraKeys) runtime.terminals.extraKeysHeight.takeIf { it > 0f }?.toDp() ?: ExtraKeysHeight else 0.dp
    }
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val bottom = with(density) { (ime - insets.getBottom(this)).coerceAtLeast(0).toDp() }
    val tight = ime > 0 && with(density) {
        LocalWindowInfo.current.containerSize.height - ime - insets.getTop(this) - keys.toPx() < 200.dp.toPx()
    }
    val available = active && !menu && !state.homeCovered && !state.homeMenuOpen &&
        state.pulled == null && state.drawer.value == 0f && runtime.widgets.openScreen == null
    fun update(next: HyprLayout) {
        if (!active || state.homeMoving() || scene == next) return
        if (next.focus != HyprWindow.Terminal) runtime.windowSessions.blur(id)
        if (next.focus != HyprWindow.Music && runtime.terminals.linuxInput) runtime.terminals.deactivate()
        save(next)
    }
    fun open(which: WindowPanel) {
        if (available && !state.homeMoving()) {
            runtime.windowSessions.blur(id)
            if (runtime.terminals.linuxInput) runtime.terminals.deactivate()
            panel = which
            state.windowMenuId = id
        }
    }
    DisposableEffect(id, active) {
        onDispose {
            runtime.windowSessions.blur(id)
            if (state.windowMenuId == id) state.windowMenuId = null
        }
    }
    BackHandler(enabled = available && scene.zoom != null && !typing) { update(scene.copy(zoom = null)) }
    val style = scene.style
    val gap = if (tight) 2.dp else style.outerGap.dp
    val bar = style.bar
    val showBar = !tight && scene.hasWindowBar()
    val margin = bar.margin.dp + if (bar.floating) gap else 0.dp
    val motion = if (reducedMotion() || !active || typing) noMotion else style.motion
    val fallback = !showBar || BarModule.Menu in bar.hidden
    CompositionLocalProvider(LocalWindowInk provides ink) {
        Box(
            Modifier.fillMaxSize().testTag("window_desktop_$id").windowInsetsPadding(insets)
                .windowMenuGesture(available && fallback) { open(WindowPanel.Menu) },
        ) {
            val panelBar: @Composable () -> Unit = {
                LauncherDirection {
                    Box(
                        Modifier.padding(
                            start = margin, end = margin,
                            top = if (bar.bottom) 0.dp else margin,
                            bottom = if (bar.bottom) margin else 0.dp,
                        ),
                    ) {
                        WindowBar(runtime, state, scene, { open(it) }, { update(it) })
                    }
                }
            }
            Column(Modifier.fillMaxSize().padding(bottom = keys + bottom)) {
                if (showBar && !bar.bottom) panelBar()
                Box(Modifier.weight(1f).fillMaxWidth().padding(gap)) {
                    LeftToRight {
                        WindowTiles(runtime, state, scene, active, available, ime > 0, tight, motion, { open(it) }, { update(it) })
                    }
                }
                if (showBar && bar.bottom) panelBar()
            }
            if (active && menu) {
                DisposableEffect(id) { onDispose { panel = WindowPanel.Menu } }
                if (panel == WindowPanel.Style) {
                    HyprStyleEditor(scene, { update(it) }) { state.windowMenuId = null }
                } else {
                    Box(
                        Modifier.fillMaxSize().ownsWindowGesture(state, modal = true) {},
                        contentAlignment = if (bar.bottom) Alignment.BottomCenter else Alignment.TopCenter,
                    ) {
                        WindowMenu(runtime, state, id, scene, { update(it) }, panel == WindowPanel.Add) { panel = WindowPanel.Style }
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.windowMenuGesture(enabled: Boolean, open: () -> Unit): Modifier {
    if (!enabled) return this
    val show by rememberUpdatedState(open)
    val description = stringResource(R.string.window_bar_menu)
    return semantics { customActions = listOf(CustomAccessibilityAction(description) { show(); true }) }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var second: Offset? = null
                while (true) {
                    val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                    if (changes.size > 2) break
                    for (touch in changes) {
                        val start = if (touch.id == down.id) down.position else second ?: touch.position.also { second = it }
                        if (touch.uptimeMillis - down.uptimeMillis > viewConfiguration.doubleTapTimeoutMillis ||
                            (touch.position - start).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                    }
                    if (changes.any { !it.pressed }) {
                        if (second != null) {
                            changes.forEach { it.consume() }
                            show()
                        }
                        break
                    }
                }
            }
        }
}

private class WindowDrag(val kind: HyprWindow, private val tile: Rect, private val grab: Offset) {
    var position by mutableStateOf(grab)
    val bounds get() = tile.translate(position - grab)
}

private class TileInteraction {
    val tiles = HyprWindow.entries.associateWith { WindowFrame() }
    val tracks = listOf(WindowFrame(), WindowFrame())
    var viewport: LayoutCoordinates? = null
    var drag by mutableStateOf<WindowDrag?>(null)
    var preview by mutableStateOf<WindowPlan?>(null)

    fun finishDrag() {
        val live = drag ?: return
        tiles.getValue(live.kind).release(live.bounds, MotionEffect.Drag)
        drag = null
    }

    fun finishResize() {
        val live = preview ?: return
        live.tiles.forEach { (kind, box) -> tiles.getValue(kind).release(box.rect(), MotionEffect.Resize) }
        live.handles.forEachIndexed { index, handle -> tracks[index].release(handle.track.rect(), MotionEffect.Resize) }
        preview = null
    }
}

@Composable
private fun WindowTiles(
    runtime: Runtime,
    state: LauncherState,
    scene: HyprLayout,
    active: Boolean,
    available: Boolean,
    keyboard: Boolean,
    tight: Boolean,
    motion: HyprMotion,
    open: (WindowPanel) -> Unit,
    save: (HyprLayout) -> Unit,
) {
    val id = scene.id
    val ink = LocalWindowInk.current
    val density = LocalDensity.current
    val style = scene.style
    val shape = RoundedCornerShape(if (style.decorated) style.radius.dp else 0.dp)
    val border = if (style.decorated) maxOf(style.border, style.inactiveBorder).dp else 0.dp
    val padding = if (style.decorated) style.padding.dp else 0.dp
    val effect = rememberLayoutEffect(scene)
    val interaction = remember(id) { TileInteraction() }
    val linux = runtime.wm.tile?.takeIf { it.pageId == id }
    val android = runtime.androidWindows.tile?.takeIf { it.pageId == id }
    val typingWindow = when {
        linux != null && runtime.terminals.linuxInput -> HyprWindow.Music
        android != null && scene.focus == android.kind -> android.kind
        else -> HyprWindow.Terminal
    }
    BoxWithConstraints(Modifier.fillMaxSize().clip(RectangleShape).onPlaced { interaction.viewport = it }) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        fun layoutFor(layout: HyprLayout) =
            windowPlan(layout, w, h, density.density, density.fontScale, keyboard, w > h && !keyboard, typingWindow)
        val plan = remember(scene, w, h, density, keyboard, typingWindow) { layoutFor(scene) }
        val drop by remember(plan, interaction) {
            derivedStateOf {
                interaction.drag?.let { plan.dropTarget(it.kind, it.position.x, it.position.y) }
            }
        }
        if (scene.visible.isEmpty()) {
            LauncherDirection {
                Row(Modifier.align(Alignment.Center).clip(shape).background(ink.surface).testTag("window_empty")
                    .ownsWindowGesture(state) {}.clickable(role = Role.Button) { open(WindowPanel.Add) }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    WindowGlyph(WindowIcon.Add, ink.accent)
                    BasicText(stringResource(R.string.window_add), style = TextStyle(fontSize = 15.sp, color = ink.text))
                }
            }
        }
        for (kind in HyprWindow.entries) key(kind) {
            val frame = interaction.tiles.getValue(kind)
            val actual = plan.tiles[kind]
            val tile = frame.retain(actual, motion, effect)
            if (tile != null) {
                val showing = actual != null
                val focused = scene.focus == kind
                val zoomed = scene.zoom == kind
                val dragging = interaction.drag?.kind == kind
                val dropping = drop == kind
                val bounds = frame.bounds(tile, motion, effect) {
                    interaction.drag?.takeIf { it.kind == kind }?.bounds ?: interaction.preview?.tiles?.get(kind)?.rect()
                }
                val focus = motionLevel(focused || dropping || dragging, motion, MotionEffect.Focus)
                val lift = motionLevel(dragging, motion, MotionEffect.Drag)
                val transition = if (effect == MotionEffect.Zoom) effect else if (showing) MotionEffect.Open else MotionEffect.Close
                val pop = motion.amount(transition)
                val depth = motion.amount(MotionEffect.Drag)
                val stack = when {
                    dragging -> 4f
                    !showing -> -1f
                    focused -> 1f
                    else -> 0f
                }
                Box(
                    Modifier.zIndex(stack).windowRect(bounds)
                        .graphicsLayer {
                            val visibility = frame.visibility()
                            val rise = lift.value * depth
                            val shift = (1f - visibility) * pop
                            scaleX = 1f - .105f * shift - .055f * rise
                            scaleY = scaleX
                            translationY = 14.dp.toPx() * shift - 5.dp.toPx() * rise
                            shadowElevation = 15.dp.toPx() * rise
                            this.shape = shape
                            alpha = visibility * (1f - .11f * rise)
                            clip = true
                        }.testTag("window_$kind")
                        .windowFrame(style, ink, focus)
                        .then(if (showing) Modifier.ownsWindowGesture(state) { if (!focused && available) save(scene.show(kind)) }
                        else Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                            }
                        })
                        .padding(border),
                ) {
                    LauncherDirection {
                        Column {
                            val header = if (style.decorated && (!tight || tile.height >= 115f * density.density)) {
                                windowHeaderHeight(style.title, density.fontScale)
                            } else 0.dp
                            val embedded = android?.takeIf { it.kind == kind }
                            fun menu() {
                                if (!focused) save(scene.show(kind))
                                open(WindowPanel.Menu)
                            }
                            if (header > 0.dp) {
                                val move = if (!available || !showing || plan.tiles.size == 1) Modifier else Modifier.dragWindow(
                                    interaction, kind, frame,
                                    end = { position ->
                                        interaction.finishDrag()
                                        val to = position?.let { plan.dropTarget(kind, it.x, it.y) }
                                        if (to != null) save(scene.show(kind).swap(kind, to))
                                    },
                                )
                                WindowHeader(
                                    kind, focused, zoomed, style, header,
                                    tile.width / density.density - 2f * border.value, scene.visible.size > 1 || zoomed,
                                    onZoom = { save(scene.toggle(kind)) },
                                    onHide = { save(scene.hide(kind)) },
                                    menu = { menu() },
                                    modifier = move,
                                    linuxTitle = if (kind == HyprWindow.Music && linux != null) runtime.linuxTitle(linux) else null,
                                    appTitle = embedded?.label,
                                    appBack = embedded?.takeIf { runtime.androidWindows.live }?.let { app ->
                                        { runtime.androidWindows.back(app) }
                                    },
                                )
                            }
                            val content = Modifier.fillMaxSize().padding(padding).clip(RectangleShape)
                                .stableContent(tile, border, padding, header, kind == HyprWindow.Music)
                            val selected = showing && focused && state.windowMenuId == null
                            if (embedded != null) {
                                HyprAndroid(runtime, embedded, active && showing, available, selected, keyboard, content) {
                                    if (runtime.terminals.typing) runtime.terminals.deactivate()
                                    if (!focused) save(scene.show(kind))
                                }
                            } else when (kind) {
                                HyprWindow.Terminal -> HyprTerminal(runtime, state, id, active, selected, content)
                                HyprWindow.Files -> HyprFiles(runtime, state, id, active, selected, content)
                                HyprWindow.Music -> if (linux != null) {
                                    HyprLinux(runtime, linux, active, available && showing, content) {
                                        if (!focused) save(scene.show(kind))
                                    }
                                } else {
                                    val more by rememberUpdatedState { menu() }
                                    val hold = if (available && showing) Modifier.pointerInput(id) {
                                        detectTapGestures(onLongPress = { more() })
                                    } else Modifier
                                    HyprMusic(runtime, state, id, active, selected, content.then(hold))
                                }
                            }
                        }
                    }
                }
            }
        }
        for ((index, handle) in plan.handles.withIndex()) key(handle.primary, handle.horizontal) {
            WindowDivider(state, handle, interaction, index, motion, effect, style.decorated, change = { ratio, end ->
                val next = if (handle.primary) scene.copy(primary = ratio) else scene.copy(secondary = ratio)
                if (end) {
                    interaction.finishResize()
                    save(next)
                } else interaction.preview = layoutFor(next)
            })
        }
        val destination = drop?.let { plan.tiles[it] }
        if (destination != null) {
            val rect = destination.rect()
            Box(
                Modifier.zIndex(5f).windowRect { rect }.testTag("window_drop_$drop")
                    .background(ink.accent.copy(alpha = .16f), shape).border(2.dp, ink.accent, shape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(44.dp).background(ink.accent, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                    WindowGlyph(WindowIcon.Swap, ink.surface, Modifier.size(24.dp))
                }
            }
        }
    }
}

private fun Modifier.stableContent(tile: WindowBox, border: Dp, padding: Dp, header: Dp, center: Boolean) =
    layout { measurable, constraints ->
        val inset = 2 * (border.roundToPx() + padding.roundToPx())
        val width = (tile.width - inset).coerceAtLeast(1)
        val height = (tile.height - inset - header.roundToPx()).coerceAtLeast(1)
        val child = measurable.measure(Constraints.fixed(width, height))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val x = if (center) (constraints.maxWidth - width) / 2 else 0
            val y = if (center) (constraints.maxHeight - height) / 2 else 0
            child.place(x, y)
        }
    }

@Composable
private fun Modifier.dragWindow(
    interaction: TileInteraction,
    kind: HyprWindow,
    frame: WindowFrame,
    end: (Offset?) -> Unit,
): Modifier {
    val onEnd by rememberUpdatedState(end)
    val title = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onPlaced { title[0] = it }.pointerInput(interaction, kind) {
        fun position(point: Offset): Offset? {
            val window = title[0]?.takeIf { it.isAttached } ?: return null
            return interaction.viewport?.takeIf { it.isAttached }?.localPositionOf(window, point)
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val anchor = position(down.position) ?: return@awaitEachGesture
            var live: WindowDrag? = null
            var release: Offset? = null
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()?.takeIf { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    val point = position(change.position) ?: break
                    if (live == null && (point - anchor).getDistance() > viewConfiguration.touchSlop) {
                        live = WindowDrag(kind, frame.current(), anchor)
                        interaction.drag = live
                    }
                    if (live != null) {
                        change.consume()
                        live.position = point
                        if (!change.pressed) release = point
                    }
                    if (!change.pressed) break
                }
            } finally {
                if (live != null) onEnd(release)
            }
        }
    }
}

@Composable
internal fun Modifier.ownsWindowGesture(state: LauncherState, modal: Boolean = false, focus: () -> Unit): Modifier {
    val onTap by rememberUpdatedState(focus)
    return pointerInput(state, modal) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            state.windowPointer = down.id
            var moved = false
            var vertical = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.singleOrNull { it.id == down.id } ?: break
                val delta = change.position - down.position
                if (!moved && delta.getDistance() > viewConfiguration.touchSlop) {
                    moved = true
                    vertical = abs(delta.y) > abs(delta.x)
                }
                if (!change.pressed && !change.isConsumed && !moved && event.changes.size == 1) onTap()
                awaitPointerEvent(PointerEventPass.Main)
                if (moved && (modal || vertical) && change.pressed) change.consume()
            } while (event.changes.any { it.pressed })
        }
    }
}

@Composable
private fun WindowDivider(
    state: LauncherState,
    handle: WindowHandle,
    interaction: TileInteraction,
    index: Int,
    motion: HyprMotion,
    effect: MotionEffect,
    decorated: Boolean,
    change: (Float, Boolean) -> Unit,
) {
    val current by rememberUpdatedState(handle)
    val update by rememberUpdatedState(change)
    val frame = interaction.tracks[index]
    val box = frame.bounds(handle.track, motion, effect) {
        interaction.preview?.handles?.getOrNull(index)?.track?.rect()
    }
    val horizontal = handle.horizontal
    val name = stringResource(R.string.window_resize)
    val grip = if (horizontal) Modifier.size(width = 32.dp, height = 2.dp) else Modifier.size(width = 2.dp, height = 30.dp)
    val hit = with(LocalDensity.current) { 24.dp.toPx() }
    val span = with(LocalDensity.current) { 90.dp.toPx() }
    val tag = if (handle.primary) "window_split_primary" else "window_split_secondary"
    var held by remember { mutableStateOf(false) }
    val press = motionLevel(held, motion, MotionEffect.Resize)
    fun Modifier.adjust() = pointerInput(handle.primary, horizontal, interaction) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            state.windowPointer = down.id
            down.consume()
            val initial = current
            val track = frame.current()
            var delta = if (horizontal) track.top - initial.track.y else track.left - initial.track.x
            var moved = false
            var ended = false
            held = true
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val move = event.changes.singleOrNull()?.takeIf { it.id == down.id } ?: break
                    if (move.isConsumed) break
                    val distance = move.position - move.previousPosition
                    val step = if (horizontal) distance.y else distance.x
                    if (step != 0f) moved = true
                    delta += step
                    move.consume()
                    ended = !move.pressed
                    if (moved) update(initial.ratio(delta), ended)
                    if (ended) break
                }
            } finally {
                held = false
                if (!ended) interaction.finishResize()
            }
        }
    }
    Spacer(Modifier.zIndex(2f).windowRect(box).adjust())
    Box(
        Modifier.zIndex(3f).windowRect {
            val r = box()
            val half = if (horizontal) Offset(span / 2f, hit / 2f) else Offset(hit / 2f, span / 2f)
            Rect(r.center - half, r.center + half)
        }.testTag(tag).semantics {
            contentDescription = name
            progressBarRangeInfo = ProgressBarRangeInfo(handle.ratio(0f), handle.range)
            setProgress { update(it.coerceIn(handle.range),true); true }
        }.adjust(),
        contentAlignment = Alignment.Center,
    ) {
        val ink = LocalWindowInk.current
        val strength = motion.amount(MotionEffect.Resize)
        if (decorated || held) Spacer(grip.graphicsLayer {
            val grow = press.value * strength
            scaleX = 1f + grow * if (horizontal) .30f else .80f
            scaleY = 1f + grow * if (horizontal) .80f else .30f
        }.background(if (held) ink.accent else ink.text.copy(alpha = .8f), RoundedCornerShape(2.dp)))
    }
}
