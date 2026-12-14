package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.home.GridBounds
import dev.omalauncher.ui.home.GridPlan
import dev.omalauncher.ui.home.planGrid
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Tile
import dev.omalauncher.widgets.WidgetTile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class GridRequest(
    val screen: Screen,
    val before: GridSnapshot,
    val columns: Int,
    val rows: Int,
    val bounds: Map<Screen, GridBounds>,
    val minimums: Map<String, Pair<Int, Int>>,
    val dimensions: Map<String, WidgetDimensions>,
    val undo: GridSnapshot?,
)

private fun Runtime.sharedGrid(screen: Screen) = measuredGrids[screen]?.let { it.shared ?: it }

private fun Runtime.gridBounds(snapshot: GridSnapshot): Map<Screen, GridBounds> {
    val active = sharedGrid(widgets.layout.screen) ?: sharedGrid(Screen.MAIN) ?: return emptyMap()
    return snapshot.screens.keys.filterNot { it.ownColumns }.associateWith { (sharedGrid(it) ?: active).bounds }
}

internal fun Runtime.widgetMinimums() = widgets.specs.associate { it.file.name to it.minSize }

internal fun Runtime.widgetDimensions() = buildMap {
    for (item in widgets.layout.androidItems(Screen.MAIN)) {
        androidWidgets.dimensions(item)?.let { put(item.key, it) }
    }
}

@Composable
internal fun GridOptions(runtime: Runtime) {
    val home = runtime.widgets.home
    val style = runtime.style.style
    val columns = style[Style.COLUMNS]
    val rows = style[Style.ROWS]
    val screen = runtime.widgets.layout.screen
    val measured = runtime.sharedGrid(if (screen.ownColumns) Screen.MAIN else screen)
    val current by remember(home) { derivedStateOf { home.gridSnapshot() } }
    var previous by remember(current) { mutableStateOf<GridSnapshot?>(null) }
    LaunchedEffect(current) { previous = current?.let { home.previousGrid(it) } }
    var request by remember { mutableStateOf<GridRequest?>(null) }
    var problem by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun review(cols: Int, count: Int, undo: GridSnapshot? = null) {
        if (busy) return
        val before = current
        problem = 0
        if (before == null || measured == null) {
            problem = R.string.grid_reflow_unavailable
            return
        }
        request = GridRequest(screen, before, cols, count, runtime.gridBounds(before), runtime.widgetMinimums(), runtime.widgetDimensions(), undo)
    }

    CountOption(R.string.style_columns, Style.COLUMNS, columns) { review(it, rows) }
    CountOption(R.string.grid_rows, Style.ROWS, rows) { review(columns, it) }
    if (measured != null) {
        BasicText(stringResource(R.string.grid_reflow_live, measured.columns, measured.rows), Modifier.padding(vertical = 4.dp),
            style = Mono.copy(color = Palette.foreground))
        if (rows != 0 && measured.rows != rows) GridHint(R.string.grid_rows_kept)
    }
    BracketAction(stringResource(R.string.grid_reflow_review), Palette.accent) { review(columns, rows) }
    previous?.let { old ->
        BracketAction(stringResource(R.string.grid_reflow_undo), Palette.foreground) { review(old.columns, old.rows, old) }
    }
    if (problem != 0) BasicText(stringResource(problem), style = Mono.copy(color = Palette.red))

    request?.let { draft ->
        GridDialog(runtime, draft, busy, onDismiss = { if (!busy) request = null }) { next ->
            if (busy) return@GridDialog
            busy = true
            scope.launch {
                try {
                    val valid = {
                        runtime.widgets.layout.screen == draft.screen && runtime.gridBounds(draft.before) == draft.bounds &&
                            runtime.widgetMinimums() == draft.minimums
                    }
                    val fresh = valid() && home.gridSnapshot() == draft.before && runtime.widgetDimensions() == draft.dimensions
                    problem = when {
                        !fresh -> R.string.grid_reflow_changed
                        home.commitGrid(draft.before, next, draft.undo != null, valid) -> 0
                        else -> R.string.grid_reflow_failed
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    problem = R.string.grid_reflow_failed
                } finally {
                    busy = false
                    request = null
                }
            }
        }
    }
}

@Composable
private fun GridHint(id: Int) {
    BasicText(stringResource(id), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
}

@Composable
private fun GridDialog(
    runtime: Runtime,
    draft: GridRequest,
    busy: Boolean,
    onDismiss: () -> Unit,
    apply: (GridSnapshot) -> Unit,
) {
    var columns by remember(draft) { mutableIntStateOf(draft.columns) }
    var rows by remember(draft) { mutableIntStateOf(draft.rows) }
    var plan by remember(draft, columns, rows) { mutableStateOf<GridPlan?>(null) }
    var loading by remember(draft, columns, rows) { mutableStateOf(true) }
    val undo = draft.undo
    if (undo == null) LaunchedEffect(draft, columns, rows) {
        val cols = columns
        val count = rows
        plan = withContext(Dispatchers.Default) {
            planGrid(draft.before, cols, count, draft.bounds, draft.minimums, draft.dimensions)
        }
        loading = false
    }

    DialogFrame(onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(stringResource(R.string.grid_reflow_title), style = Mono.copy(fontSize = TextSize.Title))
            when {
                busy -> GridHint(R.string.grid_reflow_loading)
                undo != null -> {
                    BasicText(stringResource(R.string.grid_reflow_undo_confirm), style = Mono)
                    val target = draft.screen.takeIf { !it.ownColumns && it in undo.screens } ?: Screen.MAIN
                    val height = draft.bounds.getValue(target).actualRows(undo.screens.getValue(target), rows, draft.dimensions)
                    BasicText("$columns × $height", style = Mono.copy(color = Palette.accent))
                    BracketAction(stringResource(R.string.grid_reflow_undo), Palette.accent) { apply(undo) }
                }
                else -> {
                    CountOption(R.string.style_columns, Style.COLUMNS, columns) { columns = it }
                    CountOption(R.string.grid_rows, Style.ROWS, rows) { rows = it }
                    if (rows == 0) GridHint(R.string.grid_reflow_auto)
                    val result = plan
                    when {
                        loading -> GridHint(R.string.grid_reflow_loading)
                        result == null -> BasicText(stringResource(R.string.grid_reflow_blocked), style = Mono.copy(color = Palette.red))
                        else -> {
                            GridResult(runtime, draft.before, result)
                            if (result.after == draft.before) GridHint(R.string.grid_reflow_active)
                            else {
                                GridHint(R.string.grid_reflow_note)
                                BracketAction(stringResource(R.string.grid_reflow_apply), Palette.accent) { apply(result.after) }
                            }
                        }
                    }
                }
            }
            if (!busy) BracketAction(stringResource(R.string.files_cancel), Palette.muted, onClick = onDismiss)
        }
    }
}

@Composable
private fun GridResult(runtime: Runtime, before: GridSnapshot, result: GridPlan) {
    val screens = result.heights.keys.toList()
    var screen by remember(screens) { mutableStateOf(runtime.widgets.layout.screen.takeIf { it in screens } ?: Screen.MAIN) }
    if (screens.size > 1) {
        for (target in screens) {
            val name = if (target == Screen.MAIN) R.string.style_home_screen else R.string.style_cover_screen
            BracketAction(stringResource(name), if (target == screen) Palette.accent else Palette.muted) { screen = target }
        }
    }
    val after = result.after.screens.getValue(screen)
    val rows = result.heights.getValue(screen)
    val labels = gridLabels(runtime, before)
    val local = before.pageIds.getValue(screen).filterTo(mutableSetOf()) { before.design(it, screen).columns != null }
    BasicText("${after.columns} × $rows", style = Mono.copy(color = Palette.accent))
    GridPreview(before.screens.getValue(screen), after, rows, labels,
        before.pageIds.getValue(screen), result.after.pageIds.getValue(screen), runtime.sharedGrid(screen)?.bounds, local)
    BasicText(stringResource(R.string.grid_reflow_counts, result.moved, result.resized, result.addedPages),
        style = Mono.copy(fontSize = TextSize.Small))
}

@Composable
internal fun gridLabels(runtime: Runtime, before: GridSnapshot): (Tile) -> String {
    val folder = stringResource(R.string.home_folder)
    return remember(runtime, before, folder) {
        val widgets = runtime.widgets.specs.associate { it.file.name to it.name }
        val apps = runtime.widgets.shortcuts.items.associate { it.key to it.label }
        val packages = runtime.androidApps.apps.associate { it.component.packageName to it.label }
        val render: (Tile) -> String = { tile ->
            when (tile) {
                is AppTile -> apps[tile.app] ?: tile.app
                is FolderTile -> tile.name ?: folder
                is WidgetTile -> widgets[tile.file] ?: tile.file
                is AndroidWidgetTile -> tile.provider.substringBefore('/').let { packages[it] ?: it.substringAfterLast('.') }
            }
        }
        render
    }
}
