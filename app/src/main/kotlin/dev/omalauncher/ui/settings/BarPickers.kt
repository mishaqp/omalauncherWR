package dev.omalauncher.ui.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.PanelSearchField
import dev.omalauncher.ui.PanelTitle
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.home.BarSymbol
import dev.omalauncher.ui.home.PromptBarSettings
import dev.omalauncher.ui.home.barBitmap
import dev.omalauncher.ui.home.deleteBarImage
import dev.omalauncher.ui.home.importBarImage
import dev.omalauncher.ui.home.reconcileBarImages
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun loadedBarImages(refs: Set<String>, settings: PromptBarSettings): Set<String> {
    val loaded = mutableSetOf<String>()
    for (ref in refs) {
        if (!ref.startsWith("image:")) continue
        val id = ref.removePrefix("image:")
        if (id in settings.images && key(id) { barBitmap(id, thumbnail = true) } != null) loaded.add(id)
    }
    return loaded
}

@Composable
internal fun BarAppPicker(
    apps: List<AndroidApp>,
    onSelect: (AndroidApp) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(apps, query) {
        val term = query.trim()
        apps.filter { it.spoken.contains(term, ignoreCase = true) || it.key.contains(term, ignoreCase = true) }
            .sortedBy { it.label.lowercase() }
    }
    DialogFrame(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelSearchField(query, { query = it }, stringResource(R.string.files_search), autoCorrect = false)
            if (matches.isEmpty()) BasicText(stringResource(R.string.editor_not_found), style = Mono.copy(color = Palette.muted))
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(matches, key = { it.key }) { app ->
                    Row(
                        Modifier.fillMaxWidth().testTag("bar_app_${app.key}").clickable { onSelect(app) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BarSymbol("app:${app.key}", 28, Palette.accent)
                        Column(Modifier.weight(1f)) {
                            BasicText(app.spoken, style = Mono)
                            BasicText(app.key, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            BracketAction(stringResource(R.string.files_cancel), Palette.muted, Modifier.align(Alignment.End), onDismiss)
        }
    }
}

@Composable
internal fun BarImagePicker(
    settings: PromptBarSettings,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    inUse: Set<String> = emptySet(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }
    var removing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(settings) { reconcileBarImages(context, settings) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                val id = importBarImage(context, uri, settings)
                ensureActive()
                if (id == null) error = R.string.bar_image_error else onSelect(id)
                busy = false
            }
        }
    }
    DialogFrame({ if (!busy) onDismiss() }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelTitle(stringResource(R.string.bar_images))
            val count = settings.images.size
            val limit = PromptBarSettings.MAX_IMAGES
            BasicText("$count / $limit", style = Mono.copy(color = Palette.muted))
            if (error != 0) BasicText(stringResource(error), style = Mono.copy(color = Palette.red))
            if (busy) {
                BasicText(stringResource(R.string.pages_loading), style = Mono)
            } else {
                val delete = stringResource(R.string.files_delete)
                val labelWidth = rememberTextMeasurer().measure("[ $delete ]", Mono).size.width
                val minWidth = with(LocalDensity.current) { maxOf(104.dp, labelWidth.toDp() + 18.dp) }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minWidth),
                    modifier = Modifier.weight(1f, fill = false),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(settings.images.toList().asReversed(), key = { it }) { id ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            val image = barBitmap(id, thumbnail = true)
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(1.3f).frame(1.dp, Palette.border, Palette.background)
                                    .testTag("bar_image_$id").clickable(enabled = image != null) { onSelect(id) },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (image != null) Image(image, stringResource(R.string.style_wallpaper_image),
                                    Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            }
                            BracketAction(delete, Palette.muted, Modifier.testTag("bar_delete_$id")) {
                                if (id in inUse || "image:$id" in inUse) error = R.string.bar_image_used else removing = id
                            }
                        }
                    }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    BracketAction(stringResource(R.string.files_cancel), Palette.muted, onClick = onDismiss)
                    if (count < limit) {
                        BracketAction(stringResource(R.string.style_add_image), Palette.accent, Modifier.testTag("bar_import")) {
                            error = 0
                            try {
                                launcher.launch(arrayOf("image/png", "image/jpeg", "image/webp", "image/svg+xml"))
                            } catch (_: ActivityNotFoundException) {
                                error = R.string.backup_no_picker
                            } catch (_: SecurityException) {
                                error = R.string.backup_no_picker
                            }
                        }
                    }
                }
            }
        }
    }
    removing?.let { id ->
        ConfirmDialog(
            stringResource(R.string.style_remove_theme_title, stringResource(R.string.style_wallpaper_image)),
            stringResource(R.string.bar_image_copy),
            stringResource(R.string.files_delete),
            onDismiss = { removing = null },
        ) {
            removing = null
            if (id in inUse || "image:$id" in inUse) {
                error = R.string.bar_image_used
            } else {
                busy = true
                error = 0
                scope.launch {
                    if (!deleteBarImage(context, id, settings)) error = R.string.bar_image_used
                    busy = false
                }
            }
        }
    }
}
