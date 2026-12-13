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
import dev.omalauncher.appwidgets.WidgetGrid
import dev.omalauncher.appwidgets.dimensions
import dev.omalauncher.appwidgets.widgetDestination
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.WidgetEngine

private fun WidgetEngine.placeAndroidWidget(item: AndroidWidgetItem, grid: WidgetGrid): Int? {
    val screen = layout.screen
    val current = itemsByPageOn(screen)
    val existing = current.values.flatten().firstOrNull { it.key == item.key } as? AndroidWidgetItem
    if (existing != null) {
        if (existing.provider != item.provider || existing.profile != item.profile) return null
        return existing.page
    }
    val faces = current.filterValues { group -> group.any { it.isFace } }.keys
    val source = item.page
    val order = current.keys.sorted()
    val candidate = widgetDestination(source, order, faces, true).page
    val occupied = current[candidate].orEmpty().map { layout.cell(it.key) }
    val size = minOf(grid.columns, item.size.first) to minOf(grid.rows, item.size.second)
    if (size.first < item.minSize.first || size.second < item.minSize.second) return null
    val free = if (null in occupied) null else grid.freeCell(size, occupied.filterNotNull())
    val destination = widgetDestination(source, order, faces, free != null)
    val cell = free ?: Cell(0, 0, size.first, size.second)
    if (!addAndroidWidget(item.copy(page = destination.page, size = size), cell, screen)) return null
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
    if (!engine.loaded || !engine.home.ready || grid == null || grid.columns != engine.layout.columns) return
    val keys = engine.androidWidgetKeys
    LaunchedEffect(ready, keys, grid) {
        if (ready != null && ready == host.ready) {
            val page = engine.placeAndroidWidget(ready, grid)
            host.ready = null
            if (page != null) show(page)
            else Toast.makeText(context, R.string.android_widget_too_large, Toast.LENGTH_LONG).show()
        }
        host.reconcile(engine.androidWidgetKeys)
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
            val dimensions = view.appWidgetInfo?.dimensions()
            if (dimensions != null) state.widgetSizes[item.key] = dimensions
            onDispose {
                state.widgetSizes.remove(item.key, dimensions)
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
