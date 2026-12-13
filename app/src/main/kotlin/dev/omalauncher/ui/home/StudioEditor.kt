package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.widgets.render.LocalLongPressClaim
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

internal data class StudioRequest(val target: StudioTarget, val select: String? = null)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StudioSurface(
    runtime: Runtime, state: LauncherState, target: StudioTarget, layout: StudioLayout, editing: Boolean,
    content: @Composable BoxScope.(StudioArea, StudioArea) -> Unit,
) {
    LeftToRight {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout))
                .padding(4.dp),
        ) {
            val scale = LocalDensity.current.density
            val full = remember(constraints, scale) { StudioArea(constraints.maxWidth, constraints.maxHeight, scale) }
            val bars = full.bars(layout, runtime.dockActive)
            val area = remember(full, bars) { full.above(bars) }
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (area.width > 0 && area.height > 0) content(area, full)
                }
                if (bars.now || bars.dock) LauncherDirection {
                    if (bars.now) NowStrip(runtime, state, target = target, preview = editing)
                    if (bars.dock) FavoriteDock(runtime, state, interactive = !editing)
                }
            }
        }
    }
}

private fun Modifier.studioSlot(area: StudioArea, pin: StudioPin) = offset {
    val radius = STUDIO_SLOT.dp.toPx() / 2
    IntOffset((pin.x * area.width - radius).roundToInt(), (pin.y * area.height - radius).roundToInt())
}.size(STUDIO_SLOT.dp)

@Composable
internal fun StudioShortcuts(runtime: Runtime, state: LauncherState, target: StudioTarget) {
    val saved = state.studioPages[target]
    if (saved == null) {
        LaunchedEffect(target) {
            try {
                val record = runtime.studio.load(target)
                if (state.studioPages[target] == null) state.studioPages[target] = record
            } catch (_: IOException) {
                state.studioPages[target] = StudioRecord()
            }
        }
        return
    }
    val pins = saved.current.pins
    if (state.studio?.target == target || (pins.isEmpty() && !saved.current.now && !(saved.current.dock && runtime.dockActive))) return
    StudioSurface(runtime, state, target, saved.current, editing = false) { area, _ ->
        for (pin in remember(pins, area) { area.arrange(pins) }) key(pin.key) {
            StudioShortcut(runtime, area, pin) { state.studio = StudioRequest(target, pin.key) }
        }
    }
}

@Composable
private fun StudioShortcut(runtime: Runtime, area: StudioArea, pin: StudioPin, edit: () -> Unit) {
    val app = studioApp(runtime, pin.key) ?: return
    val claim = LocalLongPressClaim.current
    val label = if (app.hasDot) stringResource(R.string.home_app_has_notifications, app.spoken) else app.spoken
    Box(
        Modifier.studioSlot(area, pin).semantics { contentDescription = label }
            .combinedClickable(
                role = Role.Button, onLongClickLabel = stringResource(R.string.studio_menu),
                onLongClick = {
                    claim?.claim()
                    edit()
                },
                onClick = { app.open(runtime) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        StudioAppIcon(runtime, app, pin.size.dp, pin.mono, Modifier.alpha(pin.opacity / 100f))
    }
}

internal class StudioDraft(val base: StudioRecord, initial: String?) {
    var history by mutableStateOf(StudioHistory(base.current))
    val layout get() = history.current
    var selected by mutableStateOf(initial)
    val pin get() = layout.pins.firstOrNull { it.key == selected }
    var alignment by mutableStateOf<StudioAlignment?>(null)
    var picking by mutableStateOf(false)
    var replacing by mutableStateOf(false)
    var preview by mutableStateOf(false)
    var top by mutableStateOf((pin?.y ?: 0f) > .66f)
    var saving by mutableStateOf(false)
    var error by mutableStateOf<Int?>(null)
    var discard by mutableStateOf(false)
    var drag by mutableStateOf<StudioPin?>(null)

    fun beginAlignment() {
        alignment = StudioAlignment(setOfNotNull(pin?.key))
        error = null
    }

    fun applyAlignment(area: StudioArea) {
        val next = alignment?.preview(layout, area) ?: return
        edit(next)
        alignment = null
    }

    fun startDrag(pin: StudioPin): Boolean {
        if (drag != null || saving || preview || picking || discard || alignment != null) return false
        error = null
        selected = pin.key
        drag = pin
        return true
    }

    fun finishDrag(key: String, area: StudioArea? = null, displayed: List<StudioPin> = emptyList()) {
        val moved = drag?.takeIf { it.key == key } ?: return
        drag = null
        if (area != null && area.free(moved, displayed)) {
            edit(layout.update(moved))
            if (moved.y > .66f) top = true else if (moved.y < .34f) top = false
        }
    }

    fun edit(next: StudioLayout) {
        history = history.edit(next)
        error = null
    }

    fun pick(key: String, area: StudioArea, mono: Boolean) {
        picking = false
        val old = pin.takeIf { replacing }
        if (key == old?.key) return
        if (layout.pins.any { it.key == key }) {
            selected = key
            error = R.string.studio_duplicate
            return
        }
        if (old != null) {
            edit(layout.copy(pins = layout.pins.map { if (it.key == old.key) it.copy(key = key) else it }))
        } else {
            val added = area.add(key, area.arrange(layout.pins))
            if (added == null) {
                error = R.string.studio_full
                return
            }
            edit(layout.copy(pins = layout.pins + added.copy(mono = mono)))
        }
        selected = key
    }
}

@Composable
internal fun StudioEditor(runtime: Runtime, state: LauncherState, request: StudioRequest) = key(request) {
    val target = request.target
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf<StudioDraft?>(null) }
    var failed by remember { mutableStateOf(false) }
    fun close() {
        if (state.studio == request) state.studio = null
    }
    LaunchedEffect(target) {
        try {
            val record = runtime.studio.load(target)
            state.studioPages[target] = record
            loaded = StudioDraft(record, request.select)
        } catch (_: IOException) {
            failed = true
        }
    }
    val draft = loaded
    fun currentPage(): Boolean {
        val engine = runtime.widgets
        val owner = engine.layout.owner(engine.itemsOn(engine.activePage))
        return engine.layout.screen == target.screen && owner?.key == target.file && owner.isFace
    }
    fun back() {
        when {
            draft == null -> close()
            draft.saving || draft.drag != null -> Unit
            draft.picking && currentPage() -> draft.picking = false
            draft.preview && currentPage() -> draft.preview = false
            draft.alignment != null && currentPage() -> draft.alignment = null
            draft.layout != draft.base.current -> draft.discard = true
            else -> close()
        }
    }
    BackHandler { back() }
    Box(
        Modifier.fillMaxSize().holdsKeys().pointerInput(draft) {
            detectTapGestures {
                if (draft?.preview == true) draft.preview = false
                else if (draft?.drag == null && draft?.alignment == null) draft?.selected = null
            }
        },
    ) {
        val changed = !currentPage()
        if (draft == null || changed) {
            if (failed || changed) BasicText(
                stringResource(if (changed) R.string.studio_changed else R.string.studio_load_failed),
                Modifier.align(Alignment.Center).background(Palette.background).clickable { back() }.padding(16.dp),
                style = Mono.copy(color = Palette.red),
            )
            return@Box
        }
        StudioSurface(runtime, state, target, draft.layout, editing = true) { area, full ->
            val pending = remember(area, draft.layout, draft.alignment) { draft.alignment?.preview(draft.layout, area) }
            val pins = (pending ?: draft.layout).pins
            val displayed = remember(area, pins) { area.arrange(pins) }
            if (draft.layout.snap && !draft.preview) StudioGrid(area)
            for (pin in displayed) key(pin.key) {
                StudioEditablePin(runtime, draft, area, displayed, pin)
            }
            LauncherDirection {
                StudioToolbar(runtime, draft, area, full, pending, ::back) {
                    if (draft.saving || draft.drag != null) return@StudioToolbar
                    if (!currentPage()) {
                        draft.error = R.string.studio_changed
                        return@StudioToolbar
                    }
                    val layout = draft.layout
                    draft.saving = true
                    scope.launch {
                        try {
                            state.studioPages[target] = runtime.studio.save(target, draft.base, layout)
                            close()
                        } catch (_: StudioConflict) {
                            draft.error = R.string.studio_changed
                        } catch (_: IOException) {
                            draft.error = R.string.studio_failed
                        } finally {
                            draft.saving = false
                        }
                    }
                }
            }
        }
        if (draft.saving) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures {} })
    }
    if (draft != null && draft.discard) {
        ConfirmDialog(
            stringResource(R.string.studio_discard), stringResource(R.string.editor_save_confirm_message),
            stringResource(R.string.studio_discard_action), { draft.discard = false }, onConfirm = ::close,
        )
    }
}

@Composable
private fun StudioGrid(area: StudioArea) {
    val dot = Palette.accent
    Canvas(Modifier.fillMaxSize()) {
        for (row in 0 until area.rows) for (column in 0 until area.columns) {
            val center = Offset(size.width * (column + .5f) / area.columns, size.height * (row + .5f) / area.rows)
            drawCircle(Color.Black.copy(alpha = .45f), 2.dp.toPx(), center)
            drawCircle(dot, 1.3.dp.toPx(), center)
        }
    }
}

@Composable
private fun StudioEditablePin(
    runtime: Runtime, draft: StudioDraft, area: StudioArea, displayed: List<StudioPin>, pin: StudioPin,
) {
    val app = studioApp(runtime, pin.key)
    if (draft.preview && app == null) return
    val label = app?.spoken ?: stringResource(R.string.studio_missing)
    val dragging = draft.drag?.key == pin.key
    val at = if (dragging) draft.drag ?: pin else pin
    val group = draft.alignment
    val highlighted = if (group == null) draft.selected == pin.key else pin.key in group.keys
    val stroke = when {
        dragging && !area.free(at, displayed) -> Palette.red
        highlighted -> Palette.accent
        else -> Palette.foreground.copy(alpha = .42f)
    }
    val touch = if (group != null) {
        Modifier.toggleable(highlighted, role = Role.Checkbox) { draft.alignment = group.toggle(pin.key) }
    } else Modifier
        .pointerInput(area, pin, displayed, draft.layout.snap) {
            var delta = Offset.Zero
            var active = false
            try {
                detectDragGestures(
                    onDragStart = {
                        delta = Offset.Zero
                        active = draft.startDrag(pin)
                    },
                    onDragCancel = { draft.finishDrag(pin.key) },
                    onDragEnd = { if (active) draft.finishDrag(pin.key, area, displayed) },
                ) { change, amount ->
                    if (active && draft.drag?.key == pin.key) {
                        change.consume()
                        delta += amount
                        draft.drag = area.position(pin, pin.x + delta.x / area.width, pin.y + delta.y / area.height, draft.layout.snap)
                    }
                }
            } finally {
                draft.finishDrag(pin.key)
            }
        }
        .clickable { if (draft.drag == null) draft.selected = pin.key }
    val edit = if (draft.preview || draft.saving) Modifier else Modifier
        .frame(if (highlighted) 2.dp else 1.dp, stroke, Palette.background.copy(alpha = .4f), radius = 14.dp)
        .semantics { contentDescription = label }
        .then(touch)
    Box(Modifier.studioSlot(area, at).zIndex(if (dragging) 1f else 0f).then(edit), contentAlignment = Alignment.Center) {
        if (app != null) StudioAppIcon(runtime, app, pin.size.dp, pin.mono, Modifier.alpha(pin.opacity / 100f))
        else BasicText("?", style = Mono.copy(color = Palette.muted))
        if (group != null && highlighted) {
            val ink = Palette.background
            Canvas(Modifier.align(Alignment.TopEnd).size(18.dp)) {
                drawCircle(stroke)
                val join = Offset(size.width * .42f, size.height * .68f)
                drawLine(ink, Offset(size.width * .22f, size.height * .46f), join, 2.dp.toPx())
                drawLine(ink, join, Offset(size.width * .78f, size.height * .3f), 2.dp.toPx())
            }
        }
    }
}
