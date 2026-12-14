package dev.omalauncher.ui.home

import android.appwidget.AppWidgetProviderInfo
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.appwidgets.WidgetChoice
import dev.omalauncher.appwidgets.androidWidgetChoices
import dev.omalauncher.appwidgets.dimensions
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.AndroidWidgetItem
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AndroidWidgetPicker(runtime: Runtime, state: LauncherState) {
    val page = state.pickingWidgetPage ?: return
    fun grid() = if (page == runtime.widgets.activePage) state.widgetGrid else runtime.widgets.layout.geometryForPage(page)
    val activity = LocalActivity.current
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val close = {
        keyboard?.hide()
        state.pickingWidget = false
    }
    val providers by produceState<List<WidgetChoice>?>(null, runtime.androidWidgets.generation, LocalConfiguration.current) {
        value = withContext(Dispatchers.IO) { runCatching { androidWidgetChoices(context) }.getOrDefault(emptyList()) }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(providers, query) {
        val token = query.trim()
        providers.orEmpty().filter { it.app.contains(token, true) || it.title.contains(token, true) || it.provider.contains(token, true) }
    }
    fun choose(choice: WidgetChoice) {
        val spans = grid()?.fit(choice.info.dimensions(context))
        if (spans == null || activity == null) {
            Toast.makeText(context, R.string.android_widget_too_large, Toast.LENGTH_SHORT).show()
            return
        }
        close()
        runtime.androidWidgets.bind(activity, AndroidWidgetItem(
            "native:" + UUID.randomUUID(), choice.provider, choice.profile, page, spans.preferred, spans.minimum,
        ))
    }
    BackHandler(onBack = close)
    OverlayPanel(stringResource(R.string.android_widgets), close, contentWidth = ReadingWidth, onBack = null, scrollsUnderBars = true) {
        SearchField(query, { query = it }, onGo = {
            if (matches.size == 1) choose(matches.single()) else keyboard?.hide()
        }, placeholder = stringResource(R.string.files_search))
        Spacer(Modifier.height(8.dp))
        if (matches.isEmpty()) {
            BasicText(
                stringResource(if (providers == null) R.string.pages_loading else R.string.studio_no_results),
                Modifier.padding(12.dp), style = Mono.copy(color = Palette.muted),
            )
        }
        key(query) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalPanelScrollEnd.current) {
                items(matches, key = { it.key }) { choice ->
                    val dimensions = remember(choice, context) { choice.info.dimensions(context) }
                    val span = grid()?.fit(dimensions)?.preferred
                    Row(
                        Modifier.fillMaxWidth().clip(LauncherStyle.shape(12.dp)).clickable { choose(choice) }.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WidgetPreview(choice.info)
                        Column(Modifier.weight(1f)) {
                            BasicText(choice.title, style = Mono.copy(fontSize = TextSize.Item), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            BasicText(choice.app, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        BasicText(
                            span?.let { stringResource(R.string.android_widget_size, it.first, it.second) } ?: "—",
                            style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetPreview(info: AppWidgetProviderInfo) {
    val context = LocalContext.current
    val density = LocalConfiguration.current.densityDpi
    val bitmap by produceState<ImageBitmap?>(null, info, density) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val d = info.loadPreviewImage(context, density) ?: info.loadIcon(context, density) ?: return@runCatching null
                val w = d.intrinsicWidth.coerceAtLeast(1)
                val h = d.intrinsicHeight.coerceAtLeast(1)
                val ratio = minOf(1f, 256f / maxOf(w, h))
                d.toBitmap((w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1)).asImageBitmap()
            }.getOrNull()
        }
    }
    val box = Modifier.size(74.dp, 50.dp)
    bitmap?.let { Image(it, null, box) } ?: Spacer(box)
}
