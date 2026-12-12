package dev.omalauncher.eta

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.omalauncher.R
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EtaDiagnosticsSheet(onBack: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = etaUi
    val shareTitle = stringResource(R.string.eta_diagnostics_title)
    var snapshot by remember { mutableStateOf<EtaDiagnosticSnapshot?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var includeLogs by rememberSaveable { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(context) {
        EtaDiagnostics.changes.collect {
            try {
                snapshot = EtaDiagnostics.read(context)
                if (error == R.string.eta_diagnostics_read_failed) error = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                snapshot = null
                error = R.string.eta_diagnostics_read_failed
            }
        }
    }
    val current = snapshot
    val export = remember(current, includeLogs) { current?.selected(includeLogs) }
    var contents by remember(export, preview) { mutableStateOf<Map<String, List<String>>?>(null) }
    LaunchedEffect(export, preview) {
        if (preview && export != null) {
            contents = withContext(Dispatchers.Default) { export.files().mapValues { it.value.chunked(4096) } }
        }
    }

    EtaMobileSheet(shareTitle, onClose = onClose, onBack = onBack, secure = true) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (current == null && error == null) item {
                EtaText(stringResource(R.string.settings_checking), size = 13, color = colors.secondary)
            }
            if (current != null) {
                item {
                    EtaDiagnosticsSwitch(stringResource(R.string.eta_diagnostics_logs), current.recording, enabled = !busy) { recording ->
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                EtaDiagnostics.setRecording(context, recording)
                                snapshot = EtaDiagnostics.read(context)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                error = R.string.eta_diagnostics_write_failed
                            } finally {
                                busy = false
                            }
                        }
                    }
                    EtaText(stringResource(R.string.eta_diagnostics_logs_detail, ETA_DIAGNOSTIC_LOG_LIMIT), size = 13, color = colors.secondary)
                }
                if (current.writeFailed && error == null) item {
                    EtaText(stringResource(R.string.eta_diagnostics_write_failed), size = 13, color = colors.danger)
                }
                if (current.logs.isNotEmpty()) item {
                    EtaDiagnosticsSwitch(stringResource(R.string.eta_diagnostics_include_logs, current.logs.size), includeLogs,
                        enabled = !busy, change = { includeLogs = it })
                }
                if (export?.hasContent == true) {
                    item {
                        EtaText(stringResource(R.string.eta_diagnostics_privacy), size = 13, color = colors.secondary)
                    }
                    item {
                        EtaDiagnosticsSwitch(stringResource(R.string.eta_diagnostics_preview), preview, change = { preview = it })
                    }
                } else item {
                    EtaText(stringResource(R.string.eta_diagnostics_empty), size = 13, color = colors.secondary)
                }
            }
            error?.let { resource -> item { EtaText(stringResource(resource), size = 13, color = colors.danger) } }
            contents?.forEach { (name, chunks) ->
                item(key = name) { EtaText(name, size = 13, strong = true) }
                items(chunks) { chunk ->
                    SelectionContainer { EtaText(chunk, size = 12, color = colors.secondary) }
                }
            }
        }
        EtaPill(stringResource(R.string.eta_diagnostics_share), enabled = export?.hasContent == true && !busy, primary = true,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            val payload = export ?: return@EtaPill
            busy = true
            error = null
            scope.launch {
                try {
                    val uri = stageEtaDiagnostics(context, payload)
                    val share = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    share.clipData = ClipData.newRawUri("owl-diagnostics.zip", uri)
                    context.startActivity(Intent.createChooser(share, shareTitle)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = R.string.eta_diagnostics_share_failed
                } finally {
                    busy = false
                }
            }
        }
    }
}

@Composable
private fun EtaDiagnosticsSwitch(text: String, on: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    val colors = etaUi
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = change)
        .padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        EtaText(text, Modifier.weight(1f), size = 14, color = if (enabled) colors.text else colors.secondary)
        Box(Modifier.size(38.dp, 24.dp).background(if (on) colors.accent else colors.raised, RoundedCornerShape(13.dp)).padding(4.dp),
            contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
            Box(Modifier.size(16.dp).background(if (on) colors.onAccent else colors.secondary, CircleShape))
        }
    }
}

private val diagnosticExportLock = Any()

private suspend fun stageEtaDiagnostics(context: Context, export: EtaDiagnosticExport): Uri = withContext(Dispatchers.IO) {
    synchronized(diagnosticExportLock) {
        val folder = File(context.cacheDir, "share/eta-diagnostics")
        val cutoff = System.currentTimeMillis() - 3_600_000L
        folder.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("export-") }
            .sortedByDescending(File::lastModified).forEachIndexed { index, old ->
                if (index >= 7 || old.lastModified() < cutoff) old.deleteRecursively()
            }
        val directory = File(folder, "export-${UUID.randomUUID()}")
        if (!directory.mkdirs()) throw IOException("Cannot create diagnostics export")
        try {
            val zip = File(directory, "owl-diagnostics.zip")
            zip.outputStream().use(export::writeZip)
            FileProvider.getUriForFile(context, context.packageName + ".files", zip)
        } catch (failure: Exception) {
            directory.deleteRecursively()
            throw failure
        }
    }
}
