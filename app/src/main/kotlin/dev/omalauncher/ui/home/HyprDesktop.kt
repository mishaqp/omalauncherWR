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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import dev.omalauncher.widgets.TileContent
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.draw.drawBehind
import kotlin.math.roundToInt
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
    val currentScene by rememberUpdatedState(scene)
    val wallpaper = state.windowWallpaperId == id
    val ink = remember(scene.style) { windowInk(scene.style) }
    val density = LocalDensity.current
    val linuxTyping = active && runtime.terminals.linuxInput
    val app = runtime.androidWindows.tile(id, scene.focus)
    val androidTyping = active && !menu && app?.live == true &&
        !runtime.terminals.typing && WindowInsets.imeAnimationTarget.getBottom(density) > 0
    val owlTyping = active && !menu && hyprOwlTyping(runtime, scene)
    val typing = linuxTyping || androidTyping || owlTyping || active && runtime.windowSessions.typing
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
        state.pulled == null && state.drawerClosed && runtime.widgets.openScreen == null
    fun update(next: HyprLayout) {
        if (!active || state.homeMoving() || scene == next) return
        if (next.focus != scene.focus || next.focus in next.hidden) runtime.windowSessions.blur(scene)
        if (next.focus != runtime.wm.tile?.kind && runtime.terminals.linuxInput) runtime.terminals.deactivate()
        save(next)
    }
    fun open(which: WindowPanel) {
        if (available && !state.homeMoving()) {
            runtime.windowSessions.blur(currentScene)
            if (runtime.terminals.linuxInput) runtime.terminals.deactivate()
            panel = which
            state.windowMenuId = id
        }
    }
    DisposableEffect(id, active) {
        onDispose {
            runtime.windowSessions.blur(currentScene)
            if (state.windowMenuId == id) state.windowMenuId = null
            if (state.windowWallpaperId == id) state.windowWallpaperId = null
        }
    }
    BackHandler(enabled = available && (wallpaper || scene.zoom != null) && !typing) {
        if (wallpaper) state.windowWallpaperId = null else update(scene.copy(zoom = null))
    }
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
                if (scene.dock && !tight && !typing) {
                    HyprDock(runtime, state, scene, available) { update(it) }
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
    val tracks = List(HyprWindow.entries.size - 1) { WindowFrame() }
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
    val android = runtime.androidWindows.tile(id, scene.focus)
    val typingWindow = when {
        linux != null && runtime.terminals.linuxInput -> linux.kind
        android != null -> android.kind
        else -> scene.focus ?: HyprWindow.Terminal
    }
    BoxWithConstraints(Modifier.fillMaxSize().clip(RectangleShape).onPlaced { interaction.viewport = it }) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        fun layoutFor(layout: HyprLayout) =
            windowPlan(layout, w, h, density.density, density.fontScale, keyboard, w > h && !keyboard, typingWindow)
        val wallpaper = state.windowWallpaperId == id
        val plan = remember(scene, w, h, density, keyboard, typingWindow, wallpaper) {
            val result = if (wallpaper) WindowPlan() else layoutFor(scene)
            if (result.switcher && !keyboard && BarModule.Windows !in scene.visibleBarModules() &&
                h >= with(density) { 118.dp.roundToPx() }) {
                val strip = with(density) { 44.dp.roundToPx() }
                result.copy(tiles = result.tiles.mapValues { WindowBox(0, strip, w, h - strip) })
            } else result
        }
        val desks = runtime.widgets.layout.desks()
        val left = remember(desks, id) { adjacentDesktop(desks, id, -1) }
        val right = remember(desks, id) { adjacentDesktop(desks, id, 1) }
        val edge = with(density) { 20.dp.toPx() }
        fun target(x: Float) = when {
            x < edge -> left
            x > w - edge -> right
            else -> null
        }
        val transfer by remember(interaction, left, right, w, edge) {
            derivedStateOf { interaction.drag?.let { target(it.position.x) } }
        }
        if (scene.icons.isNotEmpty()) DeskIcons(runtime, state, scene, available, save)
        val targetZone by remember(plan, interaction, w, h, density, left, right) {
            derivedStateOf(structuralEqualityPolicy()) {
                interaction.drag?.let { drag ->
                    val pointer = drag.position
                    if (target(pointer.x) != null) null
                    else plan.snapTarget(drag.kind, pointer.x, pointer.y, w, h, density.density)
                }
            }
        }
        val drop by remember(scene, plan, interaction, w, h, density, keyboard, typingWindow, left, right) {
            derivedStateOf {
                val source = interaction.drag?.kind
                val zone = targetZone
                if (source != null && zone != null) plan.proposal(scene, source, zone, ::layoutFor) else null
            }
        }
        if (plan.switcher && plan.tiles.values.first().y > 0) {
            WindowSwitcher(runtime, state, scene, plan.tiles.keys.first(), available, save)
        }
        if (wallpaper && scene.visible.isNotEmpty()) {
            Row(Modifier.align(Alignment.BottomCenter).clip(RoundedCornerShape(14.dp)).background(ink.surface)
                .ownsWindowGesture(state) {}.clickable(role = Role.Button) { state.windowWallpaperId = null }
                .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                WindowGlyph(WindowIcon.Grid, ink.accent)
                Spacer(Modifier.width(8.dp))
                BasicText(stringResource(R.string.windows_name), style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = ink.text))
            }
        }
        if (scene.visible.isEmpty() && scene.icons.isEmpty()) {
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
                val spec = scene.spec(kind)
                val floating = kind in plan.floating
                val focused = scene.focus == kind
                val zoomed = scene.zoom == kind
                val dragging = interaction.drag?.kind == kind
                val dropping = targetZone?.neighbor == kind && drop != null
                val bounds = frame.bounds(tile, motion, effect) {
                    interaction.drag?.takeIf { it.kind == kind }?.bounds ?: interaction.preview?.tiles?.get(kind)?.rect()
                }
                val focus = motionLevel(focused || dropping || dragging, motion, MotionEffect.Focus)
                val lift = motionLevel(dragging, motion, MotionEffect.Drag)
                val hint = dragging && drop != null
                val transition = if (effect == MotionEffect.Zoom) effect else if (showing) MotionEffect.Open else MotionEffect.Close
                val pop = motion.amount(transition)
                val depth = motion.amount(MotionEffect.Drag)
                val stack = when {
                    dragging -> 7f
                    !showing -> -1f
                    floating -> if (focused) 6f else 4f + scene.order.indexOf(kind) * .1f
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
                            alpha = visibility * if (hint) .54f else (1f - .11f * rise)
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
                            val embedded = runtime.androidWindows.tile(id, kind)
                            fun menu() {
                                if (!focused) save(scene.show(kind))
                                open(WindowPanel.Menu)
                            }
                            if (header > 0.dp) {
                                val move = if (!available || !showing || zoomed ||
                                    (plan.tiles.size == 1 && !floating && left == null && right == null)) Modifier else Modifier.dragWindow(
                                    interaction, kind, frame, plan,
                                    end = { position ->
                                        val bounds = interaction.drag?.bounds
                                        val proposal = if (position != null) drop else null
                                        interaction.finishDrag()
                                        if (position != null) {
                                            val destination = target(position.x)
                                            when {
                                                destination != null -> state.transferTile(runtime, scene, kind, destination)
                                                proposal != null -> save(proposal.scene)
                                                floating && bounds != null -> {
                                                    val moved = tile.copy(x = bounds.left.roundToInt(), y = bounds.top.roundToInt())
                                                        .clamped(w, h, density.density).normalized(w, h)
                                                    save(scene.show(kind).edit(kind, spec.copy(floating = moved)))
                                                }
                                            }
                                        }
                                    },
                                )
                                WindowHeader(
                                    kind, spec, focused, zoomed, style, header,
                                    tile.width / density.density - 2f * border.value, scene.visible.size > 1 || zoomed || floating,
                                    onZoom = { save(scene.toggle(kind)) },
                                    onHide = { if (showing && available) save(scene.closeTile(kind)) },
                                    menu = { menu() },
                                    modifier = move,
                                    linuxTitle = if (linux != null && linux.kind == kind) runtime.linuxTitle(linux) else null,
                                    appTitle = embedded?.label,
                                    owlTitle = if (embedded == null && linux?.kind != kind) hyprOwlTitle(runtime, spec) else null,
                                    appBack = embedded?.takeIf { it.live }?.let { app ->
                                        { runtime.androidWindows.back(app) }
                                    } ?: if (embedded == null && linux?.kind != kind) hyprOwlBack(runtime, spec) else null,
                                )
                            }
                            val content = Modifier.fillMaxSize().padding(padding).clip(RectangleShape)
                                .stableContent(tile, border, padding, header, linux?.kind == kind || spec.content == TileContent.Music)
                            val selected = showing && focused && state.windowMenuId == null
                            if (kind in scene.order) key(spec.uid) {
                                when {
                                    embedded != null -> HyprAndroid(runtime, embedded, active && showing, available, selected, keyboard, content) {
                                        if (runtime.terminals.typing) runtime.terminals.deactivate()
                                        if (!focused) save(scene.show(kind))
                                    }
                                    linux != null && linux.kind == kind -> HyprLinux(runtime, linux, active && showing, available && showing, content) {
                                        if (!focused) save(scene.show(kind))
                                    }
                                    else -> when (spec.content) {
                                        TileContent.Terminal -> HyprTerminal(runtime, state, scene.sessionKey(kind), active && showing, selected, content)
                                        TileContent.Files -> HyprFiles(runtime, state, scene.sessionKey(kind), active && showing, selected, content)
                                        TileContent.Music -> {
                                            val more by rememberUpdatedState { menu() }
                                            val hold = if (available && showing) Modifier.pointerInput(id) {
                                                detectTapGestures(onLongPress = { more() })
                                            } else Modifier
                                            HyprMusic(runtime, state, spec.uid, active && showing, selected, content.then(hold))
                                        }
                                        TileContent.Android, TileContent.Linux -> GuestSlot(runtime, scene, kind, content, available && showing) { menu() }
                                        else -> HyprContent(runtime, state, spec, active && showing, selected, content)
                                    }
                                }
                            }
                        }
                    }
                    if (floating && showing && available && !keyboard) {
                        ResizeCorner(kind, tile, state, interaction, Modifier.align(Alignment.BottomEnd), w, h) { next ->
                            save(scene.show(kind).edit(kind, spec.copy(floating = next.normalized(w, h))))
                        }
                    }
                }
            }
        }
        for ((index, handle) in plan.handles.withIndex()) key(index, handle.horizontal) {
            WindowDivider(state, plan, interaction, index, motion, effect, style.decorated, change = { ratio, end ->
                val next = handle.resize(scene, ratio)
                if (end) {
                    interaction.finishResize()
                    if (next != scene) save(next)
                } else interaction.preview = if (next === scene) plan else layoutFor(next)
            })
        }
        if (interaction.drag != null) {
            val pages = runtime.widgets.pages
            fun number(item: Pair<Int, String>) = pages.indexOf(item.first) + 1
            if (left != null) DeskEdge(number(left), transfer == left, Modifier.align(Alignment.CenterStart))
            if (right != null) DeskEdge(number(right), transfer == right, Modifier.align(Alignment.CenterEnd))
        }
        val proposed = drop
        val source = interaction.drag?.kind
        if (source != null && proposed != null) {
            val accent = ink.accent
            for ((slot, box) in proposed.plan.tiles) key(slot) {
                val main = source == slot
                if (!main && (proposed.swap || box == plan.tiles[slot])) continue
                val rect = box.rect()
                Box(
                    Modifier.zIndex(if (main) 9f else 8f).windowRect { rect }.testTag("window_drop_$slot")
                        .background(accent.copy(alpha = if (main) .22f else .05f), shape)
                        .border(if (main) 2.dp else 1.dp, if (main) accent else accent.copy(alpha = .7f), shape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (main) Box(Modifier.size(42.dp).background(accent, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                        WindowGlyph(if (proposed.swap) WindowIcon.Swap else WindowIcon.Grid, ink.surface, Modifier.size(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun WindowSwitcher(
    runtime: Runtime,
    state: LauncherState,
    scene: HyprLayout,
    chosen: HyprWindow,
    available: Boolean,
    save: (HyprLayout) -> Unit,
) {
    val ink = LocalWindowInk.current
    Row(Modifier.fillMaxWidth().height(40.dp).horizontalScroll(rememberScrollState()).ownsWindowGesture(state) {},
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
        for (slot in scene.visible) key(slot) {
            val spec = scene.spec(slot)
            val label = runtime.androidWindows.tile(scene.id, slot)?.label
                ?: runtime.wm.tile?.takeIf { it.pageId == scene.id && it.kind == slot }?.let { runtime.linuxTitle(it) }
                ?: hyprOwlTitle(runtime, spec) ?: stringResource(spec.content.title)
            val current = slot == chosen
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp))
                .background(if (current) ink.accent else ink.surface)
                .testTag("window_switch_$slot").semantics { contentDescription = label; selected = current }
                .clickable(enabled = available, role = Role.Tab) { save(scene.show(slot)) },
                contentAlignment = Alignment.Center) {
                WindowGlyph(spec.content.icon, if (current) ink.surface else ink.text)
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
    plan: WindowPlan,
    end: (Offset?) -> Unit,
): Modifier {
    val onEnd by rememberUpdatedState(end)
    val title = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onPlaced { title[0] = it }.pointerInput(interaction, kind, plan) {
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
                        if (!change.pressed && (point - anchor).getDistance() >= .5f) release = point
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
    plan: WindowPlan,
    interaction: TileInteraction,
    index: Int,
    motion: HyprMotion,
    effect: MotionEffect,
    decorated: Boolean,
    change: (Float, Boolean) -> Unit,
) {
    val handle = plan.handles[index]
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
    val tag = when (index) { 0 -> "window_split_primary"; 1 -> "window_split_secondary"; else -> "window_split_$index" }
    var held by remember { mutableStateOf(false) }
    val press = motionLevel(held, motion, MotionEffect.Resize)
    fun Modifier.adjust() = pointerInput(plan, index, interaction) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            state.windowPointer = down.id
            down.consume()
            val track = frame.current()
            val motionOffset = if (horizontal) track.top - handle.track.y else track.left - handle.track.x
            var delta = 0f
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
                    if (moved) update(handle.gestureRatio(delta, motionOffset, ended), ended)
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

internal fun LauncherState.transferTile(
    runtime: dev.omalauncher.Runtime,
    scene: HyprLayout,
    slot: HyprWindow,
    target: Pair<Int, String>,
): Boolean {
    if (homeMoving() || !runtime.widgets.transferWindow(scene.id, slot, target.second)) return false
    windowMenuId = null
    windowWallpaperId = null
    requestedPage = target.first
    return true
}

@Composable
private fun ResizeCorner(
    slot: HyprWindow,
    tile: WindowBox,
    state: LauncherState,
    interaction: TileInteraction,
    modifier: Modifier,
    width: Int,
    height: Int,
    save: (WindowBox) -> Unit,
) {
    val ink = LocalWindowInk.current
    val change by rememberUpdatedState(save)
    val description = stringResource(R.string.window_resize)
    val viewport = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Spacer(modifier.size(32.dp).testTag("window_corner_$slot").onPlaced { viewport[0] = it }
        .semantics { contentDescription = description }
        .pointerInput(slot, width, height, tile) {
            fun location(position: Offset): Offset? {
                val corner = viewport[0]?.takeIf { it.isAttached } ?: return null
                return interaction.viewport?.takeIf { it.isAttached }?.localPositionOf(corner, position)
            }
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (interaction.drag != null || interaction.preview != null) return@awaitEachGesture
                val initial = location(down.position) ?: return@awaitEachGesture
                state.windowPointer = down.id
                down.consume()
                var end: WindowBox? = null
                try {
                    while (true) {
                        val point = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()
                            ?.takeIf { it.id == down.id && !it.isConsumed } ?: break
                        val delta = (location(point.position) ?: break) - initial
                        point.consume()
                        val size = tile.resized(delta.x, delta.y, width, height, density)
                        interaction.preview = WindowPlan(mapOf(slot to size))
                        if (!point.pressed) {
                            end = size
                            break
                        }
                    }
                } finally {
                    interaction.finishResize()
                }
                end?.takeIf { it != tile }?.let(change)
            }
        }.drawBehind {
            val edge = size.width - 6.dp.toPx()
            for (i in listOf(6.dp, 11.dp)) {
                drawLine(ink.accent, Offset(edge, edge - i.toPx()), Offset(edge - i.toPx(), edge), 1.8.dp.toPx(), StrokeCap.Round)
            }
        })
}

@Composable
private fun DeskEdge(page: Int, over: Boolean, modifier: Modifier) {
    val ink = LocalWindowInk.current
    Box(modifier.zIndex(8f).size(28.dp, 68.dp).background(if (over) ink.accent else ink.surface, RoundedCornerShape(8.dp))
        .border(1.dp, ink.accent, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        BasicText(page.toString(), style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp,
            color = if (over) ink.surface else ink.text))
    }
}

@Composable
private fun GuestSlot(
    runtime: Runtime,
    scene: HyprLayout,
    slot: HyprWindow,
    modifier: Modifier,
    enabled: Boolean,
    menu: () -> Unit,
) {
    val spec = scene.spec(slot)
    val component = remember(spec.value) { android.content.ComponentName.unflattenFromString(spec.value) }
    val app = component?.let { runtime.androidApps.byKey[dev.omalauncher.apps.androidAppKey(it, null)] }
    val ink = LocalWindowInk.current
    val label = app?.label ?: stringResource(R.string.hypr_linux_replace)
    Column(modifier.clickable(enabled = enabled, role = Role.Button) {
        if (app == null || !runtime.androidWindows.settings.enabled ||
            !runtime.androidWindows.open(scene.id, slot, app.component, app.label)
        ) menu() else if (scene.focus != slot) runtime.widgets.saveHyprland(scene.show(slot))
    }.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        val image = app?.let { runtime.androidApps.icons[it.key] }
        if (image != null) androidx.compose.foundation.Image(image, null, Modifier.size(32.dp))
        else WindowGlyph(WindowIcon.Add, ink.accent, Modifier.size(22.dp))
        Spacer(Modifier.height(6.dp))
        BasicText(label, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = ink.text), maxLines = 2)
    }
}
