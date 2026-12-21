package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.omalauncher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun EtaTaskDiff(path: String, entry: EtaFileUndoEntry, back: () -> Unit, canUndo: Boolean, undo: () -> Unit) {
    val diff by produceState<EtaFileDiff?>(null, entry.token) {
        value = withContext(Dispatchers.Default) { EtaFileDiff(etaChangeRows(entry.before, entry.after)) }
    }
    val title = stringResource(R.string.eta_view_changes)
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false,
        securePolicy = SecureFlagPolicy.SecureOn)) {
        Column(Modifier.fillMaxSize().background(etaUi.background).safeDrawingPadding()
            .testTag("eta_changes_diff").semantics { paneTitle = title }) {
            Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EtaIconButton(EtaIcon.Collapse, stringResource(R.string.eta_chat_back), onClick = back)
                EtaText(title, Modifier.weight(1f).semantics { heading() }, strong = true, size = 20)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                item {
                    EtaText(path, strong = true, size = 15)
                    val operation = stringResource(if (entry.created) R.string.eta_changes_created else R.string.eta_changes_changed)
                    EtaText("$operation · ${entry.timestamp()}", size = 13, color = etaUi.secondary)
                    if (entry.mismatch != null) EtaText(stringResource(R.string.eta_undo_conflict), size = 13, color = etaUi.danger)
                    else if (!entry.canUndoInGroup) EtaText(stringResource(R.string.eta_changes_locked), size = 13, color = etaUi.secondary)
                    else if (!canUndo) EtaText(stringResource(R.string.eta_changes_permission), size = 13, color = etaUi.secondary)
                }
                if (entry.created && entry.after.isEmpty()) {
                    item { EtaText(stringResource(R.string.eta_project_history_missing), size = 13, color = etaUi.secondary) }
                } else etaDiffRows(diff)
            }
            if (canUndo) EtaPill(stringResource(R.string.eta_changes_confirm, 1),
                enabled = diff != null, modifier = Modifier.fillMaxWidth().padding(10.dp), onClick = undo)
        }
    }
}
