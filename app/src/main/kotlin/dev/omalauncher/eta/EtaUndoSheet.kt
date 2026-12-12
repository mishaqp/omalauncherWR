package dev.omalauncher.eta

import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@StringRes
private fun EtaFileUndoEntry.actionLabel() = when {
    undone -> R.string.eta_undo_redo
    created -> R.string.eta_undo_remove
    else -> R.string.eta_undo_restore
}

@Composable
private fun EtaFileUndoEntry.timestamp() = DateUtils.formatDateTime(LocalContext.current, at,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME)

@Composable
internal fun EtaUndoSheet(model: EtaChatModel, onClose: () -> Unit, onBack: () -> Unit) = key(model) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<EtaFileUndoEntry>?>(null) }
    var selected by remember { mutableStateOf<EtaFileUndoEntry?>(null) }
    var result by remember { mutableStateOf<Int?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(model.running, reload) {
        selected = null
        entries = null
        failed = false
        if (model.running) return@LaunchedEffect
        try {
            entries = model.undoEntries()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    fun apply(entry: EtaFileUndoEntry) {
        if (busy || entry != selected || !entry.available || !model.canChooseOptions) return
        busy = true
        scope.launch {
            try {
                result = if (model.restoreWidget(entry)) R.string.eta_chat_status_ready else R.string.eta_undo_conflict
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                result = R.string.eta_undo_error
            } finally {
                selected = null
                entries = null
                busy = false
                reload++
            }
        }
    }

    EtaMobileSheet(stringResource(R.string.eta_undo_title), secure = true,
        onClose = { if (!busy) onClose() },
        onBack = { if (!busy) { if (selected == null) onBack() else selected = null } },
    ) {
        val choice = selected
        val rows = entries
        key(choice) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (choice != null) {
                    item {
                        EtaText(choice.name, strong = true)
                        EtaText(choice.timestamp(), size = 13, color = etaUi.secondary)
                    }
                    val request = model.messages.firstOrNull {
                        it.role == "user" && it.requestId == choice.requestId && !it.recoveryContinuation && !it.liveClarification
                    }
                    if (request != null && request.text.isNotBlank()) item {
                        EtaText(request.text, size = 14, color = etaUi.secondary, maxLines = 4)
                    }
                    item {
                        val remove = choice.created && !choice.undone
                        EtaText(stringResource(if (remove) R.string.eta_undo_remove_warning else R.string.eta_undo_replace_warning),
                            size = 14, color = if (remove) etaUi.danger else etaUi.text)
                    }
                    item {
                        EtaPill(stringResource(choice.actionLabel()), enabled = !busy && model.canChooseOptions, primary = true,
                            modifier = Modifier.fillMaxWidth()) { apply(choice) }
                    }
                    item {
                        EtaPill(stringResource(R.string.files_cancel), enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            selected = null
                        }
                    }
                } else {
                    result?.let { label -> item {
                        EtaText(stringResource(label), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, size = 14,
                            color = if (label == R.string.eta_chat_status_ready) etaUi.success else etaUi.danger)
                    } }
                    when {
                        failed -> item { EtaText(stringResource(R.string.eta_recovery_read_failed), color = etaUi.danger) }
                        model.running -> item { EtaText(stringResource(R.string.eta_chat_status_running), color = etaUi.secondary) }
                        rows == null -> item { EtaText(stringResource(R.string.settings_checking), color = etaUi.secondary) }
                        rows.isEmpty() -> item { EtaText(stringResource(R.string.eta_undo_empty), color = etaUi.secondary) }
                        else -> items(rows, key = { "${it.requestId}:${it.name}" }) { entry ->
                            val detail = stringResource(if (entry.available) entry.actionLabel() else R.string.eta_undo_conflict)
                            EtaActionRow(entry.name, if (entry.available) EtaIcon.File else EtaIcon.Alert,
                                detail = "${entry.timestamp()} · $detail", enabled = entry.available && model.canChooseOptions) {
                                result = null
                                selected = entry
                            }
                        }
                    }
                    if (failed || !rows.isNullOrEmpty()) item {
                        EtaPill(stringResource(R.string.eta_recovery_recheck), enabled = !model.running) {
                            result = null
                            reload++
                        }
                    }
                }
            }
        }
    }
}
