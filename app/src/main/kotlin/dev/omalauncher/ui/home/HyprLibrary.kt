package dev.omalauncher.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.widgets.HyprArrangement
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.HyprTheme
import dev.omalauncher.widgets.TileMode
import dev.omalauncher.widgets.ratioAt
import kotlin.math.roundToInt

private val accents = listOf(0xff5ce4c9, 0xffc2ef85, 0xff82bfff, 0xffbc9bff, 0xffff91ad, 0xffffbf78).map { it.toInt() }
private val surfaces = listOf(0xff12151b, 0xff040506, 0xff1a2522, 0xff141e30, 0xff241c32, 0xff322127).map { it.toInt() }
private val outlines = listOf(0xff424a57, 0xff292f38, 0xff677880, 0xff385f5e, 0xff485c7d, 0xff625172).map { it.toInt() }

@Composable
internal fun ThemeControls(edit: HyprEdit, accent: Color) {
    val style = edit.draft.scene.style
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        for (theme in HyprTheme.entries) {
            val name = stringResource(when (theme) {
                HyprTheme.Monochrome -> R.string.hypr_editor_monochrome
                HyprTheme.Catppuccin -> R.string.hypr_editor_catppuccin
                HyprTheme.Tokyo -> R.string.hypr_editor_tokyo
                HyprTheme.Gruvbox -> R.string.hypr_editor_gruvbox
                HyprTheme.Oled -> R.string.hypr_editor_oled
            })
            val next = theme.apply(style)
            val chosen = style == next
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                    .background(if (chosen) accent.copy(alpha = .09f) else Color.Transparent)
                    .testTag("hypr_theme_$theme").selectable(chosen, role = Role.RadioButton) { edit.style(next) }
                    .heightIn(min = 40.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(Modifier.size(13.dp).border(1.dp, if (chosen) accent else faintInk, CircleShape), contentAlignment = Alignment.Center) {
                    if (chosen) Spacer(Modifier.size(7.dp).background(accent, CircleShape))
                }
                BasicText(name, Modifier.weight(1f), style = hyprLabel.copy(color = if (chosen) accent else hyprLabel.color))
                Row(Modifier.border(1.dp, editorLine, RoundedCornerShape(5.dp)).padding(1.dp).clip(RoundedCornerShape(4.dp))) {
                    for (color in listOf(next.background, next.inactive, next.accent)) {
                        Spacer(Modifier.size(23.dp, 16.dp).background(Color(color)))
                    }
                }
            }
        }
    }
    Separator()
    ColorField(R.string.hypr_editor_active, style.accent, accents, "accent") { edit.style(style.copy(accent = it)) }
    ColorField(R.string.hypr_inactive, style.inactive, outlines, "inactive") { edit.style(style.copy(inactive = it)) }
    ColorField(R.string.style_bars_background, style.background, surfaces, "background") { edit.style(style.copy(background = it)) }
    Library(edit, false, accent)
}

@Composable
private fun ColorField(@StringRes label: Int, selected: Int, choices: List<Int>, tag: String, change: (Int) -> Unit) {
    val title = stringResource(label)
    val hex = HyprStyle.hex(selected)
    val focus = LocalFocusManager.current
    var value by remember(hex) { mutableStateOf(hex.drop(1)) }
    BasicText(title, style = hyprLabel.copy(color = faintInk))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).selectableGroup()) {
            for (argb in choices) {
                val chosen = argb == selected
                val code = HyprStyle.hex(argb)
                val color = Color(argb)
                Box(
                    Modifier.weight(1f).height(42.dp).testTag("hypr_$code")
                        .semantics { contentDescription = "$title $code" }
                        .selectable(chosen, role = Role.RadioButton) { focus.clearFocus(); change(argb) },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(26.dp).border(1.dp, if (chosen) Color.White else Color(0xff68717e), CircleShape)
                            .padding(if (chosen) 3.dp else 1.dp).background(color, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (chosen) Spacer(Modifier.size(6.dp).background(if (color.luminance() > .2f) Color.Black else Color.White, CircleShape))
                    }
                }
            }
        }
        LeftToRight {
            Row(
                Modifier.padding(start = 4.dp).heightIn(min = 34.dp)
                    .border(1.dp, if (value.length < 6) Color(0xffffb392) else editorLine, RoundedCornerShape(6.dp))
                    .padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.size(12.dp).background(Color(selected), CircleShape).border(1.dp, faintInk, CircleShape))
                BasicText("#", Modifier.padding(start = 5.dp), style = hyprLabel.copy(color = faintInk))
                BasicTextField(
                    value = value,
                    onValueChange = { input ->
                        val digits = input.removePrefix("#")
                        if (digits.length <= 6 && digits.all { it.digitToIntOrNull(16) != null }) {
                            value = digits
                            if (digits.length == 6) change(digits.toInt(16) or 0xff000000.toInt())
                        }
                    },
                    modifier = Modifier.width(55.dp).testTag("hypr_hex_$tag").semantics { contentDescription = title }
                        .onFocusChanged { if (!it.hasFocus && value.length != 6) value = hex.drop(1) }.padding(vertical = 7.dp),
                    textStyle = hyprLabel, cursorBrush = SolidColor(hyprLabel.color), singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                )
            }
        }
    }
}

@Composable
internal fun LayoutControls(edit: HyprEdit, accent: Color) {
    val scene = edit.draft.scene
    ChoiceRow(
        listOf(stringResource(R.string.hypr_editor_master), stringResource(R.string.hypr_editor_dwindle), stringResource(R.string.hypr_editor_grid)),
        scene.mode.ordinal, accent, "hypr_mode_",
    ) { edit.layout(scene.copy(mode = TileMode.entries[it], zoom = null, docking = "")) }
    if (scene.zoom != null) {
        StyleAction(R.string.window_restore, Modifier.fillMaxWidth().testTag("hypr_unzoom")) { edit.layout(scene.copy(zoom = null)) }
    } else {
        val handles = rememberPreviewLayout(scene).plan.handles
        for ((i, handle) in handles.take(2).withIndex()) {
            val label = if (i == 0) R.string.hypr_editor_primary else R.string.hypr_editor_secondary
            val tag = if (i == 0) "hypr_primary" else "hypr_secondary"
            StyleSlider(label, (scene.ratioAt(handle.index) * 100).roundToInt(), 10..90, accent,
                Modifier.testTag(tag)) { edit.layout(handle.storeRatio(scene, it / 100f)) }
        }
    }
    HyprOrder(scene.order, scene.hidden, { scene.spec(it).content.title }, accent, "hypr_window") { order, hidden ->
        val changed = scene.hidden - hidden
        val removed = hidden - scene.hidden
        val next = when {
            changed.isNotEmpty() -> scene.show(changed.first())
            removed.isNotEmpty() -> scene.hide(removed.first())
            else -> scene.copy(zoom = null)
        }
        edit.layout(next.reorder(order))
    }
    Library(edit, true, accent)
}

@Composable
private fun Separator() =
    Spacer(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(1.dp).background(editorLine))

@Composable
private fun Library(edit: HyprEdit, layout: Boolean, accent: Color) {
    val draft = edit.draft
    val data = draft.presets
    val names = if (layout) data.layouts.keys else data.styles.keys
    var name by rememberSaveable { mutableStateOf("") }
    val title = stringResource(if (layout) R.string.hypr_editor_layouts else R.string.hypr_editor_styles)
    val placeholder = stringResource(R.string.hypr_editor_name)
    val remove = stringResource(R.string.style_remove)
    val focus = LocalFocusManager.current
    fun store() {
        if (name.isBlank()) return
        edit.change(draft.store(name, layout))
        name = ""
        focus.clearFocus()
    }
    Separator()
    BasicText(title, style = hyprLabel.copy(color = accent))
    Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            name, { if (it.length <= 48 && it.none(Char::isISOControl)) name = it },
            Modifier.weight(1f).heightIn(min = 42.dp).testTag("hypr_name").semantics { contentDescription = title }
                .border(1.dp, editorLine, RoundedCornerShape(7.dp)).padding(horizontal = 10.dp, vertical = 10.dp),
            textStyle = hyprLabel, cursorBrush = SolidColor(accent), singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (name.isEmpty()) BasicText(placeholder, style = hyprLabel.copy(color = faintInk))
                    inner()
                }
            },
        )
        val overwrite = name.trim() in names
        val action = stringResource(if (overwrite) R.string.style_replace else R.string.editor_save)
        Box(
            Modifier.padding(start = 6.dp).testTag("hypr_store").semantics { contentDescription = action }
                .clip(RoundedCornerShape(7.dp)).clickable(name.isNotBlank(), role = Role.Button, onClick = ::store)
                .heightIn(min = 42.dp).widthIn(min = 44.dp).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            val tint = if (name.isBlank()) faintInk else accent
            if (overwrite) BasicText(action, style = hyprLabel.copy(color = tint))
            else WindowGlyph(WindowIcon.Add, tint, Modifier.size(22.dp))
        }
    }
    for (key in names) {
        val current = if (layout) data.layouts[key] == HyprArrangement.from(draft.scene) else data.styles[key] == draft.scene.style
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BasicText(
                key, Modifier.weight(1f).testTag("hypr_saved_$key").selectable(current, role = Role.RadioButton) {
                    edit.change(draft.load(key, layout))
                }.padding(vertical = 13.dp),
                style = hyprLabel.copy(color = if (current) accent else hyprLabel.color, fontSize = 13.sp),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier.size(44.dp).testTag("hypr_delete_$key").semantics { contentDescription = "$remove $key" }
                    .clickable(role = Role.Button) { edit.change(draft.remove(key, layout)) },
                contentAlignment = Alignment.Center,
            ) { WindowGlyph(WindowIcon.Close, faintInk) }
        }
    }
}
