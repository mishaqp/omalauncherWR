package dev.omalauncher.ui.home

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.copyPageStyle
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextDialog
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.settings.CountOption
import dev.omalauncher.ui.settings.IconChoice
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.settings.StyleOption
import dev.omalauncher.ui.settings.gridLabels
import dev.omalauncher.ui.settings.widgetDimensions
import dev.omalauncher.ui.settings.widgetMinimums
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.duplicatePage
import dev.omalauncher.widgets.editGridPageCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PageEditor(runtime: Runtime, state: LauncherState, page: Int) = key(page) {
    val home = runtime.widgets.home
    val before = remember(home) { home.gridSnapshot() }
    val original = before?.tilesOn(page)
    val measured = runtime.measuredGrids[Screen.MAIN]
    val close = { state.editingPage = null }
    if (before == null || original == null || measured == null || runtime.widgets.layout.screen != Screen.MAIN) {
        BackHandler(onBack = close)
        OverlayPanel(stringResource(R.string.page_edit), close, onBack = null) {
            BasicText(stringResource(R.string.grid_reflow_unavailable), style = Mono)
        }
    } else {
        EditGridPage(runtime, state, page, before, original, measured, close)
    }
}

@Composable
private fun EditGridPage(
    runtime: Runtime, state: LauncherState, page: Int, before: GridSnapshot,
    original: TilePage, measured: MeasuredGrid, close: () -> Unit,
) {
    val context = LocalContext.current
    val engine = runtime.widgets
    val home = engine.home
    val minimums = remember { runtime.widgetMinimums() }
    val dimensions = remember { runtime.widgetDimensions() }
    val initial = remember { before.design(page) }
    val expected = remember { engine.itemsOn(page) }
    val scope = rememberCoroutineScope()
    val label = gridLabels(runtime, before)
    val owlTitle = stringResource(R.string.page_add_owl)
    val agentTitle = stringResource(R.string.page_edit_ai)
    val linux = linuxPhase(runtime) == LinuxPhase.Installed
    var design by remember { mutableStateOf(initial) }
    var tiles by remember { mutableStateOf(original) }
    var start by remember { mutableIntStateOf(before.homePage) }
    var previous by remember { mutableStateOf<GridSnapshot?>(null) }
    var busy by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var copying by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf(false) }
    var problem by remember { mutableIntStateOf(0) }
    val dirty = design != initial || tiles != original || start != before.homePage
    val gridChanged = initial.columns != design.columns || initial.rows != design.rows
    var reset by remember { mutableIntStateOf(0) }
    fun draftBounds(): GridBounds {
        val bars = if (engine.adjacentPage == page) runtime.homeBarsOn(engine.activePage, page)
            else runtime.homeBarsOn(page, engine.adjacentPage.takeIf { engine.activePage == page }, design)
        return measured.viewport?.bounds(bars, state.barHeight, measured.bounds.portraitRows) ?: measured.bounds
    }
    val bounds = draftBounds()
    val planKey = Triple(design.columns, design.rows, bounds)
    var plan by remember(planKey) { mutableStateOf<PagePlan?>(null) }
    var loading by remember(planKey) { mutableStateOf(true) }
    LaunchedEffect(before) { previous = home.previousGrid(before)?.takeIf { before.onlyPageChanged(it, page) } }
    LaunchedEffect(planKey, reset) {
        val style = design
        val source = tiles
        plan = withContext(Dispatchers.Default) { planPage(before, page, style, source, bounds, minimums, dimensions) }
        loading = false
    }
    val preview = plan
    val panelsChanged = design.panels != initial.panels || design.dock != initial.dock ||
        design.now != initial.now || design.prompt != initial.prompt
    val target = when {
        !gridChanged && !panelsChanged && tiles == original -> original
        else -> preview?.tiles
    }
    fun back() {
        if (busy) return
        if (dirty) discard = true else close()
    }
    fun valid() = engine.layout.screen == Screen.MAIN && runtime.measuredGrids[Screen.MAIN] == measured &&
        draftBounds() == bounds && runtime.widgetMinimums() == minimums && state.editingPage == page
    fun fresh() = valid() && home.gridSnapshot() == before && dimensions == runtime.widgetDimensions()
    fun perform(block: suspend () -> Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                if (!fresh()) problem = R.string.page_changed
                else if (block()) close() else problem = R.string.page_failed
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problem = R.string.page_failed
            } finally {
                busy = false
            }
        }
    }
    fun save(next: GridSnapshot?, revert: Boolean) {
        if (next == null) {
            problem = R.string.page_failed
            return
        }
        perform {
            val saved = home.commitGrid(before, next, revert, ::valid)
            if (saved) Toast.makeText(context, R.string.page_saved, Toast.LENGTH_SHORT).show()
            saved
        }
    }
    fun leave(action: () -> Unit) {
        when {
            busy -> return
            dirty -> problem = R.string.page_unsaved
            !fresh() -> problem = R.string.page_changed
            else -> {
                close()
                action()
            }
        }
    }
    fun agent(widget: Boolean) = leave {
        if (linux) {
            val title = if (widget) owlTitle else agentTitle
            state.withAgent(runtime, title) { editGridPageCommand(it, page, widget, before) }
        } else state.show(SettingsPage.Linux)
    }
    BackHandler { back() }
    val name = design.name.ifBlank { stringResource(R.string.page_label, page) }
    OverlayPanel(
        if (dirty) stringResource(R.string.editor_title_unsaved, name) else name,
        ::back,
        actions = {
            if (dirty && target != null && !busy && !loading) {
                BracketAction(stringResource(R.string.studio_group_apply), Palette.accent) {
                    save(before.editPage(page, design, target, start), false)
                }
            }
        },
        contentWidth = ReadingWidth, onBack = null,
    ) {
        if (problem != 0) BasicText(stringResource(problem), style = Mono.copy(color = Palette.red))
        if (busy) {
            BasicText(stringResource(R.string.grid_reflow_loading), style = Mono)
            return@OverlayPanel
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow {
                BracketAction(stringResource(R.string.page_name), Palette.accent) { naming = true }
                if (design.name.isNotEmpty()) BracketAction(stringResource(R.string.page_inherit), Palette.muted) {
                    design = design.copy(name = "")
                }
                if (page in Style.HOME_PAGE.range) {
                    BracketAction(stringResource(if (start == page) R.string.pages_home else R.string.page_main),
                        if (start == page) Palette.green else Palette.accent) {
                        start = if (start == page) before.homePage else page
                    }
                }
            }
            BasicText(stringResource(R.string.page_customize), style = Mono.copy(fontSize = TextSize.Item))
            PageGridOptions(before, design) { design = it }
            when {
                loading -> BasicText(stringResource(R.string.grid_reflow_loading), style = Mono)
                preview == null -> BasicText(stringResource(R.string.page_no_fit), style = Mono.copy(color = Palette.red))
                else -> {
                    BasicText(stringResource(R.string.grid_reflow_live, preview.columns, preview.rows), style = Mono.copy(color = Palette.accent))
                    PageCanvas(preview.tiles, preview.columns, preview.rows, design.wallpaper, label, preview.limits) {
                        tiles = it
                        plan = preview.copy(tiles = it)
                    }
                }
            }
            PageMediaControls(page, design, target ?: tiles, canExport = !loading && target != null) { design = design.copy(wallpaper = it) }
            PagePanelMode(design, runtime.style.style[Style.CUSTOM_BARS]) { design = design.copy(panels = it) }
            PageVisibility(R.string.dock_title, design.dock) { design = design.copy(dock = it) }
            PageVisibility(R.string.page_summary, design.now) { design = design.copy(now = it) }
            PageVisibility(R.string.page_search, design.prompt) { design = design.copy(prompt = it) }
            if (!dirty) PageOwlBar(runtime, page, ::fresh, ::perform)
            if (dirty) {
                BracketAction(stringResource(R.string.page_revert), Palette.accent) {
                    tiles = original
                    design = initial
                    start = before.homePage
                    problem = 0
                    plan = null
                    loading = true
                    reset++
                }
                BasicText(stringResource(R.string.page_unsaved), style = Mono.copy(color = Palette.muted))
            } else {
                FlowRow {
                    BracketAction(stringResource(R.string.page_add_android), Palette.accent) { leave { state.pickingWidgetPage = page } }
                    BracketAction(owlTitle, Palette.accent) { leave { state.onSettings(SettingsPage.Store, page) } }
                    BracketAction(createWithLabel(runtime.agents.default?.name), Palette.accent) { agent(true) }
                    BracketAction(agentTitle, Palette.accent) { agent(false) }
                }
                BasicText(stringResource(R.string.page_widget_hint), style = Mono.copy(fontSize = TextSize.Small, color = Palette.muted))
                FlowRow {
                    if (expected.isNotEmpty()) BracketAction(stringResource(R.string.page_copy), Palette.accent) { copying = true }
                    if (previous != null) BracketAction(stringResource(R.string.page_revert), Palette.accent) { undo = true }
                }
            }
        }
    }
    if (naming) TextDialog(stringResource(R.string.page_name), design.name, stringResource(R.string.editor_save),
        onDismiss = { naming = false }) {
        if (PageDesign.validName(it)) design = design.copy(name = it) else problem = R.string.page_failed
        naming = false
    }
    if (discard) ConfirmDialog(
        stringResource(R.string.studio_discard), stringResource(R.string.editor_save_confirm_message),
        stringResource(R.string.studio_discard_action), { discard = false }, onConfirm = close,
    )
    if (undo) ConfirmDialog(
        stringResource(R.string.page_revert), stringResource(R.string.grid_reflow_undo_confirm),
        stringResource(R.string.page_revert), { undo = false },
    ) {
        undo = false
        save(previous, true)
    }
    if (copying) ConfirmDialog(
        stringResource(R.string.page_copy), stringResource(R.string.page_copy_hint),
        stringResource(R.string.page_copy), { copying = false }, Palette.accent,
    ) {
        copying = false
        perform {
            val destination = (engine.pages.maxOrNull() ?: 0) + 1
            if (destination <= 0) return@perform false
            val source = runtime.style.style
            val copied = source.copyPageStyle(page, destination)
            val copy = engine.duplicatePage(page, expected) { fresh() && runtime.style.style == source } ?: return@perform false
            runtime.style.update { copied }
            state.requestedPage = copy
            Toast.makeText(context, R.string.page_copied, Toast.LENGTH_SHORT).show()
            true
        }
    }
}

@Composable
private fun PageGridOptions(before: GridSnapshot, design: PageDesign, change: (PageDesign) -> Unit) {
    val local = design.columns != null
    StyleOption(R.string.page_local_grid, listOf(stringResource(R.string.style_on), stringResource(R.string.style_off)),
        if (local) 0 else 1) {
        if (it == 0 && !local) change(design.copy(columns = before.columns, rows = before.rows))
        if (it == 1 && local) change(design.copy(columns = null, rows = null))
    }
    if (local) {
        CountOption(R.string.style_columns, Style.COLUMNS, design.columns) { change(design.copy(columns = it)) }
        CountOption(R.string.grid_rows, Style.ROWS, design.rows ?: 0) { change(design.copy(rows = it)) }
    }
}

@Composable
private fun PagePanelMode(design: PageDesign, enabled: Boolean, change: (String) -> Unit) {
    val modes = PageDesign.panelModes
    IconChoice(R.string.owl_slots_title, modes.indexOf(design.panels),
        listOf(stringResource(R.string.style_pages_auto), stringResource(R.string.owl_slots_native),
            stringResource(R.string.owl_slots_separate), stringResource(R.string.owl_slots_combined))) {
        change(modes[it])
    }
    val hint = when {
        !enabled && design.panels != "native" -> R.string.owl_slots_off
        design.panels == "combined" && (design.now == false || design.dock == false) -> R.string.owl_slots_hidden
        else -> R.string.owl_slots_hint
    }
    BasicText(stringResource(hint), style = Mono.copy(fontSize = TextSize.Small, color = Palette.muted))
}

@Composable
private fun PageVisibility(label: Int, value: Boolean?, change: (Boolean?) -> Unit) {
    val choices = listOf(null, true, false)
    IconChoice(label, choices.indexOf(value),
        listOf(stringResource(R.string.page_inherit), stringResource(R.string.style_shown), stringResource(R.string.style_hidden))) {
        change(choices[it])
    }
}
