package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun EtaHistoryAccount(model: EtaChatModel, canEdit: Boolean, onAgents: () -> Unit, onSettings: () -> Unit) {
    val profile = model.config
    val cli = model.consoleAgent
    val provider = cli?.label ?: profile?.provider?.label ?: stringResource(R.string.eta_chat_drawer_agents)
    val context = when {
        cli != null -> model.projectWorkspace
        profile != null -> profile.displayName?.takeIf { it.isNotBlank() } ?: etaCompactModelName(profile.model)
        model.profileMissing -> stringResource(R.string.eta_chat_profile_missing)
        else -> stringResource(R.string.eta_chat_provider_not_configured)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(canEdit, role = Role.Button, onClick = onAgents)
            .heightIn(min = 50.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(33.dp).background(etaUi.raised, CircleShape), contentAlignment = Alignment.Center) {
                if (cli != null) EtaMark(EtaIcon.Terminal, etaUi.text, Modifier.size(17.dp))
                else EtaText(provider.etaTextPrefix(1).uppercase(), size = 14, strong = true)
            }
            Column(Modifier.weight(1f)) {
                EtaText(provider, size = 14, strong = true, maxLines = 1)
                EtaText(context, size = 12, color = etaUi.secondary, maxLines = 1)
            }
        }
        EtaIconButton(EtaIcon.Settings, stringResource(R.string.eta_chat_drawer_settings), onClick = onSettings)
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
            EtaHistoryToggle(stringResource(R.string.eta_history_preview), "eta_history_preview", preview, !compact, changePreview)
            EtaHistoryToggle(stringResource(R.string.eta_history_compact), "eta_history_compact", compact, true, changeCompact)
            if (onWorkshop != null) EtaActionRow(stringResource(R.string.eta_workshop_title), EtaIcon.File,
                enabled = canNavigate) { onClose(); onWorkshop() }
            EtaActionRow(stringResource(R.string.eta_chat_drawer_agents), EtaIcon.Terminal, enabled = canEdit) { onClose(); onAgents() }
            EtaActionRow(stringResource(R.string.eta_chat_actions), EtaIcon.More, enabled = canNavigate) { onClose(); onChatActions() }
            if (onClear != null) EtaActionRow(stringResource(R.string.eta_chat_clear), EtaIcon.Trash) { onClose(); onClear() }
        }
    }
}

@Composable
private fun EtaHistoryToggle(label: String, tag: String, value: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    val checked = value && enabled
    Row(Modifier.fillMaxWidth().testTag(tag).clip(RoundedCornerShape(14.dp))
        .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = change)
        .heightIn(min = 48.dp).padding(horizontal = 11.dp), horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        EtaText(label, Modifier.weight(1f), size = 15, color = if (enabled) etaUi.text else etaUi.secondary)
        Box(Modifier.width(38.dp).height(23.dp).background(if (checked) etaUi.text else etaUi.outline, CircleShape).padding(3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart) {
            Box(Modifier.size(17.dp).background(if (checked) etaUi.background else etaUi.secondary, CircleShape))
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
