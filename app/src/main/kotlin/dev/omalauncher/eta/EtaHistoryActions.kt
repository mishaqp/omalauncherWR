package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

internal fun etaPaneWidth(available: Dp, fontScale: Float): Dp {
    val lower = 264.dp * fontScale.coerceIn(1f, 1.25f)
    return (available * .69f).coerceIn(minOf(available, lower), minOf(available, 358.dp))
}

@Composable
internal fun EtaDrawerLinks(
    model: EtaChatModel, canEdit: Boolean, onAgents: () -> Unit, onTasks: () -> Unit, onDesk: () -> Unit,
    onProject: () -> Unit, onAccess: (() -> Unit)?,
) {
    val profile = model.config
    val cli = model.consoleAgent
    val provider = cli?.label ?: profile?.provider?.label
    val account = when {
        cli != null -> model.consoleSettings.model ?: model.consoleDefaultModel
        profile != null -> profile.displayName?.takeIf { it.isNotBlank() } ?: etaComposerModelName(profile, model.profiles)
        model.profileMissing -> stringResource(R.string.eta_chat_profile_missing)
        else -> null
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 5.dp)) {
        Column(Modifier.fillMaxWidth().clip(EtaShapes.row).background(etaUi.raised)) {
            val current = listOfNotNull(provider, account).distinct().joinToString(" · ").ifBlank { null }
            EtaActionRow(stringResource(R.string.eta_control_models), EtaIcon.Models, current, enabled = canEdit,
                modifier = Modifier.testTag("eta_history_models"), onClick = onAgents)
            EtaActionRow(stringResource(R.string.eta_ws_tasks), EtaIcon.Clock,
                modifier = Modifier.testTag("eta_history_tasks"), onClick = onTasks)
            if (onAccess != null) EtaActionRow(stringResource(R.string.eta_ws_privacy), EtaIcon.Shield, onClick = onAccess)
        }
        EtaText(stringResource(R.string.eta_workshop_projects), Modifier.padding(start = 9.dp, top = 14.dp, bottom = 3.dp),
            color = etaUi.secondary, size = 12)
        if (model.archAvailable) {
            EtaChatMoreRow(R.string.eta_workspace_title, EtaIcon.Terminal, model.canChangeWorkspace,
                "eta_history_project", onProject)
        }
        EtaChatMoreRow(R.string.eta_ws_title, EtaIcon.Workspace, tag = "eta_history_workspace", onClick = onDesk)
        EtaText(stringResource(R.string.eta_tasks_history), Modifier.padding(start = 9.dp, top = 13.dp),
            color = etaUi.secondary, size = 12)
    }
}

@Composable
internal fun EtaHistoryOptions(
    canNavigate: Boolean, canEdit: Boolean, preview: Boolean, compact: Boolean,
    changePreview: (Boolean) -> Unit, changeCompact: (Boolean) -> Unit,
    onWorkshop: (() -> Unit)?, onAgents: () -> Unit, onChatActions: () -> Unit, onClear: (() -> Unit)?, onClose: () -> Unit,
) {
    EtaMobileSheet(stringResource(R.string.eta_chat_history), onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 11.dp, end = 11.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            EtaSettingsToggle(stringResource(R.string.eta_history_preview), "eta_history_preview",
                preview && !compact, !compact, changePreview)
            EtaSettingsToggle(stringResource(R.string.eta_history_compact), "eta_history_compact", compact, true, changeCompact)
            if (onWorkshop != null) EtaActionRow(stringResource(R.string.eta_workshop_title), EtaIcon.File,
                enabled = canNavigate) { onClose(); onWorkshop() }
            EtaActionRow(stringResource(R.string.eta_chat_drawer_agents), EtaIcon.Terminal, enabled = canEdit) { onClose(); onAgents() }
            EtaActionRow(stringResource(R.string.eta_chat_actions), EtaIcon.More, enabled = canNavigate) { onClose(); onChatActions() }
            if (onClear != null) EtaActionRow(stringResource(R.string.eta_chat_clear), EtaIcon.Trash) { onClose(); onClear() }
        }
    }
}

@Composable
internal fun EtaHistoryItemActions(
    row: EtaConversationSummary, label: String, canEdit: Boolean, canDelete: Boolean,
    onPin: () -> Unit, onRename: (String) -> Unit, onDelete: () -> Unit, onClose: () -> Unit,
) {
    var renaming by remember(row.id) { mutableStateOf(false) }
    var name by remember(row.id) { mutableStateOf(if (row.renamed) row.title else etaHistoryPlainText(row.title).etaTextPrefix(80)) }
    EtaMobileSheet(if (renaming) stringResource(R.string.eta_history_rename) else label.etaTextPrefix(40), onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 11.dp, end = 11.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (renaming) {
                EtaField(name, { name = it.etaTextPrefix(80) }, stringResource(R.string.eta_history_rename))
                EtaPill(stringResource(R.string.eta_chat_save), enabled = canEdit && etaHistoryNameInput(name).isNotBlank(),
                    primary = true, modifier = Modifier.fillMaxWidth()) { onRename(name); onClose() }
            } else {
                if (canEdit) {
                    EtaActionRow(stringResource(if (row.pinned) R.string.eta_history_unpin else R.string.eta_history_pin),
                        if (row.pinned) EtaIcon.Unpin else EtaIcon.Pin) { onPin(); onClose() }
                    EtaActionRow(stringResource(R.string.eta_history_rename), EtaIcon.NewChat) { renaming = true }
                }
                EtaActionRow(stringResource(R.string.eta_history_delete), EtaIcon.Trash, enabled = canDelete) { onClose(); onDelete() }
            }
        }
    }
}
