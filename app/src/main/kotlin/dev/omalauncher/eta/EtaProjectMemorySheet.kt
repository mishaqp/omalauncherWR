package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

internal fun etaAppendHomeNote(draft: String, note: String?): String? {
    if (note.isNullOrBlank() || '\n' in note || '\r' in note) return null
    if (draft.lineSequence().any { it == note }) return draft
    val separator = if (draft.isEmpty() || draft.endsWith('\n')) "" else "\n"
    return (draft + separator + note).takeIf(::etaProjectMemoryTextValid)
}

@Composable
internal fun EtaProjectMemorySheet(
    workspace: String,
    initial: String,
    saving: Boolean,
    problem: Int?,
    currentHomeNote: () -> String?,
    onSave: (String) -> Unit,
    onClose: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = etaUi
    var text by remember(workspace, initial) { mutableStateOf(initial) }
    var rejected by remember(workspace, initial) { mutableStateOf(false) }
    var noteMessage by remember(workspace, initial) { mutableStateOf<Int?>(null) }
    EtaMobileSheet(stringResource(R.string.eta_project_memory), onClose = onClose, onBack = onBack, secure = true) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { EtaText(workspace, size = 14, strong = true) }
            item { EtaText(stringResource(R.string.eta_project_memory_detail), size = 13, color = colors.secondary) }
            item {
                EtaField(
                    value = text,
                    onChange = { next ->
                        noteMessage = null
                        rejected = !etaProjectMemoryTextValid(next)
                        if (!rejected) text = next
                    },
                    placeholder = stringResource(R.string.eta_project_memory_label),
                    modifier = Modifier.heightIn(min = 88.dp),
                    enabled = !saving,
                    multiline = true,
                )
            }
            item {
                EtaPill(stringResource(R.string.eta_project_memory_add_home), enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                    val note = currentHomeNote()
                    val updated = etaAppendHomeNote(text, note)
                    noteMessage = when {
                        note.isNullOrBlank() -> R.string.home_backup_busy
                        updated == null -> R.string.eta_project_memory_limit
                        updated == text -> R.string.eta_project_memory_home_present
                        else -> null
                    }
                    if (updated != null) {
                        text = updated
                        rejected = false
                    }
                }
            }
            item { EtaText(stringResource(R.string.eta_project_memory_hint), size = 12, color = colors.secondary) }
            val feedback = if (rejected) R.string.eta_project_memory_limit else noteMessage ?: problem
            if (feedback != null) item {
                val message = if (feedback == R.string.eta_project_memory_limit) stringResource(feedback, ETA_PROJECT_MEMORY_LIMIT)
                    else stringResource(feedback)
                EtaText(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, size = 13,
                    color = if (feedback == R.string.eta_project_memory_home_present) colors.secondary else colors.danger)
            }
        }
        EtaPill(
            stringResource(R.string.eta_chat_save),
            enabled = !saving && !rejected && text != initial && etaProjectMemoryTextValid(text),
            primary = true,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        ) {
            noteMessage = null
            onSave(text)
        }
    }
}
