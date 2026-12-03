package dev.omalauncher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import android.content.Context
import dev.omalauncher.AddWidgetActivity
import dev.omalauncher.AppWidgetCatalog
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.sizeWidget
import dev.omalauncher.widgets.AndroidWidget


@Composable
internal fun AppWidgetTile(
    widget: AndroidWidget,
    catalog: AppWidgetCatalog,
    focused: Boolean,
    modifier: Modifier,
    onRestore: () -> Unit,
) {

    val info = remember(widget.id, widget.provider, catalog.providers) { catalog.boundInfo(widget) }
    val outline =
        Modifier.drawWithContent {
            drawContent()
            if (focused) {
                val w = LauncherStyle.focusWidth.toPx()
                drawRect(LauncherStyle.focusBorder, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), style = Stroke(w))
            }
        }
    if (info == null) {
        val restorable = remember(widget.provider, catalog.providers) { catalog.provider(widget.provider) != null }
        val tap = if (restorable) Modifier.clickable(onClick = onRestore) else Modifier
        Box(modifier.tile(focused).then(tap).padding(8.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(widget.label, style = Mono.copy(textAlign = TextAlign.Center))
                BasicText(
                    stringResource(if (restorable) R.string.android_widgets_restore else R.string.android_widgets_unavailable),
                    style = Mono.copy(color = if (restorable) Palette.accent else Palette.muted, fontSize = TextSize.Small, textAlign = TextAlign.Center),
                )
            }
        }
        return
    }
    key(info) {
        AndroidView(
            factory = { context ->
                catalog.createView(context, widget.id, info).apply {

                    var told = 0f to 0f
                    addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
                        val d = v.resources.displayMetrics.density
                        val size = (r - l) / d to (b - t) / d
                        if (size.first > 0f && size.second > 0f && size != told) {
                            told = size
                            sizeWidget(this, size.first, size.second)
                        }
                    }
                }
            },
            modifier = modifier.clipToBounds().then(outline),
        )
    }
}


internal fun restoreAndroidWidget(
    context: Context,
    runtime: Runtime,
    widget: AndroidWidget,
) {
    val catalog = runtime.appWidgets
    if (catalog.boundInfo(widget) != null || catalog.provider(widget.provider) == null) return
    AddWidgetActivity.start(context, widget.provider, widget.page, replacing = widget.key, screen = runtime.widgets.layout.screen)
}
