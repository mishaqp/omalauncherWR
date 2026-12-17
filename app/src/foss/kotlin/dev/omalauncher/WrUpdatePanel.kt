package dev.omalauncher

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.eta.EtaTasks
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card

@Composable
internal fun WrUpdatePanel(updates: LauncherUpdates, busy: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val activity = LocalActivity.current
    val version = updates.version
    val current = BuildConfig.VERSION_NAME
    Column(Modifier.padding(bottom = 8.dp).card(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth().testTag("wr_update_expand").clickable { expanded = !expanded }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText(stringResource(R.string.wr_update_title), style = Mono.copy(fontSize = TextSize.Item))
                BasicText(version?.let { "$current → $it" } ?: current,
                    style = Mono.copy(fontSize = TextSize.Small, color = if (version == null) Palette.muted else Palette.accent))
            }
            Symbol(if (expanded) Glyph.ChevronUp else Glyph.ChevronDown, Palette.accent, fontSize = TextSize.Title)
        }
        if (expanded) {
            val progress = updates.progress
            var note by rememberSaveable(version) { mutableStateOf(false) }
            if (progress == null) {
                val auto = updates.automatic
                BracketAction((if (auto) "✓ " else "○ ") + stringResource(R.string.wr_update_auto), Palette.accent,
                    Modifier.testTag("wr_update_auto")) { updates.setAutomatic(!auto) }
                BracketAction(stringResource(if (updates.preview) R.string.wr_update_preview else R.string.wr_update_stable),
                    Palette.accent, Modifier.testTag("wr_update_channel")) { updates.setPreview(!updates.preview) }
                if (updates.checking) {
                    BasicText(stringResource(R.string.settings_checking), style = Mono.copy(color = Palette.muted))
                } else {
                    BracketAction(stringResource(R.string.wr_update_check), Palette.accent,
                        Modifier.testTag("wr_update_check")) { updates.check(force = true) }
                    if (updates.checked && version == null && updates.problem == null) {
                        BasicText(stringResource(R.string.wr_update_current), style = Mono.copy(fontSize = TextSize.Small))
                    }
                }
            }
            updates.release?.let { release ->
                if (release.notes.isNotBlank()) {
                    BracketAction(stringResource(R.string.wr_update_notes), Palette.accent,
                        Modifier.testTag("wr_update_notes")) { note = !note }
                    if (note) BasicText(release.notes, style = Mono.copy(fontSize = TextSize.Small))
                }
                when {
                    progress != null -> {
                        BasicText(if (progress == 100) stringResource(R.string.wr_update_verify) else "$progress%",
                            Modifier.testTag("wr_update_progress"), style = Mono.copy(color = Palette.accent))
                        BracketAction(stringResource(R.string.files_cancel), Palette.muted, onClick = updates::cancel)
                    }
                    updates.checking -> Unit
                    !updates.verified -> BracketAction(stringResource(R.string.wr_update_download), Palette.accent,
                        Modifier.testTag("wr_update_download"), updates::download)
                    busy || EtaTasks.active.isNotEmpty() -> BasicText(
                        stringResource(if (busy) R.string.wr_update_busy else R.string.eta_run_active),
                        Modifier.testTag("wr_update_busy"), style = Mono.copy(color = Palette.muted),
                    )
                    activity != null -> BracketAction(stringResource(R.string.wr_update_install), Palette.accent,
                        Modifier.testTag("wr_update_install")) { updates.install(activity) }
                }
            }
            updates.problem?.let {
                BasicText(stringResource(it), style = Mono.copy(fontSize = TextSize.Small, color = Palette.red))
            }
        }
    }
}
