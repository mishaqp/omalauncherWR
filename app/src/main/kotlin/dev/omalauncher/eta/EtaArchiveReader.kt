package dev.omalauncher.eta

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val archiveTypes = arrayOf("application/zip", "application/x-zip-compressed", "application/x-tar",
    "application/gzip", "application/x-gzip", "application/x-compressed-tar", "application/octet-stream")

@Composable
internal fun EtaArchiveReader(
    sessionId: String,
    documents: EtaArchiveDocuments,
    onAttach: suspend (EtaAttachment.Text) -> Boolean,
    onBack: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val colors = etaUi
    var document by remember(sessionId) { mutableStateOf<EtaArchiveDocument?>(null) }
    var page by remember(sessionId) { mutableStateOf<EtaArchivePage?>(null) }
    var ready by remember(sessionId) { mutableStateOf(false) }
    var working by remember(sessionId) { mutableStateOf(false) }
    var problem by remember(sessionId) { mutableStateOf<Int?>(null) }
    var generation by remember(sessionId) { mutableIntStateOf(0) }

    LaunchedEffect(sessionId, documents) {
        try {
            document = withContext(Dispatchers.IO) { documents.load(sessionId) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            problem = R.string.eta_chat_storage_error
        } finally {
            ready = true
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !working) scope.launch {
            working = true
            problem = null
            try {
                val selected = withContext(Dispatchers.IO) {
                    val selected = selectArchiveDocument(context, uri)
                    documents.select(sessionId, selected)
                }
                page = null
                document = selected
                generation++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                problem = R.string.eta_chat_attach_unreadable
            } finally {
                working = false
            }
        }
    }

    val selected = document
    LaunchedEffect(selected, generation) {
        page = null
        if (selected?.next != null) {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val check = { coroutineContext.ensureActive() }
                    val source = context.contentResolver.openInputStream(selected.uri.toUri())
                        ?: throw EtaArchiveException(EtaArchiveError.Unreadable)
                    source.use { readEtaArchivePage(it, context.cacheDir, selected.name, selected.next, check) }
                }
                if (loaded.attachment == null && loaded.next == null) {
                    document = withContext(Dispatchers.IO) { documents.advance(sessionId, selected, null) }
                        ?: throw EtaArchiveException(EtaArchiveError.Changed)
                } else page = loaded
            } catch (e: CancellationException) {
                throw e
            } catch (e: EtaArchiveException) {
                problem = when (e.reason) {
                    EtaArchiveError.Unsupported -> R.string.eta_archive_open
                    EtaArchiveError.Changed -> R.string.eta_archive_changed
                    EtaArchiveError.Unreadable -> R.string.eta_chat_attach_unreadable
                    EtaArchiveError.Limit -> R.string.eta_chat_attach_too_large
                }
            } catch (e: EtaAttachmentLoadException) {
                problem = if (e.reason == EtaAttachmentFailure.TooLarge) R.string.eta_chat_attach_too_large else R.string.eta_chat_attach_unreadable
            } catch (_: Exception) {
                problem = R.string.eta_chat_attach_unreadable
            }
        }
    }

    val current = page
    val loading = !ready || selected?.next != null && current == null && problem == null
    EtaMobileSheet(stringResource(R.string.eta_archive_title), onClose = { if (!working) onClose() },
        onBack = { if (!working) onBack() }, secure = true) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            item {
                EtaActionRow(stringResource(R.string.eta_archive_open), EtaIcon.File, enabled = !working && ready) {
                    try {
                        picker.launch(archiveTypes)
                    } catch (_: ActivityNotFoundException) {
                        problem = R.string.eta_chat_attach_picker_unavailable
                    }
                }
            }
            if (selected != null) item { EtaText(selected.name, color = colors.secondary, size = 13, maxLines = 2) }
            if ((selected != null && selected.next == null) || (current != null && current.attachment == null)) item {
                EtaText(stringResource(R.string.eta_archive_done), color = colors.secondary, size = 13)
            }
            if (loading) item { EtaText(stringResource(R.string.settings_checking), color = colors.secondary, size = 13) }
            problem?.let { label -> item { EtaText(stringResource(label), color = colors.danger, size = 13) } }
            items(current?.rows.orEmpty()) { row ->
                EtaText(row.path.ifEmpty { stringResource(R.string.eta_archive_skipped) }, size = 13, maxLines = 2)
                if (row.status != EtaArchiveEntryStatus.Text) {
                    val label = if (row.status == EtaArchiveEntryStatus.TooLarge) R.string.eta_archive_entry_large else R.string.eta_archive_skipped
                    EtaText(stringResource(label), color = colors.secondary, size = 12)
                }
            }
        }
        val attachment = current?.attachment
        if (current != null && attachment != null && selected != null) {
            EtaPill(stringResource(R.string.eta_archive_attach), !working, primary = true,
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
                scope.launch {
                    working = true
                    problem = null
                    try {
                        if (onAttach(attachment)) {
                            val updated = withContext(Dispatchers.IO) { documents.advance(sessionId, selected, current.next) }
                            if (updated != null) onClose() else problem = R.string.eta_archive_changed
                        } else problem = R.string.eta_archive_attach_failed
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        problem = R.string.eta_chat_storage_error
                    } finally {
                        working = false
                    }
                }
            }
        }
    }
}

private fun selectArchiveDocument(context: Context, uri: Uri): EtaArchiveDocument {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank()) throw EtaArchiveException(EtaArchiveError.Unsupported)
    val resolver = context.contentResolver
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
    }
    return EtaArchiveDocument(uri.toString(), etaAttachmentName(name, image = false))
}

internal fun etaArchiveDocuments(context: Context, store: EtaChatStore): EtaArchiveDocuments {
    val resolver = context.contentResolver
    return EtaArchiveDocuments(store.privateFiles("archive-cursors-v1", perTarget = true), store.privateFiles("archive-cursors-v1"),
        takeReadGrant = { value ->
            val uri = value.toUri()
            val acquire = resolver.persistedUriPermissions.none { it.uri == uri && it.isReadPermission }
            if (acquire) resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            acquire
        },
        releaseReadGrant = { value ->
            val uri = value.toUri()
            if (resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && !it.isWritePermission }) {
                resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        })
}
