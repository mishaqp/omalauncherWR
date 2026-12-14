package dev.omalauncher.ui.home

import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.appwidgets.AndroidTileView
import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.appwidgets.dimensions
import dev.omalauncher.appwidgets.widgetDestination
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.WidgetEngine

private fun WidgetEngine.placeAndroidWidget(item: AndroidWidgetItem, dimensions: WidgetDimensions): Int? {
    val screen = layout.screen
    val current = itemsByPageOn(screen)
    val existing = current.values.flatten().firstOrNull { it.key == item.key } as? AndroidWidgetItem
    if (existing != null) {
        if (existing.provider != item.provider || existing.profile != item.profile) return null
        val grid = layout.geometryForPage(existing.page) ?: return null
        val spans = grid.fit(dimensions) ?: return null
        val before = layout.cell(existing.key) ?: return existing.page
        val others = current[existing.page].orEmpty().filter { it.key != existing.key }.mapNotNull { layout.cell(it.key) }
        val cell = grid.restoredCell(before, spans, others) ?: return null
        val updated = existing.copy(size = cell.w to cell.h, minSize = spans.minimum)
        if (before == cell && existing == updated) return existing.page
        return existing.page.takeIf { addAndroidWidget(updated, cell, screen) }
    }
    val faces = current.filterValues { group -> group.any { it.isFace } }.keys
    val source = item.page
    val order = current.keys.sorted()
    val candidate = widgetDestination(source, order, faces, true).page
    val occupied = current[candidate].orEmpty().map { layout.cell(it.key) }
    val grid = layout.geometryForPage(candidate) ?: return null
    val fit = grid.fit(dimensions)
    val free = if (fit == null || null in occupied) null else grid.freeCell(fit.preferred, occupied.filterNotNull())
    val destination = widgetDestination(source, order, faces, free != null)
    val spans = if (free != null) requireNotNull(fit) else layout.geometryForPage(destination.page)?.fit(dimensions) ?: return null
    val size = spans.preferred
    val cell = free ?: Cell(0, 0, size.first, size.second)
    if (!addAndroidWidget(item.copy(page = destination.page, size = size, minSize = spans.minimum), cell, screen)) return null
    destination.reorder?.let(::arrangePages)
    return layout.page(item.key) ?: destination.page
}

@Composable
internal fun WidgetChanges(runtime: Runtime, state: LauncherState, show: (Int) -> Unit) {
    val context = LocalContext.current
    val host = runtime.androidWidgets
    val engine = runtime.widgets
    val ready = host.ready
    val grid = state.widgetGrid
    if (host.failed) LaunchedEffect(host) {
        Toast.makeText(context, R.string.android_widget_unavailable, Toast.LENGTH_LONG).show()
        host.failed = false
    }
    if (!engine.loaded || !engine.home.ready || grid == null || grid != engine.layout.geometry) return
    if (state.backingUp || engine.home.errors.isNotEmpty()) return
    val keys = engine.androidWidgetKeys
    val needsDimensions = with(LauncherStyle.style) {
        this[Style.GRID_GAP_X] >= 0 || this[Style.GRID_GAP_Y] >= 0 || (!engine.layout.screen.ownColumns && this[Style.ROWS] != 0) ||
            keys.any { (pageDesign(engine.layout.pageOn(it, 1), engine.layout.screen).rows ?: 0) != 0 }
    }
    if (keys.isNotEmpty() && needsDimensions) {
        LaunchedEffect(host, host.generation, keys) {
            for (item in engine.layout.androidItems(engine.layout.screen)) {
                if (item.key !in state.widgetSizes) {
                    host.dimensions(item)?.let { state.widgetSizes[item.key] = it }
                }
            }
        }
    }
    LaunchedEffect(ready, keys, grid, if (ready != null) host.generation else 0) {
        if (ready != null && ready == host.ready) {
            val dimensions = host.dimensions(ready)
            val page = dimensions?.let { engine.placeAndroidWidget(ready, it) }
            host.consume()
            if (page != null) show(page)
            else {
                val error = if (dimensions == null) R.string.android_widget_unavailable else R.string.android_widget_too_large
                Toast.makeText(context, error, Toast.LENGTH_LONG).show()
            }
        }
        val live = engine.androidWidgetKeys
        state.widgetSizes.keys.retainAll(live)
        if (host.ready == null && host.hasUnusedBindings(live)) {
            val undo = retainedWidgetKeys(context) ?: return@LaunchedEffect
            if (engine.androidWidgetKeys == live && host.ready == null && !state.backingUp && engine.home.errors.isEmpty()) {
                host.reconcile(live + undo)
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AndroidHomeWidget(
    runtime: Runtime,
    state: LauncherState,
    item: AndroidWidgetItem,
    selected: Boolean,
    modifier: Modifier,
) {
    val host = runtime.androidWidgets
    val context = LocalContext.current
    val activity = LocalActivity.current
    val view = remember(host, host.generation, context, item.key, item.provider, item.profile) {
        host.view(context, item) as? AndroidTileView
    }
    if (view == null) {
        LaunchedEffect(state, item.key) { state.widgetSizes.remove(item.key) }
        Box(
            modifier.frame(1.dp, Palette.border, Palette.surface, radius = 12.dp)
                .clickable(enabled = activity != null) { activity?.let { host.bind(it, item) } }
                .padding(4.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                stringResource(R.string.android_widget_rebind, item.provider.substringBefore('/')),
                maxLines = 4, overflow = TextOverflow.Ellipsis,
                style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small, textAlign = TextAlign.Center),
            )
        }
        return
    }
    key(view) {
        DisposableEffect(state, view) {
            val dimensions = view.appWidgetInfo?.dimensions(context)
            if (dimensions != null) state.widgetSizes[item.key] = dimensions
            onDispose {
                view.cancelChild()
            }
        }
        AndroidView(
            factory = { view },
            modifier = modifier.clip(LauncherStyle.shape(12.dp)).motionEventSpy(view::observe),
            update = { if (selected) it.cancelChild() },
        )
    }
}
