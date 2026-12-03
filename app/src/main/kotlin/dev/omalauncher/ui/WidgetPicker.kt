package dev.omalauncher.ui

import android.appwidget.AppWidgetProviderInfo
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.AddWidgetActivity
import dev.omalauncher.AppWidgetCatalog
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.home.SearchField
import dev.omalauncher.widgets.Screen

private data class WidgetGroup(
    val packageName: String,
    val app: String,
    val choices: List<Pair<AppWidgetProviderInfo, String>>,
) {
    fun matching(query: String): WidgetGroup? {
        if (app.contains(query, ignoreCase = true)) return this
        val matches = choices.filter { (_, label) -> label.contains(query, ignoreCase = true) }
        return if (matches.isEmpty()) null else copy(choices = matches)
    }
}
@Composable
internal fun WidgetPicker(
    runtime: Runtime,
    page: Int,
    screen: Screen,
    onDismiss: () -> Unit,
) {
    val catalog = runtime.appWidgets
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    var query by rememberSaveable { mutableStateOf("") }
    val apps = runtime.androidApps.apps.toList()
    var choosing by remember { mutableStateOf(false) }
    fun appLabel(pkg: String) =
        apps.firstOrNull { it.profile == null && it.component.packageName == pkg }?.label
            ?: runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)
    val groups =
        remember(catalog.providers, apps) {
            catalog.providers
                .filter { it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0 }
                .groupBy { it.provider.packageName }
                .map { (pkg, infos) -> WidgetGroup(pkg, appLabel(pkg), infos.map { it to catalog.label(it) }.sortedBy { it.second.lowercase() }) }
                .sortedBy { it.app.lowercase() }
        }
    val q = query.trim()
    val shown = remember(groups, q) { if (q.isEmpty()) groups else groups.mapNotNull { it.matching(q) } }
    OverlayPanel(stringResource(R.string.android_widgets_title), onDismiss, contentWidth = ReadingWidth) {
        SearchField(query, { query = it }, onGo = { keyboard?.hide() }, placeholder = stringResource(R.string.android_widgets_search))
        Spacer(Modifier.height(12.dp))
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (shown.isEmpty()) {
                item {
                    val message = when {
                        !catalog.loaded -> R.string.android_widgets_loading
                        groups.isEmpty() -> R.string.android_widgets_none
                        else -> R.string.android_widgets_no_match
                    }
                    BasicText(stringResource(message), style = Mono.copy(color = Palette.muted))
                }
            }
            for ((pkg, app, infos) in shown) {
                item(key = pkg) { AppHeader(runtime, pkg, app) }
                items(infos, key = { it.first.provider.flattenToString() }) { (info, label) ->
                    val size = catalog.item(0, info, page, runtime.widgets.layout, screen).size
                    WidgetChoice(info, label, catalog, size) {
                        if (!choosing) {
                            choosing = true
                            AddWidgetActivity.start(context, info.provider, page, screen = screen)
                            onDismiss()
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun AppHeader(
    runtime: Runtime,
    pkg: String,
    label: String,
) {
    val app = runtime.androidApps.apps.firstOrNull { it.profile == null && it.component.packageName == pkg }
    val icon = app?.let { runtime.androidApps.icons[it.key] }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Image(icon, null, Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
        }
        BasicText(label, style = Mono.copy(color = Palette.accent, fontSize = TextSize.Item))
    }
}


@Composable
private fun WidgetChoice(
    info: AppWidgetProviderInfo,
    label: String,
    catalog: AppWidgetCatalog,
    cells: Pair<Int, Int>,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val maxPx = with(LocalDensity.current) { PreviewSize.roundToPx() }
    val preview by produceState<ImageBitmap?>(null, info, maxPx) { value = catalog.preview(info, maxPx) }
    val description = remember(info) { if (android.os.Build.VERSION.SDK_INT >= 31) runCatching { info.loadDescription(context)?.toString() }.getOrNull() else null }
    Row(Modifier.card(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(PreviewSize), contentAlignment = Alignment.Center) {
            preview?.let { Image(it, label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
        Spacer(Modifier.width(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(label, style = Mono.copy(fontSize = TextSize.Item))
            BasicText("${cells.first}×${cells.second}", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            if (!description.isNullOrBlank()) BasicText(description, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
    }
}

private val PreviewSize = 96.dp
