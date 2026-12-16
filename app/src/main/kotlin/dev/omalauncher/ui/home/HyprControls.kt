package dev.omalauncher.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.widgets.BarModule
import dev.omalauncher.widgets.HyprBar
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.TitleMode
import dev.omalauncher.widgets.WorkspaceMode

@Composable
internal fun WindowControls(style: HyprStyle, accent: Color, change: (HyprStyle) -> Unit) {
    var inactive by rememberSaveable { mutableStateOf(false) }
    HyprToggle(R.string.hypr_controls_decorated, style.decorated, accent, Modifier.testTag("hypr_decorated")) {
        change(style.copy(decorated = it))
    }
    if (style.decorated) {
        ChoiceRow(
            listOf(stringResource(R.string.hypr_controls_active), stringResource(R.string.hypr_controls_inactive)),
            if (inactive) 1 else 0, accent, "hypr_focus_",
        ) { inactive = it == 1 }
        Spacer(Modifier.height(6.dp))
        if (inactive) {
            StyleSlider(R.string.style_border_width, style.inactiveBorder, HyprStyle.borders, accent, Modifier.testTag("hypr_inactive_border")) {
                change(style.copy(inactiveBorder = it))
            }
            StyleSlider(R.string.hypr_opacity, style.inactiveOpacity, HyprStyle.opacities, accent, Modifier.testTag("hypr_inactive_opacity")) {
                change(style.copy(inactiveOpacity = it))
            }
        } else {
            StyleSlider(R.string.style_border_width, style.border, HyprStyle.borders, accent, Modifier.testTag("hypr_border")) {
                change(style.copy(border = it))
            }
            StyleSlider(R.string.hypr_opacity, style.opacity, HyprStyle.opacities, accent, Modifier.testTag("hypr_opacity")) {
                change(style.copy(opacity = it))
            }
        }
        ControlHeading(R.string.hypr_controls_all)
        StyleSlider(R.string.hypr_radius, style.radius, HyprStyle.radii, accent, Modifier.testTag("hypr_radius")) {
            change(style.copy(radius = it))
        }
        StyleSlider(R.string.hypr_controls_padding, style.padding, HyprStyle.paddings, accent, Modifier.testTag("hypr_padding")) {
            change(style.copy(padding = it))
        }
    }
    StyleSlider(R.string.hypr_controls_gap, style.gap, HyprStyle.gaps, accent, Modifier.testTag("hypr_gap")) {
        change(style.copy(gap = it))
    }
    StyleSlider(R.string.style_gaps_out, style.outerGap, HyprStyle.gaps, accent, Modifier.testTag("hypr_outer_gap")) {
        change(style.copy(outerGap = it))
    }
    if (!style.decorated) return
    ControlHeading(R.string.hypr_controls_title)
    ChoiceRow(
        listOf(stringResource(R.string.hypr_controls_name), stringResource(R.string.style_icon_only), stringResource(R.string.style_hidden)),
        style.title.ordinal, accent, "hypr_title_",
    ) { change(style.copy(title = TitleMode.entries[it])) }
    if (style.title != TitleMode.Hidden) {
        HyprToggle(R.string.hypr_controls_zoom, style.zoomButton, accent, Modifier.testTag("hypr_zoom_button")) {
            change(style.copy(zoomButton = it))
        }
        HyprToggle(R.string.hypr_controls_hide, style.closeButton, accent, Modifier.testTag("hypr_close_button")) {
            change(style.copy(closeButton = it))
        }
    }
}

@Composable
internal fun BarControls(bar: HyprBar, accent: Color, change: (HyprBar) -> Unit) {
    ChoiceRow(
        listOf(stringResource(R.string.hypr_controls_floating), stringResource(R.string.hypr_controls_fixed)),
        if (bar.floating) 0 else 1, accent, "hypr_bar_mode_",
    ) { change(bar.copy(floating = it == 0)) }
    ChoiceRow(
        listOf(stringResource(R.string.hypr_controls_top), stringResource(R.string.hypr_controls_bottom)),
        if (bar.bottom) 1 else 0, accent, "hypr_bar_position_",
    ) { change(bar.copy(bottom = it == 1)) }
    Spacer(Modifier.height(6.dp))
    StyleSlider(R.string.hypr_controls_height, bar.height, HyprBar.heights, accent, Modifier.testTag("hypr_bar_height")) {
        change(bar.copy(height = it))
    }
    StyleSlider(R.string.hypr_opacity, bar.opacity, HyprStyle.opacities, accent, Modifier.testTag("hypr_bar_opacity")) {
        change(bar.copy(opacity = it))
    }
    StyleSlider(R.string.hypr_controls_margin, bar.margin, HyprBar.margins, accent, Modifier.testTag("hypr_bar_margin")) {
        change(bar.copy(margin = it))
    }
    StyleSlider(R.string.hypr_controls_spacing, bar.spacing, HyprBar.spacings, accent, Modifier.testTag("hypr_bar_spacing")) {
        change(bar.copy(spacing = it))
    }
    ControlHeading(R.string.hypr_controls_modules)
    HyprOrder(bar.order, bar.hidden, ::moduleLabel, accent, "hypr_module") { order, hidden ->
        change(bar.copy(order = order, hidden = hidden))
    }
    if (BarModule.Menu in bar.hidden && BarModule.Settings in bar.hidden) {
        val path = listOf(
            stringResource(R.string.settings_title), stringResource(R.string.settings_pages), stringResource(R.string.hypr_appearance),
        ).joinToString(" › ")
        BasicText(
            stringResource(R.string.hypr_controls_menu_hint, path), Modifier.padding(vertical = 8.dp),
            style = hyprLabel.copy(color = faintInk),
        )
    }
    if (BarModule.Workspaces !in bar.hidden) {
        ControlHeading(R.string.hypr_controls_workspaces)
        ChoiceRow(
            listOf(
                stringResource(R.string.hypr_controls_numbers),
                stringResource(R.string.hypr_controls_dots),
                stringResource(R.string.hypr_controls_current),
            ),
            bar.workspaces.ordinal, accent, "hypr_workspace_",
        ) { change(bar.copy(workspaces = WorkspaceMode.entries[it])) }
    }
}

@StringRes
private fun moduleLabel(module: BarModule) = when (module) {
    BarModule.Menu -> R.string.window_bar_menu
    BarModule.Workspaces -> R.string.hypr_controls_workspaces
    BarModule.Windows -> R.string.windows_name
    BarModule.Add -> R.string.window_add
    BarModule.Settings -> R.string.hypr_appearance
}

@Composable
private fun ControlHeading(@StringRes label: Int) {
    BasicText(
        stringResource(label), Modifier.padding(top = 4.dp, bottom = 8.dp).semantics { heading() },
        style = hyprLabel.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
internal fun HyprToggle(
    @StringRes label: Int,
    checked: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    change: (Boolean) -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 46.dp).toggleable(checked, role = Role.Switch, onValueChange = change)
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(stringResource(label), Modifier.weight(1f).padding(end = 10.dp), style = hyprLabel)
        val darkThumb = checked && accent.luminance() > .2f
        Box(
            Modifier.size(40.dp, 23.dp).background(if (checked) accent else Color(0xff454c5a), CircleShape).padding(4.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Spacer(Modifier.size(15.dp).background(if (darkThumb) Color(0xff141820) else hyprLabel.color, CircleShape))
        }
    }
}

@Composable
internal fun <T> HyprOrder(
    order: List<T>,
    hidden: Set<T>,
    title: (T) -> Int,
    accent: Color,
    tag: String,
    change: (List<T>, Set<T>) -> Unit,
) {
    for ((index, item) in order.withIndex()) key(item) {
        val label = title(item)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            HyprToggle(label, item !in hidden, accent, Modifier.weight(1f).testTag("${tag}_$item")) { visible ->
                change(order, if (visible) hidden - item else hidden + item)
            }
            Spacer(Modifier.width(6.dp))
            for (step in -1..1 step 2) {
                val destination = index + step
                if (destination !in order.indices) {
                    Spacer(Modifier.width(44.dp))
                } else {
                    val up = step < 0
                    val direction = stringResource(if (up) R.string.editor_key_up else R.string.editor_key_down)
                    val move = stringResource(label) + " · " + direction
                    Box(
                        Modifier.size(44.dp).testTag(if (up) "${tag}_up_$item" else "${tag}_down_$item")
                            .semantics { contentDescription = move }.clickable(role = Role.Button) {
                                change(order.toMutableList().apply { add(destination, removeAt(index)) }, hidden)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        WindowGlyph(WindowIcon.Up, hyprLabel.color, Modifier.rotate(if (up) 0f else 180f))
                    }
                }
            }
        }
    }
}
