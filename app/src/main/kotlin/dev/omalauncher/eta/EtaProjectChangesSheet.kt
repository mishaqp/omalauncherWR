package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EtaProjectChangesSheet(
    model: EtaChatModel, onClose: () -> Unit, onBack: () -> Unit, requestId: String? = null,
) {
    key(model, model.sessionId, requestId, model.branchRevision, model.projectWorkspace, etaPersonalOwner(model),
        model.accessMode, model.accessSelection, EtaPrivacy.revision, model.credentials, model.archAvailable, model.running, model.loading) {
        EtaProjectChanges(model, onClose, onBack, requestId)
    }
}

@Composable
private fun EtaProjectChanges(model: EtaChatModel, onClose: () -> Unit, onBack: () -> Unit, requestId: String?) {
    val scope = rememberCoroutineScope()
    val access = remember { model.changeAccess() }
    var reload by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf<List<EtaTaskFileChange>?>(null) }
    var task by remember { mutableStateOf(requestId) }
    var selected by remember(task) { mutableStateOf(emptySet<String>()) }
    var expanded by remember(task) { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(reload) {
        rows = null
        selected = emptySet()
        expanded = null
        confirming = false
        if (model.running || model.loading || model.profileMissing) return@LaunchedEffect
        try {
            val messages = model.messages
            val allowed = messages.mapNotNull { it.requestId }.toSet().filterTo(mutableSetOf()) {
                (requestId == null || requestId == it) && model.ownsFileTask(it)
            }
            val edits = model.undoEntries()
            val checks = if (etaLastRequestKey(messages) in allowed) model.inspectRecovery() else emptyList()
            val current = withContext(Dispatchers.Default) {
                etaObservedChanges(messages, edits, checks, access).filter { it.requestId in allowed }
            }
            if (requestId == null && current.none { it.requestId == task }) task = null
            rows = current
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            message = R.string.eta_recovery_read_failed
        }
    }

    fun back() {
        if (busy) return
        when {
            confirming -> confirming = false
            expanded != null -> expanded = null
            task != null && requestId == null -> task = null
            else -> onBack()
        }
    }

    val groups = remember(rows) { rows?.groupBy { it.requestId } }
    val titles = remember(model.messages, groups) {
        val known = groups?.keys.orEmpty()
        model.messages.asSequence().filter {
            it.role == "user" && it.requestId in known && !it.recoveryContinuation && !it.liveClarification
        }.associate { it.requestId to etaHistoryPlainText(it.text.take(160)) }
    }
    val group = groups?.get(task)
    val eligible = remember(group) { group.orEmpty().mapNotNull { it.snapshot }.filter { it.canUndoInGroup && access.mayWrite(it) } }
    val choices = eligible.filter { it.token in selected }
    val edit = group?.firstOrNull { it.path == expanded }
    if (edit?.snapshot != null) {
        val entry = edit.snapshot
        EtaTaskDiff(edit.path, entry, ::back, canUndo = entry in eligible && model.canChooseOptions) {
            expanded = null
            selected = setOf(entry.token)
            confirming = true
        }
        return
    }

    fun restore() {
        if (busy || !confirming || choices.isEmpty() || !model.canChooseOptions) return
        busy = true
        scope.launch {
            try {
                message = when (model.restoreProjectChanges(choices)) {
                    EtaGroupRestore.Applied -> R.string.eta_project_history_applied
                    EtaGroupRestore.Conflict -> R.string.eta_undo_conflict
                    EtaGroupRestore.Partial -> R.string.eta_changes_partial
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message = R.string.eta_changes_partial
            } finally {
                rows = null
                busy = false
                reload++
            }
        }
    }

    EtaMobileSheet(stringResource(R.string.eta_changes_title), { if (!busy) onClose() }, ::back, secure = true) {
        key(task, confirming) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("eta_changes_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                message?.let { label -> item {
                    EtaText(stringResource(label), size = 14,
                        color = if (label == R.string.eta_project_history_applied) etaUi.success else etaUi.danger)
                } }
                when {
                    model.running -> item { EtaText(stringResource(R.string.eta_chat_status_running), color = etaUi.secondary) }
                    model.profileMissing -> item { EtaText(stringResource(R.string.eta_chat_profile_missing), color = etaUi.danger) }
                    groups == null && message == null -> item { EtaText(stringResource(R.string.settings_checking)) }
                    groups == null -> Unit
                    groups.isEmpty() -> item { EtaText(stringResource(R.string.eta_review_no_files), color = etaUi.secondary) }
                    group == null -> {
                        items(groups.values.toList(), key = { it.first().requestId }) { edits ->
                            val first = edits.first()
                            val title = titles[first.requestId]?.takeIf(String::isNotBlank)
                            val count = stringResource(R.string.eta_surface_files, edits.size)
                            val date = edits.mapNotNull { it.snapshot }.maxByOrNull { it.at }?.timestamp()
                            EtaActionRow(title ?: first.path, EtaIcon.Clock, listOfNotNull(date, count).joinToString(" · ")) {
                                message = null
                                task = first.requestId
                            }
                        }
                    }
                    else -> {
                        item {
                            val title = titles[task]?.takeIf(String::isNotBlank)
                            if (title != null) EtaText(title, size = 15, strong = true)
                            if (confirming || eligible.isNotEmpty()) {
                                EtaText(stringResource(if (confirming) R.string.eta_changes_confirm_note else R.string.eta_changes_hint),
                                    size = 13, color = etaUi.secondary)
                            }
                        }
                        if (!confirming && eligible.size > 1) item {
                            EtaPill(stringResource(R.string.files_select_all), enabled = choices.size < eligible.size) {
                                selected = eligible.mapTo(mutableSetOf()) { it.token }
                            }
                        }
                        items(group.filter { !confirming || it.snapshot in choices }, key = { it.path }) { row ->
                            val entry = row.snapshot
                            if (confirming) {
                                val delete = entry?.created == true
                                EtaText(if (delete) stringResource(R.string.linux_app_deletes_file, row.path) else row.path,
                                    size = 14, color = if (delete) etaUi.danger else etaUi.text)
                            } else {
                                ChangeRow(row, entry?.token in selected, entry in eligible, toggle = {
                                    if (entry != null) selected = if (it) selected + entry.token else selected - entry.token
                                }, inspect = { expanded = row.path })
                            }
                        }
                    }
                }
                if (!confirming && !model.profileMissing && !model.running && (groups != null || message != null)) item {
                    EtaText(stringResource(R.string.eta_changes_coverage), size = 13, color = etaUi.secondary)
                    EtaPill(stringResource(R.string.eta_recovery_recheck), enabled = !busy) { message = null; reload++ }
                }
            }
        }
        if (group != null && eligible.isNotEmpty()) {
            if (confirming) EtaPill(stringResource(R.string.files_cancel), enabled = !busy, onClick = ::back)
            EtaPill(stringResource(R.string.eta_changes_confirm, choices.size),
                enabled = !busy && choices.isNotEmpty() && model.canChooseOptions, primary = true,
                modifier = Modifier.fillMaxWidth().padding(10.dp).testTag("eta_group_restore")) {
                if (confirming) restore() else confirming = true
            }
        }
    }
}

@Composable
private fun ChangeRow(row: EtaTaskFileChange, selected: Boolean, enabled: Boolean, toggle: (Boolean) -> Unit, inspect: () -> Unit) {
    val colors = etaUi
    val entry = row.snapshot
    val label = when (row.operation) {
        EtaFileOperation.Created -> R.string.eta_changes_created
        EtaFileOperation.Changed -> R.string.eta_changes_changed
        EtaFileOperation.Deleted -> R.string.eta_changes_deleted
        EtaFileOperation.Reported -> R.string.eta_changes_reported
    }
    val state = when (row.state) {
        EtaRecoveryFileState.Matches -> R.string.eta_recovery_matches
        EtaRecoveryFileState.Different -> R.string.eta_recovery_different
        EtaRecoveryFileState.Missing -> R.string.eta_recovery_missing
        EtaRecoveryFileState.Present -> R.string.eta_recovery_present
        EtaRecoveryFileState.Unverified -> R.string.eta_recovery_unverified
        null -> null
    }
    val status = when {
        entry == null -> R.string.eta_changes_unsaved
        entry.mismatch != null -> R.string.eta_undo_conflict
        !entry.canUndoInGroup -> R.string.eta_changes_locked
        !enabled -> R.string.eta_changes_permission
        else -> null
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth().toggleable(value = selected, enabled = enabled,
            role = Role.Checkbox, onValueChange = toggle).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaMark(if (selected) EtaIcon.Check else EtaIcon.File,
                if (selected) colors.accent else colors.secondary, Modifier.size(19.dp))
            Column(Modifier.weight(1f)) {
                EtaText(listOfNotNull(stringResource(label), state?.let { stringResource(it) }).joinToString(" · "),
                    size = 13, color = if (row.operation == EtaFileOperation.Deleted) colors.danger else colors.accent)
                EtaText(row.path, size = 14, strong = selected)
                if (status != null) EtaText(stringResource(status), size = 13, color = colors.secondary)
            }
        }
        if (entry != null) EtaPill(stringResource(R.string.eta_view_changes), icon = EtaIcon.Expand,
            modifier = Modifier.testTag("eta_review_diff"), onClick = inspect)
    }
}
