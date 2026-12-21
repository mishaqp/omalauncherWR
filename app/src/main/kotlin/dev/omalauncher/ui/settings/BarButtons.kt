package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.bar.BarButton
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.PanelTitle
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.home.BarSymbol
import dev.omalauncher.ui.home.PromptBarSettings
import dev.omalauncher.ui.home.barLabel

private enum class ButtonField(@StringRes val title: Int, val tag: String) {
    Icon(R.string.bar_icon, "bar_icon"),
    Tap(R.string.bar_tap, "bar_tap"),
    Hold(R.string.bar_hold, "bar_hold"),
}

internal fun BarDesign.moveButton(index: Int, direction: Int): Pair<BarDesign, Int>? {
    val items = (left + right).toMutableList()
    if (index !in items.indices || (direction != 1 && direction != -1)) return null
    if (direction == 1 && index == left.lastIndex) return copy(left = left.dropLast(1), right = listOf(items[index]) + right) to index
    if (direction == -1 && index == left.size) return copy(left = left + items[index], right = right.drop(1)) to index
    val next = index + direction
    if (next !in items.indices) return null
    items.add(next, items.removeAt(index))
    return copy(left = items.take(left.size), right = items.drop(left.size)) to next
}

@Composable
internal fun BarButtons(draft: BarDesign, apps: List<AndroidApp>, settings: PromptBarSettings, change: (BarDesign) -> Unit) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    var field by rememberSaveable { mutableStateOf<ButtonField?>(null) }
    val buttons = draft.left + draft.right
    val current = buttons.getOrNull(index)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val start = stringResource(if (rtl) R.string.editor_key_right else R.string.editor_key_left)
    val end = stringResource(if (rtl) R.string.editor_key_left else R.string.editor_key_right)
    fun update(button: BarButton?) {
        val items = buttons.toMutableList()
        if (button == null) items.removeAt(index) else items[index] = button
        val split = if (button == null && index < draft.left.size) draft.left.size - 1 else draft.left.size
        change(draft.copy(left = items.take(split), right = items.drop(split)))
        index = index.coerceAtMost(items.lastIndex).coerceAtLeast(0)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BarChoice(stringResource(R.string.prompt_agent), "bar_agent", draft.agent) { change(draft.copy(agent = !draft.agent)) }
        BarChoice(stringResource(R.string.permissions_mic), "bar_mic", draft.mic) { change(draft.copy(mic = !draft.mic)) }
        BarChoice(stringResource(R.string.eta_surface_name), "bar_eta", draft.eta) { change(draft.copy(eta = !draft.eta)) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BasicText(stringResource(R.string.bar_buttons), Modifier.weight(1f), style = Mono.copy(color = Palette.muted))
        BasicText("${buttons.size} / ${BarDesign.MAX_BUTTONS}", style = Mono.copy(color = Palette.muted))
    }
    for (left in listOf(true, false)) {
        val side = if (left) "left" else "right"
        val title = if (left) start else end
        val group = if (left) draft.left else draft.right
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(title, style = Mono)
            for ((position, button) in group.withIndex()) {
                val target = if (left) position else draft.left.size + position
                val active = target == index
                val label = barLabel(button.icon)
                BarSymbol(button.icon, 24, if (active) Palette.accent else Palette.foreground,
                    Modifier.testTag("bar_select_${side}_$position").frame(if (active) 2.dp else 1.dp,
                        if (active) Palette.accent else Palette.border, Palette.surface, radius = 10.dp)
                        .semantics { contentDescription = label; selected = active }
                        .clickable { index = target }.padding(10.dp))
            }
            if (buttons.size < BarDesign.MAX_BUTTONS) {
                BracketAction("+", Palette.accent, Modifier.testTag("bar_add_$side")
                    .semantics { contentDescription = "+ $title" }) {
                    val button = BarButton("star", "search")
                    index = if (left) draft.left.size else buttons.size
                    change(if (left) draft.copy(left = draft.left + button) else draft.copy(right = draft.right + button))
                }
            }
        }
    }
    if (current == null) return
    Column(Modifier.card(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (option in ButtonField.entries) {
            val ref = when (option) {
                ButtonField.Icon -> current.icon
                ButtonField.Tap -> current.tap
                ButtonField.Hold -> current.hold
            }
            Row(
                Modifier.fillMaxWidth().testTag(option.tag).clickable { field = option }.padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicText(stringResource(option.title), Modifier.weight(1f), style = Mono)
                if (ref != "none") BarSymbol(ref, 20, Palette.accent)
                BasicText(barLabel(ref), Modifier.weight(1f), style = Mono.copy(color = Palette.accent))
                Symbol(Glyph.ChevronRight, Palette.muted)
            }
        }
        BarSlider(stringResource(R.string.bar_icon_size), "bar_icon_size", current.size, 16..40, stringResource(R.string.bar_dp)) { update(current.copy(size = it)) }
        FlowRow(itemVerticalAlignment = Alignment.CenterVertically) {
            BasicText(stringResource(R.string.bar_move), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            for (step in listOf(-1, 1)) {
                val (moved, next) = draft.moveButton(index, step) ?: continue
                val label = if (step < 0) start else end
                BracketAction(label, Palette.accent, Modifier.testTag(if (step < 0) "bar_move_left" else "bar_move_right")) {
                    index = next
                    change(moved)
                }
            }
            BracketAction(stringResource(R.string.style_remove), Palette.red, Modifier.testTag("bar_remove_button")) { update(null) }
        }
    }
    field?.let { editing ->
        ButtonOptions(editing, draft, apps, settings, onDismiss = { field = null }) { value ->
            update(when (editing) {
                ButtonField.Icon -> current.copy(icon = value)
                ButtonField.Tap -> current.copy(tap = value)
                ButtonField.Hold -> current.copy(hold = value)
            })
            field = null
        }
    }
}

@Composable
private fun ButtonOptions(
    field: ButtonField,
    draft: BarDesign,
    apps: List<AndroidApp>,
    settings: PromptBarSettings,
    onDismiss: () -> Unit,
    select: (String) -> Unit,
) {
    var picker by rememberSaveable { mutableStateOf("") }
    if (picker == "app") return BarAppPicker(apps, { select("app:${it.key}") }, { picker = "" })
    if (picker == "image") return BarImagePicker(settings, { select("image:$it") }, { picker = "" }, draft.refs())
    val choices = if (field == ButtonField.Icon) BarDesign.icons else listOf("none") + BarDesign.builtIns
    DialogFrame(onDismiss) {
        Column {
            PanelTitle(stringResource(field.title))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                BracketAction(stringResource(R.string.activity_app), Palette.accent, Modifier.testTag("bar_pick_app")) { picker = "app" }
                if (field == ButtonField.Icon) {
                    BracketAction(stringResource(R.string.style_wallpaper_image), Palette.accent, Modifier.testTag("bar_pick_image")) {
                        picker = "image"
                    }
                }
                for (value in choices) {
                    Row(
                        Modifier.fillMaxWidth().testTag("bar_pick_$value").clickable { select(value) }.padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (value != "none") BarSymbol(value, 24, Palette.foreground)
                        BasicText(barLabel(value), style = Mono)
                    }
                }
            }
            BracketAction(stringResource(R.string.files_cancel), Palette.muted, Modifier.align(Alignment.End), onDismiss)
        }
    }
}
