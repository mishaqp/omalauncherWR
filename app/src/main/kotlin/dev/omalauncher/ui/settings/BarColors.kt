package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.hexColor
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.TextDialog
import dev.omalauncher.ui.frame

private enum class BarInk(@StringRes val title: Int, val read: (BarDesign) -> String, val write: (BarDesign, String) -> BarDesign) {
    Background(R.string.style_bars_background, BarDesign::background, { draft, hex -> draft.copy(background = hex) }),
    Text(R.string.style_text, BarDesign::color, { draft, hex -> draft.copy(color = hex) }),
    Hint(R.string.bar_hint, BarDesign::muted, { draft, hex -> draft.copy(muted = hex) }),
    Accent(R.string.eta_chat_accent, BarDesign::accent, { draft, hex -> draft.copy(accent = hex) }),
    Border(R.string.bar_border, BarDesign::border, { draft, hex -> draft.copy(border = hex) }),
}

internal fun BarDesign.withColors(other: BarDesign) = copy(
    background = other.background, color = other.color, muted = other.muted, accent = other.accent, border = other.border,
)

internal val barPalettes = listOf(
    BarDesign(),
    BarDesign("#F4F7FF", "#141922", "#48566A", "#2D51A5", "#B6C5DF"),
    BarDesign("#0A2B28", "#E1FFF3", "#9FCBBF", "#7FFFD4", "#397F72"),
    BarDesign("#372331", "#FFF2EB", "#E4BBCB", "#FFB369", "#814B60"),
)

@Composable
internal fun BarSwatches(design: BarDesign, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp).frame(1.dp, Palette.border, radius = 8.dp)) {
        for (ink in BarInk.entries) {
            Spacer(Modifier.weight(1f).height(24.dp).background(requireNotNull(hexColor(ink.read(design)))))
        }
    }
}

@Composable
internal fun BarColors(draft: BarDesign, change: (BarDesign) -> Unit) {
    var ink by rememberSaveable { mutableStateOf(BarInk.Background) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var invalid by rememberSaveable { mutableStateOf(false) }
    val hex = ink.read(draft)
    val rgb = stringResource(R.string.bar_rgb)
    val title = stringResource(R.string.style_theme)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((i, colors) in barPalettes.withIndex()) {
            BarSwatches(colors, Modifier.weight(1f).testTag("bar_palette_$i")
                .semantics { contentDescription = "$title ${i + 1}" }.clickable { change(draft.withColors(colors)) })
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (option in BarInk.entries) {
            BarChoice(stringResource(option.title), "bar_color_${option.name.lowercase()}", option == ink) { ink = option }
        }
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.size(42.dp).frame(1.dp, Palette.border, requireNotNull(hexColor(hex)), radius = 12.dp))
            BracketAction(hex, Palette.accent, Modifier.testTag("bar_hex")) { editing = true }
        }
        BracketAction(stringResource(R.string.style_reset), Palette.muted) { change(ink.write(draft, ink.read(BarDesign()))) }
    }
    for (channel in 0..2) {
        val offset = 1 + channel * 2
        val value = hex.substring(offset, offset + 2).toInt(16)
        val tint = when (channel) {
            0 -> Palette.red
            1 -> Palette.green
            else -> Palette.accent
        }
        BarSlider(rgb[channel].toString(), "bar_rgb_$channel", value, 0..255, "", tint) {
            val next = it.toString(16).padStart(2, '0').uppercase()
            change(ink.write(draft, hex.replaceRange(offset, offset + 2, next)))
        }
    }
    if (editing) {
        val format = stringResource(R.string.bar_hex)
        val hint = if (invalid) stringResource(R.string.prompt_bar_invalid) + " · " + format else format
        TextDialog(stringResource(ink.title), hex, stringResource(R.string.editor_save), hint, onDismiss = {
            editing = false
            invalid = false
        }) {
            val digits = it.removePrefix("#")
            invalid = !digits.matches(Regex("[0-9a-fA-F]{6}"))
            if (!invalid) {
                change(ink.write(draft, "#${digits.uppercase()}"))
                editing = false
            }
        }
    }
}
