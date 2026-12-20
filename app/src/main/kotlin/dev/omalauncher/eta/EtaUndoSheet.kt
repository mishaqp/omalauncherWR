package dev.omalauncher.eta

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@StringRes
private fun EtaFileUndoEntry.actionLabel() = when {
    selectedSource == null && projectFile -> R.string.files_delete
    selectedSource == null -> R.string.eta_undo_remove
    selectAfter && undone -> R.string.eta_undo_redo
    else -> R.string.eta_project_history_restore
}

@Composable
internal fun EtaFileUndoEntry.timestamp() = DateUtils.formatDateTime(LocalContext.current, at,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME)

@Composable
internal fun EtaUndoSheet(model: EtaChatModel, onClose: () -> Unit, onBack: () -> Unit) {
    key(model, model.sessionId, etaPersonalOwner(model), model.projectWorkspace) {
        EtaUndoContent(model, onClose, onBack)
    }
}

@Composable
private fun EtaUndoContent(model: EtaChatModel, onClose: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<EtaFileUndoEntry>?>(null) }
    var file by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<EtaFileUndoEntry?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Int?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(model.running, reload) {
        selected = null
        confirming = false
        entries = null
        failed = false
        if (model.running) return@LaunchedEffect
        try {
            val rows = model.undoEntries()
            if (rows.none { it.name == file }) file = null
            entries = rows
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    fun back() {
        if (busy) return
        result = null
        when {
            confirming -> confirming = false
            selected != null -> selected = null
            file != null -> file = null
            else -> onBack()
        }
    }

    fun apply(entry: EtaFileUndoEntry) {
        if (busy || !confirming || entry != selected || !entry.available || !model.canChooseOptions) return
        busy = true
        scope.launch {
            try {
                result = if (model.restoreWidget(entry)) R.string.eta_project_history_applied else R.string.eta_undo_conflict
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                result = if (entry.projectFile) R.string.eta_undo_conflict else R.string.eta_undo_error
            } finally {
                selected = null
                confirming = false
                entries = null
                busy = false
                reload++
            }
        }
    }

    var tasks by remember { mutableStateOf(false) }
    if (tasks) {
        EtaProjectChangesSheet(model, onClose) {
            tasks = false
            reload++
        }
        return
    }

    val byFile = remember(entries) { entries?.groupBy { it.name } }
    val choice = selected
    val versions = file?.let { byFile?.get(it) }
    var changes by remember(choice?.token) { mutableStateOf(false) }
    var preview by remember(choice?.token, choice?.selectAfter) { mutableStateOf(false) }
    val source = choice?.selectedSource
    if (preview && choice != null && !choice.projectFile && source != null && !model.running) {
        EtaProjectPreview(choice.name, onClose, { preview = false }) { source }
        return
    }
    val diff by produceState<List<EtaChangeRow>?>(null, changes, choice?.token) {
        value = null
        if (changes && choice != null) {
            value = withContext(Dispatchers.Default) { etaChangeRows(choice.before, choice.after) }
        }
    }
    val request = choice?.let { edit ->
        model.messages.firstOrNull {
            it.role == "user" && it.requestId == edit.requestId && !it.recoveryContinuation && !it.liveClarification
        }?.text?.takeIf(String::isNotBlank)
    }
    val chunks = remember(choice, confirming) {
        if (confirming) emptyList() else choice?.selectedSource?.lineSequence()?.chunked(12)
            ?.map { it.joinToString("\n") }?.toList().orEmpty()
    }
    EtaMobileSheet(stringResource(R.string.eta_project_history_title), secure = true,
        onClose = { if (!busy) onClose() }, onBack = ::back,
    ) {
        key(file, choice?.token, choice?.selectAfter, confirming, changes) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    val scopeLabel = if (choice?.projectFile == false) R.string.eta_project_history_scope else R.string.eta_review_scope
                    EtaText(stringResource(scopeLabel), size = 13, color = etaUi.secondary)
                }
                if (file == null && !entries.isNullOrEmpty()) item {
                    EtaPill(stringResource(R.string.eta_changes_title), icon = EtaIcon.Workspace) { tasks = true }
                }
                file?.let { name -> item { EtaText(name, strong = true) } }
                result?.let { label -> item {
                    EtaText(stringResource(label), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, size = 14,
                        color = if (label == R.string.eta_project_history_applied) etaUi.success else etaUi.danger)
                } }
                when {
                    failed -> item { EtaText(stringResource(R.string.eta_recovery_read_failed), color = etaUi.danger) }
                    model.running -> item { EtaText(stringResource(R.string.eta_chat_status_running), color = etaUi.secondary) }
                    byFile == null -> item { EtaText(stringResource(R.string.settings_checking), color = etaUi.secondary) }
                    byFile.isEmpty() -> item { EtaText(stringResource(if (model.runtime.linuxRunning) R.string.eta_review_no_files else R.string.eta_undo_empty), color = etaUi.secondary) }
                    versions == null -> items(byFile.values.toList(), key = { it.first().name }) { group ->
                        val latest = group.first()
                        val status = if (latest.mismatch == EtaHistoryMismatch.Modified) stringResource(R.string.eta_undo_conflict)
                            else stringResource(R.string.eta_project_history_version, group.size)
                        EtaActionRow(latest.name, EtaIcon.File, detail = "${latest.timestamp()} · $status") {
                            result = null
                            file = latest.name
                        }
                    }
                    choice == null -> itemsIndexed(versions, key = { _, entry -> entry.token }) { index, entry ->
                        val current = entry.currentToken == entry.token && entry.mismatch == null
                        val label = when (entry.mismatch) {
                            EtaHistoryMismatch.Modified -> stringResource(R.string.eta_undo_conflict)
                            EtaHistoryMismatch.Disconnected -> stringResource(R.string.eta_project_history_gap)
                            null -> if (current) stringResource(R.string.eta_project_history_current) else null
                        }
                        EtaActionRow(stringResource(R.string.eta_project_history_version, versions.size - index),
                            if (entry.mismatch != null) EtaIcon.Alert else EtaIcon.Clock,
                            detail = listOfNotNull(entry.timestamp(), label).joinToString(" · "), prominent = current) {
                            result = null
                            selected = entry.copy(selectAfter = !entry.undone)
                        }
                    }
                    else -> {
                        item {
                            val number = versions.size - versions.indexOfFirst { it.token == choice.token }
                            val label = stringResource(R.string.eta_project_history_version, number)
                            val side = stringResource(when {
                                changes -> R.string.eta_view_changes
                                choice.selectAfter -> R.string.eta_chat_capture_after
                                else -> R.string.eta_chat_capture_before
                            })
                            EtaText("$label · ${choice.timestamp()} · $side", size = 13, color = etaUi.secondary)
                        }
                        if (request != null) item { EtaText(request, size = 14, color = etaUi.secondary, maxLines = 4) }
                        if (confirming) {
                            item {
                                val remove = choice.selectedSource == null
                                val warning = when {
                                    !remove -> stringResource(R.string.eta_undo_replace_warning)
                                    choice.projectFile -> stringResource(R.string.linux_app_deletes_file, choice.name)
                                    else -> stringResource(R.string.eta_undo_remove_warning)
                                }
                                EtaText(warning,
                                    size = 14, color = if (remove) etaUi.danger else etaUi.text)
                            }
                            item {
                                EtaPill(stringResource(choice.actionLabel()), enabled = !busy && model.canChooseOptions,
                                    primary = true, modifier = Modifier.fillMaxWidth()) { apply(choice) }
                            }
                            item {
                                EtaPill(stringResource(R.string.files_cancel), enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = ::back)
                            }
                        } else {
                            item {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    EtaPill(stringResource(R.string.eta_chat_capture_before), selected = !changes && !choice.selectAfter,
                                        modifier = Modifier.weight(1f)) { changes = false; selected = choice.copy(selectAfter = false) }
                                    EtaPill(stringResource(R.string.eta_chat_capture_after), selected = !changes && choice.selectAfter,
                                        modifier = Modifier.weight(1f)) { changes = false; selected = choice.copy(selectAfter = true) }
                                }
                            }
                            item {
                                EtaPill(stringResource(R.string.eta_view_changes), selected = changes,
                                    modifier = Modifier.fillMaxWidth()) { changes = !changes }
                            }
                            if (changes) {
                                if (diff == null) item { EtaText(stringResource(R.string.settings_checking)) }
                                items(diff.orEmpty()) { row ->
                                    EtaProjectDiffLine(row)
                                }
                            } else {
                                item {
                                    when {
                                        choice.available -> EtaPill(stringResource(choice.actionLabel()), primary = true,
                                            enabled = model.canChooseOptions, modifier = Modifier.fillMaxWidth()) { confirming = true }
                                        choice.current -> EtaText(stringResource(R.string.eta_project_history_current), color = etaUi.success)
                                        else -> EtaText(stringResource(if (choice.mismatch == EtaHistoryMismatch.Disconnected)
                                            R.string.eta_project_history_gap else R.string.eta_undo_conflict), color = etaUi.danger)
                                    }
                                }
                                if (!choice.projectFile && source != null) item {
                                    EtaPill(stringResource(R.string.eta_workshop_preview), icon = EtaIcon.Frame,
                                        modifier = Modifier.fillMaxWidth()) { preview = true }
                                }
                                if (choice.selectedSource == null) item { EtaText(stringResource(R.string.eta_project_history_missing)) }
                                items(chunks) { text ->
                                    BasicText(text, style = TextStyle(fontFamily = FontFamily.Monospace, color = etaUi.text,
                                        fontSize = 13.sp, lineHeight = 18.sp))
                                }
                            }
                        }
                    }
                }
                if (failed || !byFile.isNullOrEmpty() && choice == null) item {
                    EtaPill(stringResource(R.string.eta_recovery_recheck), enabled = !model.running) {
                        result = null
                        reload++
                    }
                }
            }
        }
    }
}

@Composable
internal fun EtaProjectDiffLine(row: EtaChangeRow) {
    val ink = when (row.edit) {
        EtaLineEdit.Added -> etaUi.success
        EtaLineEdit.Removed -> etaUi.danger
        EtaLineEdit.Same, EtaLineEdit.Gap -> etaUi.secondary
    }
    val prefix = when (row.edit) {
        EtaLineEdit.Added -> "+ "
        EtaLineEdit.Removed -> "− "
        else -> "  "
    }
    val surface = if (row.edit == EtaLineEdit.Added || row.edit == EtaLineEdit.Removed)
        ink.copy(alpha = .09f) else etaUi.background
    BasicText(prefix + row.text, Modifier.fillMaxWidth().background(surface)
        .padding(horizontal = 6.dp, vertical = 2.dp),
        style = TextStyle(fontFamily = FontFamily.Monospace, color = ink,
            fontSize = 13.sp, lineHeight = 18.sp))
}
