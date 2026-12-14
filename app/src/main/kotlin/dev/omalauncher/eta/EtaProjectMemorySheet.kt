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

@Composable
internal fun EtaProjectMemorySheet(
    workspace: String,
    initial: String,
    saving: Boolean,
    problem: Int?,
    onSave: (String) -> Unit,
    onClose: () -> Unit,
    onBack: () -> Unit,
) {
    val colors = etaUi
    var text by remember(workspace, initial) { mutableStateOf(initial) }
    var rejected by remember(workspace, initial) { mutableStateOf(false) }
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
                        rejected = !etaProjectMemoryTextValid(next)
                        if (!rejected) text = next
                    },
                    placeholder = stringResource(R.string.eta_project_memory_label),
                    modifier = Modifier.heightIn(min = 88.dp),
                    enabled = !saving,
                    multiline = true,
                )
            }
            item { EtaText(stringResource(R.string.eta_project_memory_hint), size = 12, color = colors.secondary) }
            if (rejected || problem != null) item {
                val message = if (rejected) stringResource(R.string.eta_project_memory_limit, ETA_PROJECT_MEMORY_LIMIT)
                    else stringResource(requireNotNull(problem))
                EtaText(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, size = 13, color = colors.danger)
            }
        }
        EtaPill(
            stringResource(R.string.eta_chat_save),
            enabled = !saving && !rejected && text != initial && etaProjectMemoryTextValid(text),
            primary = true,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        ) { onSave(text) }
    }
}
