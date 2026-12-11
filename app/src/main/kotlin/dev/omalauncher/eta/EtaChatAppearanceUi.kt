package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun EtaChatSettingsSheet(canConfigure: Boolean, onAppearance: () -> Unit, onProviders: () -> Unit, onClose: () -> Unit) {
    var diagnostics by rememberSaveable { mutableStateOf(false) }
    if (diagnostics) {
        EtaDiagnosticsSheet(onBack = { diagnostics = false }, onClose = onClose)
        return
    }
    EtaMobileSheet(stringResource(R.string.eta_chat_drawer_settings), onClose = onClose) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            item {
                EtaActionRow(stringResource(R.string.eta_chat_appearance), EtaIcon.Theme, prominent = true, onClick = onAppearance)
            }
            item {
                EtaActionRow(stringResource(R.string.eta_chat_settings), EtaIcon.Terminal, enabled = canConfigure, onClick = onProviders)
            }
            item {
                EtaActionRow(stringResource(R.string.eta_diagnostics_title), EtaIcon.Info) { diagnostics = true }
            }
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
                    EtaPill(stringResource(R.string.eta_chat_wordmark), selected = appearance.theme == EtaChatTheme.Owl,
                        modifier = Modifier.fillMaxWidth()) { onChange(appearance.copy(theme = EtaChatTheme.Owl)) }
                    EtaPill(stringResource(R.string.eta_chat_theme_launcher), selected = appearance.theme == EtaChatTheme.Launcher,
                        modifier = Modifier.fillMaxWidth()) { onChange(appearance.copy(theme = EtaChatTheme.Launcher)) }
                    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for ((choice, label) in listOf(
                            EtaChatTheme.Light to R.string.eta_chat_theme_light, EtaChatTheme.Dark to R.string.eta_chat_theme_dark,
                            EtaChatTheme.System to R.string.eta_chat_theme_system,
                        )) {
                            EtaPill(stringResource(label), selected = appearance.theme == choice, modifier = Modifier.weight(1f)) {
                                onChange(appearance.copy(theme = choice))
                            }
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
