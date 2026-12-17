package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.theme.Palette

@Composable
internal fun EtaChatSettingsSheet(
    canConfigure: Boolean,
    onAppearance: () -> Unit,
    onProviders: () -> Unit,
    onAgents: () -> Unit,
    onWorkspace: () -> Unit,
    onTasks: () -> Unit,
    onMemory: () -> Unit,
    onAccess: () -> Unit,
    onClose: () -> Unit,
) {
    var diagnostics by rememberSaveable { mutableStateOf(false) }
    if (diagnostics) {
        EtaDiagnosticsSheet(onBack = { diagnostics = false }, onClose = onClose)
        return
    }
    EtaMobileSheet(stringResource(R.string.eta_chat_drawer_settings), onClose = onClose) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("eta_settings_list"),
            contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 12.dp)) {
            item {
                EtaActionRow(stringResource(R.string.eta_chat_appearance), EtaIcon.Theme,
                    modifier = Modifier.testTag("eta_appearance_open"), onClick = onAppearance)
            }
            item { EtaActionRow(stringResource(R.string.eta_ws_title), EtaIcon.Workspace, onClick = onWorkspace) }
            item { EtaOptionHeading(R.string.eta_opt_tools) }
            item { EtaActionRow(stringResource(R.string.eta_chat_drawer_agents), EtaIcon.Terminal, onClick = onAgents) }
            item { EtaActionRow(stringResource(R.string.eta_chat_settings), EtaIcon.Settings, enabled = canConfigure, onClick = onProviders) }
            item { EtaActionRow(stringResource(R.string.eta_ws_tasks), EtaIcon.Clock, onClick = onTasks) }
            item { EtaOptionHeading(R.string.eta_opt_context) }
            item { EtaActionRow(stringResource(R.string.eta_personal_title), EtaIcon.Star, onClick = onMemory) }
            item { EtaActionRow(stringResource(R.string.eta_ws_privacy), EtaIcon.Check, onClick = onAccess) }
            item { EtaActionRow(stringResource(R.string.eta_diagnostics_title), EtaIcon.Info) { diagnostics = true } }
        }
    }
}

@Composable
internal fun EtaChatAppearanceSheet(
    appearance: EtaChatAppearance, onChange: (EtaChatAppearance) -> Unit, onBack: () -> Unit, onClose: () -> Unit,
) {
    val colors = etaUi
    EtaMobileSheet(stringResource(R.string.eta_chat_appearance), onClose = onClose, onBack = onBack) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                val shape = RoundedCornerShape(17.dp)
                Column(
                    Modifier.fillMaxWidth().background(colors.background, shape).border(1.dp, colors.outline, shape).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    EtaText(stringResource(R.string.eta_chat_prompt), Modifier.align(Alignment.End)
                        .background(colors.bubble, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
                        size = ETA_MESSAGE_TEXT_SP, maxLines = 1)
                    EtaText(stringResource(R.string.eta_chat_welcome), Modifier.padding(horizontal = 4.dp), size = ETA_MESSAGE_TEXT_SP, maxLines = 2)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EtaText(stringResource(R.string.eta_chat_theme), Modifier.semantics { heading() }, size = 14, strong = true)
                    Column(Modifier.fillMaxWidth().selectableGroup()) {
                        for ((choice, label) in listOf(
                            EtaChatTheme.Amoled to R.string.eta_palette_amoled,
                            EtaChatTheme.Graphite to R.string.eta_palette_graphite,
                            EtaChatTheme.Launcher to R.string.eta_chat_theme_launcher,
                            EtaChatTheme.Owl to R.string.eta_chat_wordmark,
                            EtaChatTheme.Light to R.string.eta_chat_theme_light,
                            EtaChatTheme.Dark to R.string.eta_chat_theme_dark,
                            EtaChatTheme.System to R.string.eta_chat_theme_system,
                        )) {
                            EtaThemeChoice(appearance, choice, label) { onChange(appearance.copy(theme = choice)) }
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EtaText(stringResource(R.string.eta_chat_accent), Modifier.semantics { heading() }, size = 14, strong = true)
                    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EtaPill(stringResource(R.string.eta_chat_accent_color), selected = !appearance.monochrome, modifier = Modifier.weight(1f)) {
                            onChange(appearance.copy(monochrome = false))
                        }
                        EtaPill(stringResource(R.string.eta_chat_accent_mono), selected = appearance.monochrome, modifier = Modifier.weight(1f)) {
                            onChange(appearance.copy(monochrome = true))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EtaThemeChoice(appearance: EtaChatAppearance, choice: EtaChatTheme, label: Int, onClick: () -> Unit) {
    val selected = appearance.theme == choice
    val colors = etaUi
    val launcher = if (choice == EtaChatTheme.Launcher) Palette.current else null
    val systemDark = isSystemInDarkTheme()
    val preview = remember(choice, appearance.monochrome, launcher, systemDark) {
        etaThemePalette(appearance.copy(theme = choice), systemDark, launcher)
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.raised else Color.Transparent)
            .testTag("eta_theme_${choice.name}").selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape = RoundedCornerShape(7.dp)
        Box(Modifier.size(34.dp, 26.dp).background(Color(preview.background), shape)
            .border(1.dp, colors.outline, shape).padding(5.dp)) {
            Box(Modifier.align(Alignment.TopEnd).size(14.dp, 7.dp)
                .background(Color(preview.bubble), RoundedCornerShape(4.dp)))
            Box(Modifier.align(Alignment.BottomStart).size(16.dp, 2.dp)
                .background(Color(preview.text), RoundedCornerShape(1.dp)))
        }
        EtaText(stringResource(label), Modifier.weight(1f), size = 15, strong = selected)
        if (selected) EtaMark(EtaIcon.Check, colors.accent, Modifier.size(18.dp))
    }
}
