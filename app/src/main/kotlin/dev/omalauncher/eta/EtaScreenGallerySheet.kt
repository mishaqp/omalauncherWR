package dev.omalauncher.eta

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EtaScreenGallerySheet(model: EtaChatModel, onClose: () -> Unit, onBack: () -> Unit) {
    key(model) { EtaScreenGalleryContent(model, onClose, onBack) }
}

@Composable
private fun EtaScreenGalleryContent(model: EtaChatModel, onClose: () -> Unit, onBack: () -> Unit) {
    val designer = model.designer
    val scope = rememberCoroutineScope()
    var versions by remember { mutableStateOf<List<EtaScreenVersion>?>(null) }
    var choose by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var requested by remember { mutableStateOf(false) }
    val adding = requested && designer.busy
    val busy = adding || importing
    if (designer.installed != null || designer.isCopy && designer.draft != null) {
        EtaScreenSheet(model, onClose)
        return
    }

    LaunchedEffect(model.running) {
        failed = false
        try {
            val history = if (model.running) emptyList() else model.undoEntries()
            versions = withContext(Dispatchers.IO) { model.screenGallery.entries(history) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
            versions = withContext(Dispatchers.IO) { etaReadChatPart { model.screenGallery.entries() }.getOrNull() }
        }
    }

    fun save(name: String) {
        if (busy || !designer.canImportScreen) return
        importing = true
        failed = false
        scope.launch {
            try {
                val sha = designer.importScreen(name)
                versions = withContext(Dispatchers.IO) { model.screenGallery.entries().sortedByDescending { it.sha == sha } }
                choose = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                importing = false
            }
        }
    }

    val installed = designer.installedScreens()
    val title = if (choose) R.string.eta_screen_gallery_import else R.string.eta_screen_gallery
    EtaMobileSheet(stringResource(title), secure = true, onClose = { if (!busy) onClose() },
        onBack = { if (!busy) { if (choose) choose = false else onBack() } }) {
        key(choose) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (failed || requested && designer.failed) item {
                    EtaText(stringResource(R.string.eta_chat_storage_error), color = etaUi.danger, size = 14)
                }
                if (choose) {
                    items(installed, key = { it.first }) { (name, title) ->
                        EtaActionRow(title, EtaIcon.File, detail = name, enabled = !busy && designer.canImportScreen) { save(name) }
                    }
                } else {
                    item { EtaText(stringResource(R.string.eta_screen_gallery_info), size = 14, color = etaUi.secondary) }
                    if (installed.isNotEmpty()) item {
                        EtaPill(stringResource(R.string.eta_screen_gallery_import), enabled = !busy && designer.canImportScreen,
                            modifier = Modifier.fillMaxWidth(), icon = EtaIcon.Plus) { choose = true }
                    }
                    if (!designer.canAddCopy && !busy) item {
                        EtaText(stringResource(R.string.eta_screen_blocked), size = 14, color = etaUi.secondary)
                    }
                    val rows = versions
                    when {
                        rows == null && !failed -> item { EtaText(stringResource(R.string.settings_checking)) }
                        rows == null -> Unit
                        rows.isEmpty() -> item { EtaText(stringResource(R.string.eta_screen_gallery_empty), size = 14) }
                        else -> items(rows, key = { it.sha }) { version ->
                            EtaScreenVersionRow(designer, version, !busy && designer.canAddCopy) { preview ->
                                requested = true
                                designer.installCopy(version, preview)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EtaScreenVersionRow(
    designer: EtaScreenDesigner, version: EtaScreenVersion, enabled: Boolean, onAdd: (EtaWidgetPreview) -> Unit,
) {
    var rendered by remember(version.sha) { mutableStateOf<EtaWidgetPreview?>(null) }
    var unavailable by remember(version.sha) { mutableStateOf(false) }
    var launcher by remember(version.sha) { mutableStateOf(false) }
    var cached by remember(version.sha) { mutableStateOf<EtaAttachment.Image?>(null) }
    var handingOff by remember(version.sha) { mutableStateOf(false) }
    var failed by remember(version.sha) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(version.sha) {
        try {
            val preview = designer.preview(version)
            if (preview.likelyEmpty || preview.sha != version.sha) unavailable = true else rendered = preview
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            launcher = withContext(Dispatchers.Default) { etaReadChatPart { etaScreenNeedsLauncher(version) }.getOrNull() == true }
            cached = try {
                designer.launcherPreview(version)
            } catch (_: OutOfMemoryError) {
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            unavailable = true
        }
    }
    val time = DateUtils.formatDateTime(LocalContext.current, version.at,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME)
    val preview = rendered
    val photo = preview?.image ?: cached
    Row(Modifier.fillMaxWidth().heightIn(min = 224.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (photo != null) EtaScreenPhoto(photo, stringResource(R.string.style_preview), Modifier.weight(0.42f))
        Column(Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaText(version.title, strong = true, maxLines = 2)
            EtaText("$time · ${version.sha.take(8)}", size = 13, color = etaUi.secondary)
            EtaText(version.name, size = 13, color = etaUi.secondary, maxLines = 3)
            when {
                launcher -> {
                    EtaText(stringResource(R.string.eta_screen_gallery_review_note), size = 13, color = etaUi.secondary)
                    if (failed) EtaText(stringResource(R.string.eta_screen_gallery_unavailable), size = 13, color = etaUi.danger)
                    EtaPill(stringResource(R.string.eta_screen_gallery_review), enabled = enabled && !handingOff,
                        modifier = Modifier.fillMaxWidth()) {
                        if (!handingOff) {
                            handingOff = true
                            failed = false
                            scope.launch {
                                try {
                                    designer.reviewInLauncher(version)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    failed = true
                                } finally {
                                    handingOff = false
                                }
                            }
                        }
                    }
                }
                unavailable -> EtaText(stringResource(R.string.eta_screen_gallery_unavailable), size = 14, color = etaUi.secondary)
                preview != null -> EtaPill(stringResource(R.string.eta_screen_gallery_copy), enabled = enabled,
                    modifier = Modifier.fillMaxWidth(), primary = true) { onAdd(preview) }
                else -> EtaText(stringResource(R.string.eta_screen_rendering), size = 14, color = etaUi.secondary)
            }
        }
    }
}
