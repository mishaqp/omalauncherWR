package dev.omalauncher.ui.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.readUpTo
import dev.omalauncher.theme.DockAppearance
import dev.omalauncher.theme.DockSettings
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.hasDockOverride
import dev.omalauncher.theme.withDock
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.home.FavoriteDockPreview
import dev.omalauncher.ui.home.MAX_DOCK_ITEMS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun DockAppearanceOption(runtime: Runtime) {
    var open by remember { mutableStateOf(false) }
    BracketAction(stringResource(R.string.oml42_dock), Palette.accent) { open = true }
    if (open) DockAppearanceEditor(runtime) { open = false }
}

internal fun mergeDockAppearance(base: Style, edited: Style, current: Style): Style? {
    if (base[DockSettings.appearance] != current[DockSettings.appearance]) return null
    val before = base[DockSettings.pages]
    val after = edited[DockSettings.pages]
    val merged = current[DockSettings.pages].toMutableMap()
    for (page in before.keys + after.keys) {
        if (before[page] == after[page]) continue
        if (merged[page] != before[page] && merged[page] != after[page]) return null
        val value = after[page]
        if (value == null) merged.remove(page) else merged[page] = value
    }
    if (merged.size > 128) return null
    return current.with(DockSettings.appearance, edited[DockSettings.appearance]).with(DockSettings.pages, merged)
}

@Composable
private fun DockAppearanceEditor(runtime: Runtime, close: () -> Unit) {
    val store = runtime.style
    val current = remember { runtime.widgets.activePage.takeIf { it > 0 } }
    var base by remember { mutableStateOf(store.style) }
    var draft by remember { mutableStateOf(base) }
    var local by remember { mutableStateOf(current != null && base.hasDockOverride(current)) }
    val page = current.takeIf { local }
    val design = remember(draft, page) { DockAppearance.from(draft, page) }
    var conflict by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val transferring = remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun dismiss() {
        if (saving) return
        if (draft != base) discard = true else close()
    }
    fun apply() {
        if (saving || transferring.value) return
        if (store.errors.isNotEmpty() || draft[DockSettings.pages].size > 128) {
            failed = true
            return
        }
        val previous = store.style
        val next = mergeDockAppearance(base, draft, previous)
        when {
            next == null -> conflict = true
            next == previous -> close()
            else -> {
                failed = false
                saving = true
                scope.launch {
                    try {
                        if (store.replaceDock(previous, next)) close() else failed = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failed = true
                    } finally {
                        saving = false
                    }
                }
            }
        }
    }
    Dialog(::dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        LauncherDirection {
            OverlayPanel(stringResource(R.string.oml42_dock), ::dismiss, onBack = null) {
                Box(Modifier.fillMaxWidth().padding(vertical = 10.dp)) { FavoriteDockPreview(runtime, design) }
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (runtime.dockRecord?.current?.items.isNullOrEmpty()) DockNote(R.string.oml42_sample)
                    if (!runtime.dockActive || runtime.widgets.customBars.dock != null) DockNote(R.string.oml42_content_hint)
                    if (current != null) {
                        IconChoice(R.string.oml42_scope, if (local) 1 else 0,
                            listOf(stringResource(R.string.oml42_global), stringResource(R.string.oml42_page) + " · $current")) { local = it == 1 }
                        if (local && draft.hasDockOverride(current)) BracketAction(stringResource(R.string.oml42_follow), Palette.accent) {
                            draft = draft.withDock(current, null)
                        }
                    }
                    key(page) {
                        DockControls(design) { draft = draft.withDock(page, it) }
                        DockFiles(design, transferring) { draft = draft.withDock(page, it) }
                        BracketAction(stringResource(R.string.oml42_defaults), Palette.muted) { draft = draft.withDock(page, DockAppearance()) }
                    }
                }
                if (failed) BasicText(stringResource(R.string.dock_failed), style = Mono.copy(color = Palette.red))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    BracketAction(stringResource(R.string.files_cancel), Palette.muted, onClick = ::dismiss)
                    if (transferring.value) DockNote(R.string.pages_loading)
                    else BracketAction(stringResource(R.string.studio_group_apply), Palette.accent, onClick = ::apply)
                }
            }
        }
    }
    if (saving) DialogFrame({}) { DockNote(R.string.pages_loading) }
    if (discard) ConfirmDialog(
        stringResource(R.string.studio_discard), stringResource(R.string.editor_save_confirm_message),
        stringResource(R.string.studio_discard_action), { discard = false }, onConfirm = close,
    )
    if (conflict) ConfirmDialog(
        stringResource(R.string.oml42_dock), stringResource(R.string.dock_conflict),
        stringResource(R.string.dock_reload), { conflict = false },
    ) {
        base = store.style
        draft = base
        conflict = false
    }
}

@Composable
private fun DockControls(dock: DockAppearance, edit: (DockAppearance) -> Unit) {
    val presets = listOf(R.string.oml42_classic, R.string.oml42_glass, R.string.oml42_neon, R.string.oml42_minimal, R.string.oml42_custom)
    val alignments = listOf(R.string.oml42_start, R.string.oml42_center, R.string.oml42_end, R.string.oml42_spread)
    IconChoice(R.string.oml42_preset, DockAppearance.presets.indexOf(dock.preset), presets.map { stringResource(it) }) { index ->
        val next = DockAppearance.presets[index]
        if (next != dock.preset) {
            edit(if (next == "custom") dock.copy(preset = next) else DockAppearance.preset(next).copy(
                after = dock.after, extra = dock.extra, scales = dock.scales, dots = dock.dots, align = dock.align,
            ))
        }
    }
    IconChoice(R.string.oml42_align, DockAppearance.alignments.indexOf(dock.align), alignments.map { stringResource(it) }) {
        edit(dock.copy(align = DockAppearance.alignments[it]))
    }
    AppearanceSlider(R.string.oml42_gap, dock.gap, -1..48, firstLabel = stringResource(R.string.style_pages_auto)) { edit(dock.copy(gap = it)) }
    var position by remember { mutableIntStateOf(1) }
    StyleOption(R.string.oml42_position, (1..MAX_DOCK_ITEMS).map { it.toString() }, position - 1) { position = it + 1 }
    AppearanceSlider(R.string.oml42_scale, dock.scales[position - 1], 60..150, unit = "%") { value ->
        edit(dock.copy(scales = dock.scales.mapIndexed { i, scale -> if (i == position - 1) value else scale }))
    }
    if (position < MAX_DOCK_ITEMS) DockToggle(R.string.oml42_after, position in dock.after) {
        edit(dock.copy(after = if (it) dock.after + position else dock.after - position))
    }
    if (dock.after.isNotEmpty()) AppearanceSlider(R.string.oml42_extra, dock.extra, 0..80) { edit(dock.copy(extra = it)) }
    DockNote(R.string.oml42_position_hint)
    DockToggle(R.string.oml42_highlight, dock.center) { edit(dock.copy(center = it)) }
    if (dock.center) {
        DockNote(R.string.oml42_highlight_hint)
        DockToggle(R.string.oml42_motion, dock.animate) { edit(dock.copy(animate = it)) }
    }
    DockToggle(R.string.oml42_dots, dock.dots) { edit(dock.copy(dots = it)) }
    if (dock.preset != "classic") {
        AppearanceSlider(R.string.oml42_opacity, dock.opacity, 0..100, "%") { edit(dock.copy(opacity = it)) }
        AppearanceSlider(R.string.oml42_glow, dock.glow, 0..100, "%") { edit(dock.copy(glow = it)) }
        AppearanceSlider(R.string.oml42_radius, dock.radius, 0..56) { edit(dock.copy(radius = it)) }
        AppearanceSlider(R.string.oml42_border, dock.border, 0..6) { edit(dock.copy(border = it)) }
        AppearanceColorRow(dock.background, R.string.oml42_background, if (dock.preset == "neon") Color(0xff19191e) else Palette.surface) {
            edit(dock.copy(background = it))
        }
    }
    if (dock.preset != "classic" || dock.center) {
        AppearanceColorRow(dock.tint, R.string.oml42_tint, if (dock.preset == "neon") Color(0xff597bff) else Palette.accent) {
            edit(dock.copy(tint = it))
        }
    }
}

@Composable
private fun DockToggle(@StringRes label: Int, active: Boolean, change: (Boolean) -> Unit) {
    StyleOption(label, listOf(stringResource(R.string.style_on), stringResource(R.string.style_off)), if (active) 0 else 1) {
        change(it == 0)
    }
}

@Composable
private fun DockNote(@StringRes id: Int) {
    BasicText(stringResource(id), Modifier.padding(bottom = 6.dp), style = Mono.copy(fontSize = TextSize.Small, color = Palette.muted))
}

@Composable
private fun DockFiles(current: DockAppearance, transferring: MutableState<Boolean>, edit: (DockAppearance) -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var result by remember { mutableIntStateOf(0) }
    val latest by rememberUpdatedState(current)
    var busy by transferring
    fun transfer(@StringRes success: Int, @StringRes failure: Int, operation: () -> DockAppearance?) {
        if (busy) return
        busy = true
        result = 0
        scope.launch {
            result = try {
                val imported = withContext(Dispatchers.IO) { operation() }
                when {
                    imported == null -> success
                    latest != current -> R.string.dock_failed
                    else -> {
                        edit(imported)
                        success
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failure
            } finally {
                busy = false
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) transfer(R.string.oml42_saved, R.string.dock_failed) {
            requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(current.export().encodeToByteArray()) }
            null
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) transfer(R.string.oml42_applied, R.string.oml42_invalid) {
            val bytes = requireNotNull(resolver.openInputStream(uri)).use { it.readUpTo(DockAppearance.FILE_LIMIT + 1) }
            require(bytes.size <= DockAppearance.FILE_LIMIT)
            requireNotNull(DockAppearance.importPreset(bytes.decodeToString(throwOnInvalidSequence = true)))
        }
    }
    fun pick(launch: () -> Unit) {
        if (busy) return
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            result = R.string.dock_failed
        } catch (_: SecurityException) {
            result = R.string.dock_failed
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        BracketAction(stringResource(R.string.oml42_save), Palette.accent) {
            pick { export.launch("oml-dock-${current.preset}.toml") }
        }
        BracketAction(stringResource(R.string.oml42_load), Palette.accent) { pick { load.launch(arrayOf("*/*")) } }
    }
    if (result != 0) DockNote(result)
}
