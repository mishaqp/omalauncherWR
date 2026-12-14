package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.theme.ColorSpec
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextDialog
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.home.shortcutTint

private val swatches = listOf("#ffffff", "#92ceff", "#59e1d6", "#9cea9e", "#ffcb70", "#ff9377", "#ff8fc7", "#c5a6ff", "#424754")

internal fun shortcutHex(text: String): String? =
    ("#" + text.trim().removePrefix("#").lowercase()).takeIf { ColorSpec.isValid(it, noneAllowed = false) }

@Composable
internal fun GradientColorRow(store: StyleStore, setting: Setting.Color, @StringRes label: Int, theme: Color) {
    AppearanceColorRow(store.style[setting], label, theme) { value -> store.update { it.with(setting, value) } }
}

@Composable
internal fun AppearanceColorRow(selected: String, @StringRes label: Int, theme: Color, choose: (String) -> Unit) {
    val title = stringResource(label)
    val current = shortcutTint(selected, theme, Palette.current)
    val hex = "#" + (current.toArgb() and 0xffffff).toString(16).padStart(6, '0')
    var editing by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }

    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(title, Modifier.weight(1f), style = Mono.copy(color = Palette.muted))
        Row(
            Modifier.frame(1.dp, Palette.border, radius = 12.dp).clickable(role = Role.Button, onClickLabel = title) {
                invalid = false
                editing = true
            }.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(18.dp).background(current, CircleShape))
            BasicText(hex, Modifier.padding(start = 8.dp), style = Mono.copy(fontSize = TextSize.Small))
        }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val automatic = selected == ColorSpec.THEME
        BasicText(
            stringResource(R.string.style_theme),
            Modifier.frame(1.dp, if (automatic) Palette.accent else Palette.border, radius = 12.dp)
                .selectable(automatic, role = Role.RadioButton) { choose(ColorSpec.THEME) }
                .padding(10.dp),
            style = Mono.copy(color = if (automatic) Palette.accent else Palette.foreground, fontSize = TextSize.Small),
        )
        for (spec in swatches) {
            val active = spec == selected
            Box(
                Modifier.size(48.dp)
                    .semantics { contentDescription = "$title $spec" }
                    .selectable(active, role = Role.RadioButton) { choose(spec) }
                    .padding(4.dp)
                    .then(if (active) Modifier.border(2.dp, Palette.foreground, CircleShape) else Modifier)
                    .padding(5.dp)
                    .background(shortcutTint(spec, theme, Palette.current), CircleShape),
            )
        }
    }
    if (editing) {
        TextDialog(
            title, hex, stringResource(R.string.editor_save),
            hint = if (invalid) stringResource(R.string.shortcut_gradient_invalid) else null,
            onDismiss = { editing = false },
        ) { text ->
            val custom = shortcutHex(text)
            if (custom == null) {
                invalid = true
            } else {
                choose(custom)
                editing = false
            }
        }
    }
}
