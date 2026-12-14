package dev.omalauncher.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.PanelKind
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.canCopyToPanel
import dev.omalauncher.widgets.copyToPanel
import dev.omalauncher.widgets.isPanelCopy

@Composable
internal fun PageOwlBar(runtime: Runtime, page: Int, fresh: () -> Boolean, perform: (suspend () -> Boolean) -> Unit) {
    val engine = runtime.widgets
    val choices = engine.itemsOn(page).filterIsInstance<WidgetItem>().map { it.spec }.filter { it.canCopyToPanel() }
    val slots = listOf(PanelKind.NOW, PanelKind.DOCK, PanelKind.COMBINED)
    val existing = slots.associateWith { slot -> engine.specs.firstOrNull { it.file.name == slot.file(page) } }
    if (choices.isEmpty() && existing.values.none { it?.isPanelCopy() == true }) return
    val labels = mapOf(PanelKind.NOW to stringResource(R.string.page_summary), PanelKind.DOCK to stringResource(R.string.dock_title),
        PanelKind.COMBINED to stringResource(R.string.owl_bar_combined))
    var picking by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<WidgetSpec?>(null) }
    for ((slot, copy) in existing) if (copy != null && copy.isPanelCopy()) {
        BasicText(labels.getValue(slot) + " · " + copy.name, style = Mono)
        BracketAction(stringResource(R.string.owl_bar_remove), Palette.muted) { removing = copy }
    }
    removing?.let { copy ->
        ConfirmDialog(copy.name, stringResource(R.string.owl_bar_confirm_remove), stringResource(R.string.owl_bar_remove),
            { removing = null }) {
            removing = null
            perform { engine.removeWidgets(listOf(copy)) }
        }
    }
    if (choices.isEmpty()) return
    if (!runtime.style.style[Style.CUSTOM_BARS]) {
        BasicText(stringResource(R.string.owl_bar_disabled), style = Mono.copy(fontSize = TextSize.Small, color = Palette.muted))
        return
    }
    BracketAction(stringResource(R.string.owl_bar_add), Palette.accent) { picking = true }
    if (!picking) return
    var slot by remember { mutableStateOf(slots.firstOrNull { existing[it] == null } ?: PanelKind.NOW) }
    var selected by remember { mutableStateOf(choices.first()) }
    DialogFrame({ picking = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(stringResource(R.string.owl_bar_choose), style = Mono)
            for (choice in choices) {
                BracketAction((if (choice == selected) "✓ " else "") + choice.name, if (choice == selected) Palette.accent else Palette.foreground) {
                    selected = choice
                }
            }
            for (option in slots) {
                BracketAction((if (option == slot) "✓ " else "") + labels.getValue(option), if (option == slot) Palette.accent else Palette.foreground) {
                    slot = option
                }
            }
            when {
                existing[slot] != null -> BasicText(stringResource(R.string.owl_bar_taken), style = Mono.copy(color = Palette.muted))
                selected !in choices -> BasicText(stringResource(R.string.owl_bar_failed), style = Mono.copy(color = Palette.red))
                else -> {
                    BasicText(stringResource(R.string.owl_bar_notice), style = Mono.copy(fontSize = TextSize.Small))
                    BracketAction(stringResource(R.string.owl_bar_install), Palette.accent) {
                        val original = selected
                        val place = slot
                        picking = false
                        perform { runtime.copyToPanel(page, place, original, valid = fresh) }
                    }
                }
            }
            BracketAction(stringResource(R.string.files_cancel), Palette.muted) { picking = false }
        }
    }
}
