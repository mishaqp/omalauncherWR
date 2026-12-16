package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.widgets.BarModule
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TitleMode

@Composable
internal fun WindowMenu(
    runtime: Runtime,
    state: LauncherState,
    id: String,
    scene: HyprLayout,
    save: (HyprLayout) -> Unit,
    adding: Boolean,
    appearance: () -> Unit,
) {
    var swapping by remember { mutableStateOf(false) }
    var ending by remember { mutableStateOf(false) }
    val ink = LocalWindowInk.current
    val focused = scene.focus
    val title = stringResource(if (swapping) R.string.window_swap else if (ending) R.string.window_end else if (adding) R.string.window_add else R.string.windows_name)
    fun close() { state.windowMenuId = null }
    fun back() {
        if (swapping || ending) {
            swapping = false
            ending = false
        } else close()
    }
    fun apply(next: HyprLayout) {
        save(next)
        close()
    }
    BackHandler { back() }
    LauncherDirection {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = .46f))
            .clickable(interactionSource = null, indication = null, onClick = ::close))
        val shape = RoundedCornerShape(9.dp)
        Column(
            Modifier.padding(start = 10.dp, top = 10.dp, bottom = 10.dp, end = 10.dp)
                .widthIn(max = 332.dp).fillMaxWidth().clip(shape).background(ink.surface).border(1.dp, ink.line, shape)
                .holdsKeys().testTag("window_menu").semantics { paneTitle = title; isTraversalGroup = true }
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Row(Modifier.fillMaxWidth().height(46.dp), verticalAlignment = Alignment.CenterVertically) {
                BasicText(title, Modifier.padding(start = 6.dp).weight(1f),
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp, color = ink.text))
                WindowTool(WindowIcon.Close, stringResource(R.string.link_close), "window_menu_close", ::close)
            }
            key(swapping, ending) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    when {
                        ending -> {
                            BasicText(stringResource(R.string.window_confirm_end), Modifier.padding(8.dp),
                                style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 15.sp))
                            WindowMenuItem(WindowIcon.Close, R.string.window_end, "window_end_confirm", danger = true) {
                                runtime.windowSessions.end(id)
                                close()
                            }
                            WindowMenuItem(WindowIcon.Restore, R.string.files_cancel, "window_end_cancel", action = ::back)
                        }
                        swapping && focused != null -> {
                            for (kind in scene.visible) if (kind != focused) {
                                WindowMenuItem(kind.icon, kind.title, "window_swap_$kind") { apply(scene.swap(focused,kind)) }
                            }
                            WindowMenuItem(WindowIcon.Restore, R.string.files_cancel, "window_swap_back", action = ::back)
                        }
                        adding -> {
                            for (kind in scene.order) if (kind in scene.hidden) {
                                WindowMenuItem(kind.icon, kind.title, "window_show_$kind") { apply(scene.show(kind)) }
                            }
                        }
                        else -> {
                            for (kind in scene.order) {
                                val note = when {
                                    kind in scene.hidden -> stringResource(R.string.window_show)
                                    focused == kind -> null
                                    else -> stringResource(R.string.window_focus)
                                }
                                WindowMenuItem(kind.icon, kind.title, "window_show_$kind", note, focused == kind) { apply(scene.show(kind)) }
                            }
                            if (focused != null && scene.visible.size > 1) {
                                val zoomed = scene.zoom == focused
                                WindowMenuItem(if (zoomed) WindowIcon.Restore else WindowIcon.Expand,
                                    if (zoomed) R.string.window_restore else R.string.window_max, "window_toggle") { apply(scene.toggle(focused)) }
                                WindowMenuItem(WindowIcon.Swap, R.string.window_swap, "window_swap") { swapping = true }
                            }
                            val style = scene.style
                            if (focused != null && (!style.decorated || style.title == TitleMode.Hidden || !style.closeButton)) {
                                WindowMenuItem(WindowIcon.Close, R.string.window_hide, "window_hide", stringResource(focused.title)) {
                                    apply(scene.hide(focused))
                                }
                            }
                            if (BarModule.Settings in style.bar.hidden) {
                                WindowMenuItem(WindowIcon.Settings, R.string.hypr_appearance, "window_menu_style", action = appearance)
                            }
                            WindowMenuItem(WindowIcon.Reset, R.string.window_reset, "window_reset") {
                                val defaults = HyprLayout(id)
                                apply(scene.copy(primary = defaults.primary, secondary = defaults.secondary, zoom = null))
                            }
                            WindowMenuItem(WindowIcon.Grid, R.string.settings_pages, "window_pages") {
                                close()
                                state.show(SettingsPage.Pages)
                            }
                            if (runtime.windowSessions.isLive(id)) {
                                WindowMenuItem(WindowIcon.Terminal, R.string.window_end, "window_end", danger = true) { ending = true }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WindowMenuItem(
    icon: WindowIcon,
    label: Int,
    tag: String,
    hint: String? = null,
    selected: Boolean = false,
    danger: Boolean = false,
    action: () -> Unit,
) {
    val ink = LocalWindowInk.current
    val color = when { danger -> Palette.red; selected -> ink.accent; else -> ink.text }
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = color)
    Spacer(Modifier.height(1.dp).fillMaxWidth().background(ink.text.copy(alpha = .08f)))
    Row(Modifier.testTag(tag).fillMaxWidth().clickable(role = Role.Button, onClick = action)
        .heightIn(min = 45.dp).padding(horizontal = 6.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WindowGlyph(icon,color)
        BasicText(stringResource(label), Modifier.weight(1f), style = style)
        if (hint != null) BasicText(hint, Modifier.widthIn(max = 105.dp), style = style.copy(color = ink.muted, fontSize = 12.sp))
    }
}
