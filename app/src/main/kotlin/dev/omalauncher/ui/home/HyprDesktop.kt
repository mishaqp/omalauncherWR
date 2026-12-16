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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.ExtraKeysHeight
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import kotlin.math.abs

private val noMotion = HyprMotion(MotionProfile.Off)

private enum class WindowPanel { Menu, Add, Style }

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
    val typing = active && runtime.windowSessions.typing
    val ime = if (typing) WindowInsets.ime.getBottom(density) else 0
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
        save(next)
    }
    fun open(which: WindowPanel) {
        if (available && !state.homeMoving()) {
            runtime.windowSessions.blur(id)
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
    val gap = if (tight) 2.dp else scene.style.gap.dp
    val motion = if (reducedMotion() || !active || typing) noMotion else scene.style.motion
    CompositionLocalProvider(LocalWindowInk provides ink) {
        Box(Modifier.fillMaxSize().testTag("window_desktop_$id").windowInsetsPadding(insets)) {
            Column(Modifier.fillMaxSize().padding(bottom = keys + bottom).padding(gap)) {
                if (!tight) {
                    LauncherDirection { WindowBar(state, scene, ::open, ::update) }
                    Spacer(Modifier.height(gap))
                }
                LeftToRight {
                    WindowTiles(runtime, state, scene, active, available, ime > 0, tight, motion, ::open, ::update)
                }
            }
            if (active && menu) {
                DisposableEffect(id) { onDispose { panel = WindowPanel.Menu } }
                if (panel == WindowPanel.Style) {
                    HyprStyleEditor(scene.style, { update(scene.copy(style = it)) }) { state.windowMenuId = null }
                } else {
                    Box(Modifier.fillMaxSize().ownsWindowGesture(state, modal = true) {}, contentAlignment = Alignment.TopCenter) {
                        WindowMenu(runtime, state, id, scene, ::update, panel == WindowPanel.Add)
                    }
                }
            }
        }
    }
}

@Composable
private fun WindowBar(state: LauncherState, scene: HyprLayout, open: (WindowPanel) -> Unit, save: (HyprLayout) -> Unit) {
    val ink = LocalWindowInk.current
    val shape = RoundedCornerShape(scene.style.radius.coerceAtMost(18).dp)
    val menu = stringResource(R.string.window_bar_menu)
    Row(
        Modifier.fillMaxWidth().height(44.dp).clip(shape).background(ink.surface.copy(alpha = scene.style.opacity / 100f))
            .ownsWindowGesture(state) {}.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().testTag("window_bar_menu").semantics { contentDescription = menu }
                .clickable(role = Role.Button) { open(WindowPanel.Menu) }.padding(start = 9.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            WindowGlyph(WindowIcon.Grid, ink.accent, Modifier.size(19.dp))
            BasicText(stringResource(R.string.hyprland_title), style = TextStyle(
                fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 14.sp,
            ), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        for (kind in scene.visible) {
            val label = stringResource(kind.title)
            val chosen = kind == scene.focus
            Box(
                Modifier.width(40.dp).fillMaxHeight().testTag("window_tab_$kind")
                    .semantics { contentDescription = label; selected = chosen }.clickable(role = Role.Tab) { save(scene.show(kind)) },
                contentAlignment = Alignment.Center,
            ) {
                if (chosen) Spacer(Modifier.size(35.dp, 32.dp).background(ink.accent.copy(alpha = .14f), RoundedCornerShape(9.dp)))
                WindowGlyph(kind.icon, if (chosen) ink.accent else ink.muted)
            }
        }
        if (scene.hidden.isNotEmpty()) {
            WindowTool(WindowIcon.Add, stringResource(R.string.window_add), "window_add") { open(WindowPanel.Add) }
        }
        Spacer(Modifier.width(1.dp).height(18.dp).background(ink.line))
        WindowTool(WindowIcon.Settings, stringResource(R.string.hypr_appearance), "window_style") { open(WindowPanel.Style) }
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
    val shape = RoundedCornerShape(style.radius.dp)
    val effect = rememberLayoutEffect(scene)
    val interaction = remember(id) { TileInteraction() }
    BoxWithConstraints(Modifier.fillMaxSize().clip(RectangleShape).onPlaced { interaction.viewport = it }) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        fun layoutFor(layout: HyprLayout) =
            windowPlan(layout, w, h, density.density, density.fontScale, keyboard, w > h && !keyboard)
        val plan = remember(scene, w, h, density, keyboard) { layoutFor(scene) }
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
                        .background(ink.surface.copy(alpha = style.opacity / 100f)).windowFrame(style, ink, focus)
                        .then(if (showing) Modifier.ownsWindowGesture(state) { if (!focused && available) save(scene.show(kind)) }
                        else Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                            }
                        })
                        .padding(style.border.dp),
                ) {
                    LauncherDirection {
                        Column {
                            val header = !tight || tile.height >= 115f * density.density
                            if (header) {
                                val move = if (!available || !showing || plan.tiles.size == 1) Modifier else Modifier.dragWindow(
                                    interaction, kind, frame,
                                    end = { position ->
                                        interaction.finishDrag()
                                        val to = position?.let { plan.dropTarget(kind, it.x, it.y) }
                                        if (to != null) save(scene.show(kind).swap(kind, to))
                                    },
                                )
                                WindowHeader(
                                    kind, focused, zoomed, tile.width / density.density >= 258f,
                                    scene.visible.size > 1 || zoomed,
                                    onZoom = { save(scene.toggle(kind)) },
                                    onHide = { save(scene.hide(kind)) },
                                    menu = { open(WindowPanel.Menu) },
                                    modifier = move,
                                )
                            }
                            val content = Modifier.fillMaxSize().clip(RectangleShape)
                                .stableContent(tile, style.border, header, kind == HyprWindow.Music)
                            val selected = showing && focused && state.windowMenuId == null
                            when (kind) {
                                HyprWindow.Terminal -> HyprTerminal(runtime, state, id, active, selected, content)
                                HyprWindow.Files -> HyprFiles(runtime, state, id, active, selected, content)
                                HyprWindow.Music -> HyprMusic(runtime, state, id, active, selected, content)
                            }
                        }
                    }
                }
            }
        }
        for ((index, handle) in plan.handles.withIndex()) key(handle.primary) {
            WindowDivider(state, handle, interaction, index, motion, effect, change = { ratio, end ->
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

private fun Modifier.stableContent(tile: WindowBox, border: Int, header: Boolean, center: Boolean) =
    layout { measurable, constraints ->
        val padding = 2 * border.dp.roundToPx()
        val title = if (header) maxOf(40f, 20f * fontScale + 12f).dp.roundToPx() else 0
        val width = (tile.width - padding).coerceAtLeast(1)
        val height = (tile.height - padding - title).coerceAtLeast(1)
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
private fun Modifier.ownsWindowGesture(state: LauncherState, modal: Boolean = false, focus: () -> Unit): Modifier {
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
        Spacer(grip.graphicsLayer {
            val grow = press.value * strength
            scaleX = 1f + grow * if (horizontal) .30f else .80f
            scaleY = 1f + grow * if (horizontal) .80f else .30f
        }.background(if (held) ink.accent else ink.text.copy(alpha = .8f), RoundedCornerShape(2.dp)))
    }
}
