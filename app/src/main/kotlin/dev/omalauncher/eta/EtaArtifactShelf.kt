package dev.omalauncher.eta

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.omalauncher.R
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class EtaArtifactFilter(val title: Int) {
    All(R.string.eta_chat_filter_all), Files(R.string.eta_artifacts_files),
    Images(R.string.eta_artifacts_images), Reports(R.string.eta_artifacts_reports);

    fun keeps(item: EtaArtifact) = when (this) {
        All -> true
        Files -> item.kind == EtaArtifactKind.File && !item.format.image
        Images -> item.format.image
        Reports -> item.kind == EtaArtifactKind.Report
    }
}

@Composable
internal fun EtaArtifactShelf(
    library: EtaArtifactLibrary,
    onClose: () -> Unit,
    onAttach: ((EtaAttachment) -> Boolean)? = null,
    backfill: suspend () -> Unit = {},
    onBack: (() -> Unit)? = null,
    onAttached: () -> Unit = onClose,
) {
    val changed by library.changes.collectAsState()
    val state by produceState<Result<List<EtaArtifact>>?>(null, library, changed) {
        value = withContext(Dispatchers.IO) { etaArtifactTry { library.entries() } }
    }
    var backfilling by remember(library) { mutableStateOf(true) }
    LaunchedEffect(library) {
        try {
            etaArtifactTry { withContext(Dispatchers.IO) { backfill() } }
        } finally {
            backfilling = false
        }
    }
    var selected by remember(library) { mutableStateOf<EtaArtifact?>(null) }
    var filter by remember(library) { mutableStateOf(EtaArtifactFilter.All) }
    val artifact = selected?.let { old -> state?.getOrNull()?.firstOrNull { it.id == old.id } ?: old }
    if (artifact != null) {
        EtaArtifactDetails(library, artifact, onClose, { selected = null }, onAttach, onAttached)
    } else {
        EtaMobileSheet(stringResource(R.string.eta_artifacts_title), onClose, onBack) {
            val items = state?.getOrNull().orEmpty()
            if (items.isEmpty()) {
                val message = when {
                    state?.isFailure == true -> R.string.eta_artifacts_unavailable
                    state == null || backfilling -> R.string.eta_artifacts_loading
                    else -> R.string.eta_artifacts_empty
                }
                EtaText(stringResource(message), Modifier.padding(horizontal = 16.dp, vertical = 16.dp), color = etaUi.secondary)
            } else {
                LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(EtaArtifactFilter.entries, key = { it.name }) { option ->
                        EtaPill(stringResource(option.title), selected = option == filter) { filter = option }
                    }
                }
                val matches = items.filter(filter::keeps)
                if (matches.isEmpty()) {
                    EtaText(stringResource(R.string.eta_chat_no_matches), Modifier.padding(16.dp), color = etaUi.secondary)
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 510.dp), contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        items(matches, key = EtaArtifact::id) { item ->
                            EtaActionRow(etaArtifactTitle(item), etaArtifactIcon(item), etaArtifactOrigin(item)) { selected = item }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun etaArtifactTitle(item: EtaArtifact) = item.label.ifBlank { stringResource(R.string.eta_artifacts_report) }

@Composable
private fun etaArtifactOrigin(item: EtaArtifact): String {
    val chat = item.chatTitle.ifBlank { stringResource(R.string.eta_artifacts_unnamed_chat) }
    return stringResource(R.string.eta_artifacts_origin, chat, item.version)
}

private fun etaArtifactIcon(item: EtaArtifact) = when {
    item.format.image -> EtaIcon.Frame
    item.kind == EtaArtifactKind.Report -> EtaIcon.Chat
    else -> EtaIcon.File
}

private data class EtaArtifactPreview(val text: String? = null, val image: ImageBitmap? = null, val clipped: Boolean = false)

@Composable
internal fun EtaArtifactDetails(
    library: EtaArtifactLibrary,
    item: EtaArtifact,
    onClose: () -> Unit,
    onBack: () -> Unit,
    onAttach: ((EtaAttachment) -> Boolean)?,
    onAttached: () -> Unit,
) {
    val title = etaArtifactTitle(item)
    val viewImage = stringResource(R.string.eta_chat_view_image, title)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember(item.id) { mutableStateOf(false) }
    var error by remember(item.id) { mutableStateOf<Int?>(null) }
    var reading by remember(item.id) { mutableStateOf(false) }
    var showingImage by remember(item.id) { mutableStateOf(false) }
    val preview by produceState<Result<EtaArtifactPreview>?>(null, library, item.id) {
        value = etaArtifactTry {
            if (!item.format.text && !item.format.image) EtaArtifactPreview()
            else withContext(Dispatchers.IO) {
                val bytes = library.bytes(item) ?: throw IOException("Artifact is missing")
                if (item.format.image) EtaArtifactPreview(image = etaArtifactBitmap(bytes, 420))
                else {
                    val text = etaArtifactText(bytes) ?: throw IOException("Artifact text is unreadable")
                    val clipped = text.etaTextPrefix(4_000).lineSequence().take(15).joinToString("\n")
                    EtaArtifactPreview(text = clipped, clipped = clipped.length < text.length)
                }
            }
        }
    }

    fun export(share: Boolean) {
        scope.launch {
            busy = true
            error = null
            try {
                val uri = withContext(Dispatchers.IO) { etaArtifactTry { stageEtaArtifact(context, library, item) }.getOrNull() }
                error = if (uri == null) R.string.eta_artifacts_unavailable else {
                    etaArtifactTry { openEtaArtifact(context, uri, item, share) }.exceptionOrNull()?.let { R.string.eta_artifacts_open_failed }
                }
            } finally {
                busy = false
            }
        }
    }

    EtaMobileSheet(title, onClose, onBack, secure = true) {
        Column(Modifier.fillMaxWidth().heightIn(max = 550.dp).verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaText(etaArtifactOrigin(item), size = 14, color = etaUi.secondary, maxLines = 2)
            EtaText(Formatter.formatShortFileSize(context, item.sizeBytes.toLong()), size = 12, color = etaUi.secondary)
            val result = preview?.getOrNull()
            result?.image?.let { image ->
                Image(image, contentDescription = title,
                    Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(12.dp)).background(etaUi.raised)
                        .clickable(role = Role.Button, onClickLabel = viewImage) { showingImage = true }, contentScale = ContentScale.Fit)
            }
            result?.text?.let { text ->
                EtaActionRow(stringResource(R.string.eta_file_read), EtaIcon.File) { reading = true }
                EtaText(text, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(etaUi.raised).padding(10.dp), size = 14)
                if (result.clipped) EtaText(stringResource(R.string.eta_artifacts_preview_short), size = 12, color = etaUi.secondary)
            }
            val message = error ?: R.string.eta_artifacts_unavailable.takeIf { preview?.isFailure == true }
            message?.let { EtaText(stringResource(it), size = 14, color = etaUi.danger) }
            if (onAttach != null && item.canAttach) {
                EtaActionRow(stringResource(R.string.eta_artifacts_attach), EtaIcon.Plus, enabled = !busy, prominent = true) {
                    scope.launch {
                        busy = true
                        error = null
                        try {
                            val attachment = loadEtaArtifactAttachment(library, item)
                            if (attachment == null) error = R.string.eta_chat_attach_unreadable
                            else if (onAttach(attachment)) onAttached() else error = R.string.eta_artifacts_attach_failed
                        } finally {
                            busy = false
                        }
                    }
                }
            }
            EtaActionRow(stringResource(R.string.files_open_with), EtaIcon.Expand, enabled = !busy) { export(share = false) }
            EtaActionRow(stringResource(R.string.files_share), EtaIcon.Send, enabled = !busy) { export(share = true) }
        }
    }
    if (reading) EtaChatArtifact(library, item) { reading = false }
    if (showingImage) EtaImageViewer(item.id, title, {
        withContext(Dispatchers.IO) { etaArtifactTry { library.bytes(item)?.let { etaArtifactBitmap(it, ETA_CAPTURE_IMAGE_EDGE) } }.getOrNull() }
    }) { showingImage = false }
}

private val EtaArtifact.canAttach: Boolean get() = format.image || format.text && sizeBytes <= 64 * 1024

private suspend fun loadEtaArtifactAttachment(library: EtaArtifactLibrary, item: EtaArtifact): EtaAttachment? =
    withContext(Dispatchers.IO) {
        try {
            if (!item.canAttach) return@withContext null
            val bytes = library.bytes(item) ?: return@withContext null
            if (item.format.image) {
                val jpeg = if (item.kind == EtaArtifactKind.Image) bytes else normalizeEtaImage(ByteBuffer.wrap(bytes)) { ensureActive() }
                EtaAttachment.Image(etaAttachmentName(item.name, image = true), jpeg)
            } else EtaAttachment.Text(item.name, etaArtifactText(bytes) ?: return@withContext null)
        } catch (_: OutOfMemoryError) {
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

private suspend fun etaArtifactBitmap(bytes: ByteArray, maxEdge: Int): ImageBitmap? = try {
    decodeEtaImage(bytes, maxEdge)
} catch (_: OutOfMemoryError) {
    null
}

private val artifactExportLock = Any()

private fun stageEtaArtifact(context: Context, library: EtaArtifactLibrary, item: EtaArtifact): Uri? {
    val bytes = library.bytes(item) ?: return null
    return synchronized(artifactExportLock) {
        val folder = File(context.cacheDir, "share/eta-artifacts")
        val cutoff = System.currentTimeMillis() - 3_600_000L
        folder.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("export-") }.sortedByDescending(File::lastModified)
            .forEachIndexed { index, old -> if (index >= 7 || old.lastModified() < cutoff) old.deleteRecursively() }
        val directory = File(folder, "export-${UUID.randomUUID()}")
        if (!directory.mkdirs()) throw IOException("Cannot create artifact export")
        try {
            val copy = File(directory, item.name)
            copy.writeBytes(bytes)
            FileProvider.getUriForFile(context, context.packageName + ".files", copy)
        } catch (failure: Exception) {
            directory.deleteRecursively()
            throw failure
        }
    }
}

private fun openEtaArtifact(context: Context, uri: Uri, item: EtaArtifact, share: Boolean) {
    val action = if (share) Intent(Intent.ACTION_SEND).setType(item.format.mime).putExtra(Intent.EXTRA_STREAM, uri)
        else Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.format.mime)
    action.clipData = ClipData.newRawUri(item.name, uri)
    action.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val chooser = Intent.createChooser(action, item.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(chooser)
}

private inline fun <T> etaArtifactTry(action: () -> T): Result<T> = try {
    Result.success(action())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
