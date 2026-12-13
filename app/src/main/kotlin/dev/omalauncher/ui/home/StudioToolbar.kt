package dev.omalauncher.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame

@Composable
internal fun BoxScope.StudioToolbar(
    runtime: Runtime, draft: StudioDraft, area: StudioArea, full: StudioArea, pending: StudioLayout?, close: () -> Unit, save: () -> Unit,
) {
    if (draft.preview || draft.drag != null) return
    if (draft.picking) {
        StudioAppPicker(runtime, { draft.pick(it, area, LauncherStyle.monochromeIcons) }, { draft.picking = false })
        return
    }
    val layout = draft.layout
    val dock = layout.dock && runtime.dockActive
    val fitsDock = full.fitsBars(layout.pins.size, dock = true, now = layout.now)
    val fitsNow = full.fitsBars(layout.pins.size, dock = dock, now = true)
    val pin = draft.pin
    val app = pin?.takeIf { draft.alignment == null }?.let { studioApp(runtime, it.key) }
    val title = when {
        pin == null -> R.string.studio_title
        app == null -> R.string.studio_missing
        else -> null
    }
    Column(
        Modifier.align(if (draft.top) Alignment.TopCenter else Alignment.BottomCenter)
            .widthIn(max = ReadingWidth).fillMaxWidth().padding(6.dp)
            .frame(1.dp, Palette.border, Palette.background.copy(alpha = .97f), radius = 20.dp)
            .pointerInput(Unit) { detectTapGestures {} }
            .verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        val group = draft.alignment
        if (group != null) {
            StudioAlignmentTools(draft, group, area, pending != null, close)
            return@Column
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StudioIcon(Icons.Close, R.string.files_cancel, enabled = !draft.saving, onClick = close)
            BasicText(
                title?.let { stringResource(it) } ?: app?.spoken.orEmpty(), Modifier.weight(1f),
                style = Mono.copy(fontSize = TextSize.Body), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            StudioIcon(Icons.Undo, R.string.editor_key_undo, draft.history.canUndo) {
                draft.history = draft.history.undo()
                draft.error = null
            }
            StudioIcon(Icons.Redo, R.string.editor_key_redo, draft.history.canRedo) {
                draft.history = draft.history.redo()
                draft.error = null
            }
            StudioButton(stringResource(R.string.editor_save), primary = true, enabled = !draft.saving, onClick = save)
        }
        val error = draft.error ?: R.string.studio_too_small.takeIf {
            layout.pins.size > area.capacity || dock && !fitsDock || layout.now && !fitsNow
        }
        if (error != null || layout.pins.isEmpty()) {
            BasicText(
                stringResource(error ?: R.string.studio_hint), Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                style = Mono.copy(fontSize = TextSize.Body, color = if (error != null) Palette.red else Palette.muted),
            )
        }
        if (pin != null) key(pin.key) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                StudioButton(stringResource(R.string.studio_size) + " " + pin.size) {
                    draft.edit(layout.update(pin.copy(size = if (pin.size >= 56) 24 else (pin.size + 8).coerceAtMost(56))))
                }
                StudioButton(stringResource(if (pin.mono) R.string.style_monochrome else R.string.studio_color)) {
                    draft.edit(layout.update(pin.copy(mono = !pin.mono)))
                }
                StudioButton(stringResource(R.string.studio_opacity) + " " + pin.opacity + "%") {
                    draft.edit(layout.update(pin.copy(opacity = if (pin.opacity <= 40) 100 else (pin.opacity - 15).coerceAtLeast(40))))
                }
                StudioButton(stringResource(R.string.style_replace)) {
                    draft.replacing = true
                    draft.picking = true
                }
                StudioButton(stringResource(R.string.home_remove), danger = true) {
                    draft.edit(layout.copy(pins = layout.pins - pin))
                    draft.selected = null
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            StudioButton(stringResource(R.string.studio_add), primary = true, icon = Icons.Plus) {
                draft.replacing = false
                draft.picking = true
            }
            Row(
                Modifier.weight(1f).padding(start = 6.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                StudioButton(stringResource(R.string.studio_snap), active = layout.snap) { draft.edit(layout.copy(snap = !layout.snap)) }
                if (layout.pins.size >= 2) {
                    StudioButton(
                        stringResource(R.string.studio_group_align), enabled = layout.pins.size <= area.capacity, onClick = draft::beginAlignment,
                    )
                }
                if (runtime.dockActive || layout.dock) {
                    StudioButton(stringResource(R.string.dock_face), active = layout.dock, enabled = layout.dock || fitsDock) {
                        draft.edit(layout.copy(dock = !layout.dock))
                    }
                }
                StudioButton(stringResource(R.string.now_face), active = layout.now, enabled = layout.now || fitsNow) {
                    draft.edit(layout.copy(now = !layout.now))
                }
                if (layout.pins.isNotEmpty() || dock || layout.now) {
                    StudioButton(stringResource(R.string.style_preview)) { draft.preview = true }
                    if (layout.pins.isNotEmpty() && layout.pins.size <= area.columns) {
                        StudioButton(stringResource(R.string.studio_align)) {
                            draft.edit(layout.copy(pins = area.dock(layout.pins)))
                            draft.top = true
                        }
                    }
                }
                draft.base.previous?.let { old ->
                    StudioButton(stringResource(R.string.studio_restore)) {
                        draft.edit(old)
                        draft.selected = null
                    }
                }
            }
            StudioIcon(Icons.Chevron, R.string.studio_move_bar, turn = if (draft.top) 0f else 180f) { draft.top = !draft.top }
        }
    }
}

@Composable
private fun StudioAlignmentTools(
    draft: StudioDraft, group: StudioAlignment, area: StudioArea, ready: Boolean, cancel: () -> Unit,
) {
    val pins = draft.layout.pins
    val fits = pins.size <= area.capacity
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        StudioIcon(Icons.Close, R.string.files_cancel, onClick = cancel)
        BasicText(
            stringResource(R.string.files_selected, group.keys.size), Modifier.weight(1f),
            style = Mono.copy(fontSize = TextSize.Body), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        StudioButton(stringResource(R.string.studio_group_apply), primary = true, enabled = ready) { draft.applyAlignment(area) }
        StudioIcon(Icons.Chevron, R.string.studio_move_bar, turn = if (draft.top) 0f else 180f) { draft.top = !draft.top }
    }
    val hint = when {
        !fits -> R.string.studio_too_small
        group.axis != null && !ready -> R.string.studio_group_blocked
        else -> R.string.studio_group_hint
    }
    BasicText(
        stringResource(hint), Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        style = Mono.copy(fontSize = TextSize.Body, color = if (hint == R.string.studio_group_hint) Palette.muted else Palette.red),
    )
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val allow = fits && group.keys.size >= 2
        StudioButton(stringResource(R.string.studio_group_row), enabled = allow, active = group.axis == StudioAxis.Row) {
            draft.alignment = group.copy(axis = StudioAxis.Row)
        }
        StudioButton(stringResource(R.string.studio_group_column), enabled = allow, active = group.axis == StudioAxis.Column) {
            draft.alignment = group.copy(axis = StudioAxis.Column)
        }
        val all = group.keys.size == pins.size
        StudioButton(stringResource(if (all) R.string.studio_group_clear else R.string.files_select_all), enabled = fits) {
            draft.alignment = StudioAlignment(if (all) emptySet() else pins.map { it.key }.toSet())
        }
    }
}

@Composable
private fun StudioIcon(image: ImageVector, label: Int, enabled: Boolean = true, turn: Float = 0f, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(LauncherStyle.shape(16.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(image, stringResource(label), Modifier.size(20.dp).rotate(turn),
            colorFilter = ColorFilter.tint(if (enabled) Palette.foreground else Palette.muted.copy(alpha = .45f)))
    }
}

@Composable
private fun StudioButton(
    label: String, primary: Boolean = false, enabled: Boolean = true, active: Boolean? = null,
    icon: ImageVector? = null, danger: Boolean = false, onClick: () -> Unit,
) {
    val ink = when {
        !enabled -> Palette.muted
        danger -> Palette.red
        primary -> Palette.background
        active == true -> Palette.accent
        else -> Palette.foreground
    }
    val edge = if (active == true) Palette.accent else Palette.border
    val fill = if (primary && enabled) Palette.accent else Palette.surface
    Row(
        Modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp).frame(if (primary) 0.dp else 1.dp, edge, fill, 13.dp)
            .semantics { if (active != null) selected = active }
            .padding(horizontal = 11.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Image(icon, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(ink))
        BasicText(label, style = Mono.copy(color = ink, fontSize = TextSize.Body), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
