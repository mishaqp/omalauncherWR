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
import androidx.compose.runtime.produceState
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
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf<List<EtaFileUndoEntry>?>(null) }
    var task by remember(requestId) { mutableStateOf(requestId) }
    var selected by remember(task) { mutableStateOf(emptySet<String>()) }
    var expanded by remember(task) { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(model.running, reload, requestId) {
        rows = null
        selected = emptySet()
        expanded = null
        confirming = false
        if (model.running) return@LaunchedEffect
        try {
            val current = etaChangesForTask(model.undoEntries(), requestId)
            if (requestId == null && current.none { it.requestId == task }) task = null
            if (requestId != null) expanded = current.singleOrNull()?.token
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
    val eligible = remember(group) { group.orEmpty().filter { it.canUndoInGroup } }
    val choices = eligible.filter { it.token in selected }
    val edit = group?.firstOrNull { it.token == expanded }
    val diff by key(edit?.token) {
        produceState<EtaFileDiff?>(null) {
            if (edit != null) value = withContext(Dispatchers.Default) { EtaFileDiff(etaChangeRows(edit.before, edit.after)) }
        }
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
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(if (edit != null && !confirming) 0.dp else 7.dp)) {
                message?.let { label -> item {
                    EtaText(stringResource(label), size = 14,
                        color = if (label == R.string.eta_project_history_applied) etaUi.success else etaUi.danger)
                } }
                when {
                    model.running -> item { EtaText(stringResource(R.string.eta_chat_status_running), color = etaUi.secondary) }
                    groups == null && message == null -> item { EtaText(stringResource(R.string.settings_checking)) }
                    groups == null -> item { EtaPill(stringResource(R.string.eta_recovery_recheck)) { message = null; reload++ } }
                    groups.isEmpty() -> item { EtaText(stringResource(R.string.eta_review_no_files), color = etaUi.secondary) }
                    group == null -> {
                        item { EtaText(stringResource(R.string.eta_review_scope), size = 13, color = etaUi.secondary) }
                        items(groups.values.toList(), key = { it.first().requestId }) { edits ->
                            val first = edits.first()
                            val title = titles[first.requestId]?.takeIf(String::isNotBlank)
                            val count = stringResource(R.string.eta_surface_files, edits.size)
                            EtaActionRow(title ?: first.name, EtaIcon.Clock, "${first.timestamp()} · $count") {
                                message = null
                                task = first.requestId
                            }
                        }
                    }
                    else -> {
                        item {
                            val title = titles[task]?.takeIf(String::isNotBlank) ?: group.first().timestamp()
                            EtaText(title, size = 15, strong = true, maxLines = 3)
                            EtaText(stringResource(if (confirming) R.string.eta_changes_confirm_note else R.string.eta_changes_hint),
                                size = 13, color = etaUi.secondary)
                        }
                        if (!confirming && eligible.size > 1) item {
                            EtaPill(stringResource(R.string.files_select_all), enabled = choices.size < eligible.size) {
                                selected = eligible.mapTo(mutableSetOf()) { it.token }
                            }
                        }
                        for (row in if (confirming) choices else group) {
                            item(row.token) {
                                if (confirming) {
                                    EtaText(if (row.created) stringResource(R.string.linux_app_deletes_file, row.name) else row.name,
                                        size = 14, color = if (row.created) etaUi.danger else etaUi.text)
                                } else {
                                    ChangeRow(row, row.token in selected, row.token == expanded,
                                        toggle = { selected = if (it) selected + row.token else selected - row.token },
                                        inspect = { expanded = if (expanded == row.token) null else row.token })
                                }
                            }
                            if (!confirming && row.token == expanded) {
                                etaDiffRows(diff)
                            }
                        }
                    }
                }
            }
        }
        if (group != null) {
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
private fun ChangeRow(row: EtaFileUndoEntry, selected: Boolean, expanded: Boolean, toggle: (Boolean) -> Unit, inspect: () -> Unit) {
    val colors = etaUi
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).toggleable(value = selected, enabled = row.canUndoInGroup,
            role = Role.Checkbox, onValueChange = toggle).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EtaMark(if (selected) EtaIcon.Check else EtaIcon.File,
                if (selected) colors.accent else colors.secondary, Modifier.size(19.dp))
            Column(Modifier.weight(1f)) {
                EtaText(row.name, size = 14, strong = selected)
                if (!row.canUndoInGroup) EtaText(stringResource(when {
                    row.mismatch != null -> R.string.eta_undo_conflict
                    else -> R.string.eta_changes_locked
                }), size = 12, color = colors.secondary)
            }
        }
        EtaIconButton(if (expanded) EtaIcon.Collapse else EtaIcon.Expand, stringResource(R.string.eta_view_changes), onClick = inspect)
    }
}
