package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun EtaWorkshopVersions(
    project: EtaWorkshopProject, busy: Boolean, restoreRevision: (Int) -> Unit, modifier: Modifier = Modifier,
) {
    val colors = etaUi
    val versions = project.revisions
    if (versions.isEmpty()) {
        Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                EtaMark(EtaIcon.Clock, colors.secondary, Modifier.size(26.dp))
                EtaText(stringResource(R.string.eta_workshop_editor_history), size = 14, color = colors.secondary)
            }
        }
        return
    }
    var selection by rememberSaveable(project.id, project.source, versions) { mutableIntStateOf(versions.lastIndex) }
    val index = selection.coerceIn(versions.indices)
    val version = versions[index]
    val label = stringResource(R.string.eta_workshop_editor_version, index + 1)
    val restore = stringResource(R.string.eta_project_history_restore)
    var confirming by remember(index) { mutableStateOf(false) }
    Column(modifier.fillMaxSize().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(versions.size) { position ->
                val i = versions.lastIndex - position
                EtaPill(stringResource(R.string.eta_workshop_editor_version, i + 1), selected = index == i,
                    icon = if (index == i) EtaIcon.Check else null) { selection = i }
            }
        }
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (version.title.isNotBlank()) EtaText(version.title, strong = true, size = 16, maxLines = 1)
            key(index) { EtaWorkshopChanges(project.source, version.source, label, Modifier.weight(1f)) }
        }
        EtaPill(restore, enabled = !busy && version.source != project.source, primary = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) { confirming = true }
    }
    if (confirming && !busy) {
        EtaMobileSheet(restore, onClose = { confirming = false }) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EtaText(label, strong = true)
                EtaText(stringResource(R.string.eta_workshop_editor_note), color = colors.secondary, size = 14)
                EtaPill(restore, primary = true, modifier = Modifier.fillMaxWidth()) {
                    confirming = false
                    restoreRevision(index)
                }
            }
        }
    }
}

@Composable
internal fun EtaWorkshopEditorConfirm(
    current: String, edited: String, action: String, warning: String?, onClose: () -> Unit, onSave: () -> Unit,
) {
    EtaMobileSheet(stringResource(R.string.eta_ws_review), onClose = onClose) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            EtaWorkshopChanges(current, edited, stringResource(R.string.eta_view_changes), Modifier.weight(1f, fill = false))
            if (warning != null) EtaText(warning, color = etaUi.danger, size = 13)
            EtaText(stringResource(R.string.eta_workshop_editor_note), color = etaUi.secondary, size = 13)
            EtaPill(action, primary = true, modifier = Modifier.fillMaxWidth(), onClick = onSave)
        }
    }
}

@Composable
private fun EtaWorkshopChanges(current: String, target: String, label: String, modifier: Modifier) {
    val colors = etaUi
    val diff by produceState<EtaWorkshopDiff?>(null, current, target) {
        value = withContext(Dispatchers.Default) { etaWorkshopDiff(current, target) }
    }
    val change = diff
    Column(modifier.fillMaxWidth().clip(EtaShapes.control).background(colors.surface)
        .border(.75.dp, colors.outline, EtaShapes.control)) {
        if (change == null || change.rows.isEmpty()) {
            EtaText(stringResource(if (change == null) R.string.settings_checking else R.string.eta_workshop_editor_unchanged),
                Modifier.padding(14.dp), color = colors.secondary, size = 14)
        } else {
            Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                val previous = stringResource(R.string.eta_project_history_current)
                EtaText("−${change.removed}  $previous", Modifier.weight(1f), color = colors.danger, size = 12)
                EtaText("+${change.added}  $label", Modifier.weight(1f), color = colors.success, size = 12)
            }
            LeftToRight {
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                    items(change.rows) { EtaProjectDiffLine(it) }
                }
            }
        }
    }
}
