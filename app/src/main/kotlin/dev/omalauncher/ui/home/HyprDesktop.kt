package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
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
import kotlin.math.roundToInt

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
    val motion = if (reducedMotion() || !active || typing) 0 else 240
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

private data class WindowDrag(val kind: HyprWindow, val position: Offset)

@Composable
private fun WindowTiles(
    runtime: Runtime,
    state: LauncherState,
    scene: HyprLayout,
    active: Boolean,
    available: Boolean,
    keyboard: Boolean,
    tight: Boolean,
    motion: Int,
    open: (WindowPanel) -> Unit,
    save: (HyprLayout) -> Unit,
) {
    val id = scene.id
    val ink = LocalWindowInk.current
    val density = LocalDensity.current
    val style = scene.style
    val shape = RoundedCornerShape(style.radius.dp)
    val focusBorder = remember(ink) {
        Brush.linearGradient(listOf(ink.accent, lerp(ink.accent, Color(0xff7188ff), .54f)))
    }
    BoxWithConstraints(Modifier.fillMaxSize().clip(RectangleShape)) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        var adjusting by remember(w, h, id) { mutableStateOf<HyprLayout?>(null) }
        var drag by remember(w, h, id) { mutableStateOf<WindowDrag?>(null) }
        val plan = windowPlan(adjusting ?: scene, w, h, density.density, density.fontScale, keyboard, w > h && !keyboard)
        val duration = if (adjusting == null) motion else 0
        val drop = drag?.let { plan.dropTarget(it.kind, it.position.x, it.position.y) }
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
        for (kind in HyprWindow.entries) {
            val tile = plan.tiles[kind] ?: continue
            key(kind) {
                val focused = scene.focus == kind
                val zoomed = scene.zoom == kind
                val target = windowBounds(tile, duration)
                val border = when {
                    style.border == 0 -> Modifier
                    focused || drop == kind -> Modifier.border(style.border.dp, focusBorder, shape)
                    else -> Modifier.border(style.border.dp, ink.line, shape)
                }
                Box(
                    Modifier.zIndex(if (focused) 1f else 0f).atBounds(target).testTag("window_$kind")
                        .clip(shape).background(ink.surface.copy(alpha = style.opacity / 100f)).then(border)
                        .ownsWindowGesture(state) { if (!focused && available) save(scene.show(kind)) }
                        .padding(style.border.dp),
                ) {
                    LauncherDirection {
                        Column {
                            if (!tight || tile.height >= 115f * density.density) {
                                val move = if (!available || plan.tiles.size == 1) Modifier else Modifier.dragWindow(
                                    tile, style.border,
                                    moving = { drag = WindowDrag(kind, it) },
                                    end = { position ->
                                        drag = null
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
                                    move = move,
                                )
                            }
                            val content = Modifier.fillMaxSize().clip(RectangleShape)
                            val selected = focused && state.windowMenuId == null
                            when (kind) {
                                HyprWindow.Terminal -> HyprTerminal(runtime, state, id, active, selected, content)
                                HyprWindow.Files -> HyprFiles(runtime, state, id, active, selected, content)
                                HyprWindow.Music -> HyprMusic(runtime, state, id, active, selected, content)
                            }
                        }
                    }
                    if (drop == kind) {
                        Box(Modifier.matchParentSize().background(ink.accent.copy(alpha = .18f)), contentAlignment = Alignment.Center) {
                            WindowGlyph(WindowIcon.Swap, ink.accent, Modifier.size(32.dp))
                        }
                    }
                }
            }
        }
        for (handle in plan.handles) key(handle.primary) {
            WindowDivider(state, handle, duration, change = { ratio, end ->
                val next = if (handle.primary) scene.copy(primary = ratio) else scene.copy(secondary = ratio)
                adjusting = if (end) null else next
                if (end) save(next)
            }, cancel = { adjusting = null })
        }
        drag?.let { point ->
            Box(
                Modifier.zIndex(4f).offset {
                    IntOffset((point.position.x - 22.dp.toPx()).roundToInt(), (point.position.y - 60.dp.toPx()).roundToInt())
                }.size(44.dp).background(ink.accent, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center,
            ) { WindowGlyph(point.kind.icon, ink.surface, Modifier.size(22.dp)) }
        }
    }
}

@Composable
private fun Modifier.dragWindow(
    tile: WindowBox,
    border: Int,
    moving: (Offset) -> Unit,
    end: (Offset?) -> Unit,
): Modifier {
    val onMove by rememberUpdatedState(moving)
    val onEnd by rememberUpdatedState(end)
    val direction = LocalLayoutDirection.current
    return pointerInput(tile, border, direction) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val padding = border.dp.roundToPx()
            val left = if (direction == LayoutDirection.Rtl) tile.width - size.width - padding else padding
            val origin = Offset((tile.x + left).toFloat(), (tile.y + padding).toFloat())
            var movingTitle = false
            var release: Offset? = null
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull { it.id == down.id } ?: break
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) movingTitle = true
                    if (movingTitle) {
                        change.consume()
                        if (change.pressed) onMove(origin + change.position) else release = origin + change.position
                    }
                    if (!change.pressed) break
                }
            } finally {
                if (movingTitle) onEnd(release)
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
                if (!change.pressed && !moved && event.changes.size == 1) onTap()
                awaitPointerEvent(PointerEventPass.Main)
                if (moved && (modal || vertical) && change.pressed) change.consume()
            } while (event.changes.any { it.pressed })
        }
    }
}

private val boundsConverter = TwoWayConverter<WindowBox, AnimationVector4D>(
    { AnimationVector4D(it.x.toFloat(), it.y.toFloat(), it.width.toFloat(), it.height.toFloat()) },
    { WindowBox(it.v1.roundToInt(), it.v2.roundToInt(), it.v3.roundToInt().coerceAtLeast(1), it.v4.roundToInt().coerceAtLeast(1)) },
)

@Composable
private fun windowBounds(target: WindowBox, duration: Int): () -> WindowBox {
    val animation = remember { Animatable(target, boundsConverter) }
    LaunchedEffect(target, duration) {
        if (duration == 0) animation.snapTo(target)
        else {
            val easing = CubicBezierEasing(.2f, .82f, .22f, 1f)
            animation.animateTo(target, tween(durationMillis = duration, easing = easing))
        }
    }
    return { if (duration == 0) target else animation.value }
}

private fun Modifier.atBounds(bounds: () -> WindowBox) =
    offset { val box = bounds(); IntOffset(box.x,box.y) }.layout { measurable, constraints ->
        val rect = bounds()
        val w = rect.width.coerceIn(0,constraints.maxWidth)
        val h = rect.height.coerceIn(0,constraints.maxHeight)
        val child = measurable.measure(Constraints.fixed(w,h))
        layout(w,h) { child.place(0,0) }
    }

@Composable
private fun WindowDivider(
    state: LauncherState,
    handle: WindowHandle,
    duration: Int,
    change: (Float, Boolean) -> Unit,
    cancel: () -> Unit,
) {
    val current by rememberUpdatedState(handle)
    val update by rememberUpdatedState(change)
    val onCancel by rememberUpdatedState(cancel)
    val box = windowBounds(handle.track,duration)
    val horizontal = handle.horizontal
    val name = stringResource(R.string.window_resize)
    val grip = if (horizontal) Modifier.size(width = 32.dp, height = 2.dp) else Modifier.size(width = 2.dp, height = 30.dp)
    val hit = with(LocalDensity.current) { 24.dp.roundToPx() }
    val span = with(LocalDensity.current) { 90.dp.roundToPx() }
    val tag = if (handle.primary) "window_split_primary" else "window_split_secondary"
    fun Modifier.adjust() = pointerInput(handle.primary, horizontal) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            state.windowPointer = down.id
            down.consume()
            val initial = current
            var delta = 0f
            var ended = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val move = event.changes.singleOrNull { it.id == down.id } ?: break
                    val distance = move.position - move.previousPosition
                    delta += if (horizontal) distance.y else distance.x
                    move.consume()
                    ended = !move.pressed
                    if (ended && delta == 0f) onCancel() else update(initial.ratio(delta), ended)
                    if (ended) break
                }
            } finally { if (!ended) onCancel() }
        }
    }
    Spacer(Modifier.zIndex(2f).atBounds(box).adjust())
    Box(
        Modifier.zIndex(3f).atBounds {
            val r = box()
            if (horizontal) WindowBox(r.x + (r.width - span) / 2,r.y + (r.height - hit) / 2,span,hit)
            else WindowBox(r.x + (r.width - hit) / 2,r.y + (r.height - span) / 2,hit,span)
        }.testTag(tag).semantics {
            contentDescription = name
            progressBarRangeInfo = ProgressBarRangeInfo(handle.ratio(0f), handle.range)
            setProgress { update(it.coerceIn(handle.range),true); true }
        }.adjust(),
        contentAlignment = Alignment.Center,
    ) { Spacer(grip.background(LocalWindowInk.current.text.copy(alpha = .8f), RoundedCornerShape(2.dp))) }
}
