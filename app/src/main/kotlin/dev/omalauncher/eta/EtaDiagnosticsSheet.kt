package dev.omalauncher.eta

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import dev.omalauncher.diagnostics.DiagnosticShares
import dev.omalauncher.diagnostics.LauncherDiagnostics
import dev.omalauncher.diagnostics.LauncherReport
import dev.omalauncher.diagnostics.ProblemWindow
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun EtaDiagnosticRun.networkSummary(): List<Int> {
    if (cli != EtaConsoleAgent.Codex || networkTimeline.isEmpty()) return emptyList()
    val recovery = networkTimeline.lastOrNull {
        it.event == EtaNetworkRecovery.Waiting || it.event == EtaNetworkRecovery.Resuming || it.event == EtaNetworkRecovery.Blocked
    }?.event
    val status = when (recovery) {
        EtaNetworkRecovery.Waiting -> if (outcome == null) R.string.eta_network_waiting else R.string.eta_network_stopped
        EtaNetworkRecovery.Resuming -> if (outcome == EtaRunOutcome.Completed) R.string.eta_network_completed else R.string.eta_network_requested
        EtaNetworkRecovery.Blocked -> R.string.eta_network_stopped
        else -> null
    }
    return listOfNotNull(status, R.string.eta_network_changed.takeIf { networkTimeline.any { sample -> sample.signal.changed } })
}

@Composable
internal fun OmlDiagnostics(onClose: () -> Unit) {
    EtaChatColors(EtaChatAppearance(), androidx.compose.foundation.isSystemInDarkTheme()) {
        EtaDiagnosticsSheet(onClose, onClose, fromLauncher = true)
    }
}

@Composable
internal fun EtaDiagnosticsSheet(onBack: () -> Unit, onClose: () -> Unit, fromLauncher: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = etaUi
    val shareTitle = stringResource(if (fromLauncher) R.string.oml_debug_title else R.string.eta_diagnostics_title)
    var snapshot by remember { mutableStateOf<EtaDiagnosticSnapshot?>(null) }
    var launcher by remember { mutableStateOf<LauncherReport?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    var includeLogs by rememberSaveable { mutableStateOf(false) }
    var includeEta by rememberSaveable { mutableStateOf(!fromLauncher) }
    var includeOml by rememberSaveable { mutableStateOf(true) }
    var includeProblem by rememberSaveable { mutableStateOf(true) }
    var includePast by rememberSaveable { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf(true) }

    val revision by DiagnosticShares.revision.collectAsState()
    val timed by LauncherDiagnostics.problemWindow.collectAsState()
    LaunchedEffect(context, refresh, includeEta, revision, timed) {
        reading = true
        error = null
        snapshot = null
        try {
            launcher = LauncherDiagnostics.report(context)
            if (includeEta) snapshot = EtaDiagnostics.read(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = R.string.eta_diagnostics_read_failed
        } finally {
            reading = false
        }
    }
    fun update(action: suspend () -> Unit) {
        busy = true
        error = null
        scope.launch {
            try {
                action()
                refresh++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = R.string.eta_diagnostics_write_failed
            } finally {
                busy = false
            }
        }
    }
    val current = snapshot.takeIf { includeEta }
    val report = launcher?.takeIf { it.revision == revision && it.problem?.window == timed }
    val export = remember(current, includeLogs, report, includeOml, includePast, includeProblem) {
        val selected = report?.takeIf { includeOml }?.let { if (includeProblem) it else it.copy(problem = null) }
        (current?.selected(includeLogs) ?: EtaDiagnosticExport(null, emptyList()))
            .copy(launcher = selected, includePast = includePast)
    }
    var contents by remember(export, preview) { mutableStateOf<Map<String, List<String>>?>(null) }
    LaunchedEffect(export, preview) {
        if (preview) {
            contents = withContext(Dispatchers.Default) {
                export.files().mapValues { (_, text) -> text.replace("},{", "},\n{").chunked(2048) }
            }
        }
    }
    val enabled = !busy && !reading
    EtaMobileSheet(shareTitle, onClose = onClose, onBack = onBack, secure = true) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (reading) item {
                EtaText(stringResource(R.string.settings_checking), size = 13, color = colors.secondary)
            }
            if (report != null) {
                item {
                    ProblemControls(timed, enabled) { stop ->
                        update {
                            if (stop) {
                                LauncherDiagnostics.stopProblem()
                            } else {
                                LauncherDiagnostics.startProblem(context)
                                includeProblem = true
                                includeOml = true
                                includeEta = true
                            }
                        }
                    }
                    if (includeOml && report.problem != null) {
                        EtaDiagnosticsSwitch(stringResource(R.string.eta_triage_attach), includeProblem, enabled) { includeProblem = it }
                    }
                }
                item {
                    EtaDiagnosticsSwitch(stringResource(R.string.oml_debug_persist), report.recording, enabled) { recording ->
                        update { LauncherDiagnostics.configure(context, recording) }
                    }
                    EtaText(stringResource(R.string.oml_debug_policy), size = 13, color = colors.secondary)
                }
                item {
                    EtaDiagnosticsSwitch(stringResource(R.string.oml_debug_files), includeOml, enabled) { includeOml = it }
                    if (includeOml && (report.previous.isNotEmpty() || report.exits != null)) {
                        EtaDiagnosticsSwitch(stringResource(R.string.oml_debug_past), includePast, enabled) {
                            includePast = it
                        }
                    }
                    EtaDiagnosticsSwitch(stringResource(R.string.oml_debug_task), includeEta, enabled) { includeEta = it }
                }
            }
            if (current != null) {
                val summary = current.lastRun?.networkSummary().orEmpty()
                if (summary.isNotEmpty()) item {
                    val labels = listOf(EtaConsoleAgent.Codex.label) + summary.map { stringResource(it) }
                    EtaText(labels.joinToString(" · "), size = 13, color = colors.secondary)
                }
                item {
                    EtaDiagnosticsSwitch(stringResource(R.string.eta_diagnostics_logs), current.recording, enabled) { recording ->
                        update { EtaDiagnostics.setRecording(context, recording) }
                    }
                    EtaText(stringResource(R.string.eta_diagnostics_logs_detail, ETA_DIAGNOSTIC_LOG_LIMIT), size = 13, color = colors.secondary)
                }
                if (current.logs.isNotEmpty()) item {
                    EtaDiagnosticsSwitch(stringResource(R.string.eta_diagnostics_include_logs, current.logs.size), includeLogs, enabled) {
                        includeLogs = it
                    }
                }
            }
            if ((current?.writeFailed == true || report?.failed == true) && error == null) item {
                EtaText(stringResource(R.string.eta_diagnostics_write_failed), size = 13, color = colors.danger)
            }
            if (export.hasContent) {
                item {
                    EtaText(stringResource(R.string.eta_diagnostics_privacy), size = 13, color = colors.secondary)
                }
                item {
                    EtaDiagnosticsSwitch(stringResource(R.string.eta_diagnostics_preview), preview, enabled) { preview = it }
                }
            } else if (current != null) item {
                EtaText(stringResource(R.string.eta_diagnostics_empty), size = 13, color = colors.secondary)
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EtaPill(stringResource(R.string.home_refresh), enabled = enabled, modifier = Modifier.weight(1f)) { refresh++ }
                    if (report != null) EtaPill(stringResource(R.string.oml_debug_clear), enabled = enabled, modifier = Modifier.weight(1f)) {
                        update { LauncherDiagnostics.configure(context) }
                    }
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
        EtaPill(stringResource(R.string.eta_diagnostics_share), enabled = enabled && export.hasContent && (!preview || contents != null), primary = true,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            val payload = export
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
private fun ProblemControls(window: ProblemWindow?, enabled: Boolean, change: (Boolean) -> Unit) {
    val recording = window != null && window.duration == null
    val button = if (window != null && recording) {
        fun seconds() = (window.remaining(System.currentTimeMillis(), SystemClock.elapsedRealtime()) + 999) / 1000
        var left by remember(window) { mutableLongStateOf(seconds()) }
        LaunchedEffect(window) {
            do {
                left = seconds()
                if (left > 0) delay(1000)
            } while (left > 0)
        }
        stringResource(R.string.eta_run_stop) + " · ${left / 60}:" + (left % 60).toString().padStart(2, '0')
    } else stringResource(R.string.eta_triage_record)
    EtaPill(button, enabled = enabled, primary = recording, modifier = Modifier.fillMaxWidth()) { change(recording) }
    if (window != null) {
        val stamp = remember(window.started) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(window.started)) }
        EtaText(stamp, size = 13, strong = true)
    }
    EtaText(stringResource(R.string.eta_triage_note), size = 13, color = etaUi.secondary)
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

private suspend fun stageEtaDiagnostics(context: Context, export: EtaDiagnosticExport): Uri = withContext(Dispatchers.IO) {
    val zip = DiagnosticShares.stage(context.cacheDir, export.launcher?.revision, export::writeZip)
    try {
        FileProvider.getUriForFile(context, context.packageName + ".files", zip)
    } catch (failure: Exception) {
        zip.parentFile?.deleteRecursively()
        throw failure
    }
}
