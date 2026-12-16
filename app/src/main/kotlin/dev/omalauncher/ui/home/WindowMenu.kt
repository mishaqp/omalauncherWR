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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.androidwindow.AndroidTile
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.BarModule
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TitleMode

private enum class MenuPage { Windows, Swap, End, Replace, Linux, Android, Recents, Move, CloseApp }

private data class Replacement(val owner: AndroidTile, val choice: AndroidChoice)

private fun taskLabel(label: String, id: Int?) = if (id == null) label else "$label #$id"

private val AndroidTile.menuLabel get() = taskLabel(label, recent?.taskId)

private fun Runtime.windowName(window: XdgToplevel) = displayName(window.appId.trim(), window.title.trim())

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
    var page by remember(id) { mutableStateOf(MenuPage.Windows) }
    var query by remember(id, page) { mutableStateOf("") }
    var replacement by remember(id, page) { mutableStateOf<Replacement?>(null) }
    var failed by remember(id, page) { mutableStateOf(false) }
    var declined by remember(id, page) { mutableStateOf<AndroidChoice?>(null) }
    val ink = LocalWindowInk.current
    val focused = scene.focus
    val tile = runtime.wm.tile
    val app = tile?.let { runtime.windowName(it.window) }
    val embedded = if (tile?.pageId == id) app else null
    val android = runtime.androidWindows
    val local = android.tile(id, focused)
    val canLinux = tile == null && focused == HyprWindow.Music && local == null
    val canAndroid = android.supported && focused != null && (focused != HyprWindow.Music || embedded == null)
    val picker = page == MenuPage.Android || page == MenuPage.Recents
    val pending = replacement
    if (page == MenuPage.Recents) {
        DisposableEffect(android) {
            android.loadRecents()
            onDispose { android.clearRecents() }
        }
    }
    val title = stringResource(when (if (pending != null) MenuPage.Replace else page) {
        MenuPage.Windows -> if (adding) R.string.window_add else R.string.windows_name
        MenuPage.Swap -> R.string.window_swap
        MenuPage.End -> R.string.window_end
        MenuPage.Replace -> R.string.hypr_linux_replace
        MenuPage.Linux -> R.string.hypr_linux_app
        MenuPage.Android -> R.string.hypr_android_app
        MenuPage.Recents -> R.string.hypr_tasks_recents
        MenuPage.Move -> R.string.hypr_tasks_move
        MenuPage.CloseApp -> R.string.link_close
    })
    @Composable
    fun HyprWindow.label() = android.tile(id, this)?.menuLabel ?: when {
        this == HyprWindow.Music && embedded != null -> embedded
        else -> stringResource(this.title)
    }
    fun HyprWindow.glyph() = when {
        android.tile(id, this) != null -> WindowIcon.Phone
        this == HyprWindow.Music && embedded != null -> WindowIcon.Grid
        else -> icon
    }
    fun close() { state.windowMenuId = null }
    fun back() {
        failed = false
        declined = null
        if (replacement != null) {
            replacement = null
            return
        }
        when (page) {
            MenuPage.Windows -> close()
            MenuPage.Linux, MenuPage.Android, MenuPage.Recents -> page = MenuPage.Replace
            else -> page = MenuPage.Windows
        }
    }
    fun apply(next: HyprLayout) {
        save(next)
        close()
    }
    fun available(kind: HyprWindow) = kind != HyprWindow.Music || runtime.wm.tile?.pageId != id
    fun put(kind: HyprWindow, choice: AndroidChoice, expected: AndroidTile? = null) {
        val accepted = available(kind) && android.tile(id, kind) === expected && if (choice.recent != null) {
            android.take(id, kind, choice.recent, choice.app.label)
        } else {
            android.open(id, kind, choice.app.component, choice.app.label)
        }
        if (accepted) apply(scene.show(kind)) else {
            declined = choice
            failed = true
        }
    }
    BackHandler { back() }
    LauncherDirection {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = .46f))
            .clickable(interactionSource = null, indication = null, onClick = { close() }))
        val shape = RoundedCornerShape(9.dp)
        Column(
            Modifier.then(if (picker && pending == null) Modifier.imePadding() else Modifier).padding(10.dp)
                .widthIn(max = 332.dp).fillMaxWidth().clip(shape).background(ink.surface).border(1.dp, ink.line, shape)
                .holdsKeys().testTag("window_menu").semantics { paneTitle = title; isTraversalGroup = true }
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                if (picker) {
                    WindowTool(WindowIcon.Back, stringResource(R.string.hypr_android_back), "window_android_back") { back() }
                }
                BasicText(title, Modifier.padding(start = 6.dp).weight(1f),
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp, color = ink.text))
                if (page == MenuPage.Recents && pending == null && android.recents != null) {
                    WindowTool(WindowIcon.Reset, stringResource(R.string.home_refresh), "window_recent_refresh") {
                        failed = false
                        declined = null
                        android.loadRecents()
                    }
                }
                WindowTool(WindowIcon.Close, stringResource(R.string.link_close), "window_menu_close", { close() })
            }
            if (failed) {
                val isApp = picker || page == MenuPage.Move
                val message = when {
                    !isApp -> R.string.hypr_linux_failed
                    android.error == "TASK_IN_USE" -> R.string.hypr_tasks_in_use
                    android.error == "WINDOW_LIMIT" -> R.string.hypr_tasks_limit
                    else -> R.string.hypr_android_failed
                }
                BasicText(stringResource(message), Modifier.testTag(if (isApp) "window_android_error" else "window_linux_error").padding(8.dp),
                    style = TextStyle(fontFamily = FontFamily.Monospace, color = Palette.red, fontSize = 14.sp))
                val choice = declined
                if (choice?.recent != null && message != R.string.hypr_tasks_in_use) {
                    WindowMenuItem(WindowIcon.Phone, stringResource(R.string.hypr_android_launch),
                        "window_recent_regular", detail = choice.app.label) {
                        close()
                        runtime.androidApps.open(choice.app.component, null)
                    }
                }
            }
            key(page) {
                if (pending != null) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        val next = taskLabel(pending.choice.app.label, pending.choice.recent?.taskId)
                        BasicText(stringResource(R.string.hypr_tasks_warning, pending.owner.menuLabel, next),
                            Modifier.padding(8.dp), style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 14.sp))
                        for (kind in scene.order) if (available(kind) && android.tile(id, kind) == null) {
                            WindowMenuItem(kind.icon, stringResource(R.string.hypr_tasks_use, stringResource(kind.title)),
                                "window_android_use_$kind") { put(kind, pending.choice) }
                        }
                        WindowMenuItem(WindowIcon.Phone, R.string.style_replace, "window_android_confirm", danger = true) {
                            put(pending.owner.kind, pending.choice, pending.owner)
                        }
                        WindowMenuItem(WindowIcon.Restore, R.string.files_cancel, "window_android_cancel", action = { back() })
                    }
                } else if (picker) {
                    AndroidPicker(runtime, page == MenuPage.Recents, query, { query = it }) { choice ->
                        failed = false
                        declined = null
                        when {
                            focused == null || !canAndroid -> failed = true
                            local == null -> put(focused, choice)
                            else -> replacement = Replacement(local, choice)
                        }
                    }
                } else Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (page == MenuPage.Windows && !adding && local != null) {
                        if (local.live) {
                            WindowMenuItem(WindowIcon.Expand, stringResource(R.string.hypr_android_fullscreen),
                                "window_android_fullscreen", detail = local.menuLabel) {
                                android.fullscreen(local)
                                close()
                            }
                        }
                        if (!local.live && local.error != null) {
                            WindowMenuItem(WindowIcon.Phone, stringResource(R.string.hypr_android_launch),
                                "window_android_regular", detail = local.menuLabel) {
                                android.close(local)
                                close()
                                runtime.androidApps.open(local.component, null)
                            }
                        }
                        WindowMenuItem(WindowIcon.Swap, R.string.hypr_tasks_move, "window_android_move") { page = MenuPage.Move }
                        if (local.live) {
                            WindowMenuItem(WindowIcon.Restore, stringResource(R.string.hypr_android_close),
                                "window_android_restore", detail = stringResource(local.kind.title)) {
                                android.restore(local)
                                close()
                            }
                        }
                        if (local.live || local.error == null) {
                            WindowMenuItem(WindowIcon.Close, stringResource(R.string.link_close),
                                "window_android_close", detail = local.menuLabel, danger = true) { page = MenuPage.CloseApp }
                        } else {
                            WindowMenuItem(WindowIcon.Restore, stringResource(R.string.hypr_android_close),
                                "window_android_close", detail = stringResource(local.kind.title)) {
                                android.close(local)
                                close()
                            }
                        }
                    }
                    if (page == MenuPage.Windows && tile != null) {
                        WindowMenuItem(WindowIcon.Restore, stringResource(R.string.hypr_linux_return), "window_return", detail = app) {
                            if (runtime.wm.restore(tile)) close() else failed = true
                        }
                    }
                    when {
                        page == MenuPage.CloseApp -> {
                            if (local != null) {
                                BasicText(stringResource(R.string.hypr_tasks_end, local.menuLabel), Modifier.padding(8.dp),
                                    style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 14.sp))
                                WindowMenuItem(WindowIcon.Close, R.string.link_close, "window_android_close_confirm", danger = true) {
                                    android.close(local)
                                    close()
                                }
                            }
                            WindowMenuItem(WindowIcon.Restore, R.string.files_cancel, "window_android_close_back", action = { back() })
                        }
                        page == MenuPage.Move -> {
                            if (local != null) for (kind in scene.order) if (kind != local.kind && available(kind)) {
                                val target = android.tile(id, kind)
                                val hint = if (target != null) stringResource(R.string.window_swap) else null
                                WindowMenuItem(kind.icon, stringResource(kind.title), "window_android_move_$kind",
                                    hint = hint, detail = target?.menuLabel) {
                                    if (available(kind) && android.tile(id, kind) === target && android.move(local, kind)) {
                                        apply(scene.show(kind))
                                    } else failed = true
                                }
                            }
                            WindowMenuItem(WindowIcon.Restore, R.string.files_cancel, "window_android_move_back", action = { back() })
                        }
                        page == MenuPage.Replace -> {
                            if (canLinux) {
                                WindowMenuItem(WindowIcon.Grid, R.string.hypr_linux_app, "window_linux") { page = MenuPage.Linux }
                            }
                            if (canAndroid) {
                                if (android.settings.enabled) {
                                    WindowMenuItem(WindowIcon.Phone, R.string.hypr_android_app, "window_android") { page = MenuPage.Android }
                                    WindowMenuItem(WindowIcon.Reset, R.string.hypr_tasks_recents, "window_recent") { page = MenuPage.Recents }
                                } else {
                                    WindowMenuItem(WindowIcon.Settings, R.string.hypr_android_app, "window_android_settings",
                                        hint = stringResource(R.string.settings_title)) {
                                        close()
                                        state.show(SettingsPage.AndroidWindows)
                                    }
                                }
                            }
                            WindowMenuItem(WindowIcon.Restore, R.string.hypr_linux_back, "window_replace_back", action = { back() })
                        }
                        page == MenuPage.Linux -> {
                            val windows = runtime.wm.appWindows.filter {
                                it !== tile?.window && !it.surface.destroyed && !it.appId.startsWith(TerminalTiles.APP_ID_PREFIX)
                            }
                            if (windows.isEmpty()) {
                                BasicText(stringResource(R.string.hypr_linux_empty), Modifier.testTag("window_linux_empty").padding(8.dp),
                                    style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.muted, fontSize = 14.sp))
                            }
                            windows.forEachIndexed { index, window ->
                                key(window) {
                                    val name = runtime.windowName(window)
                                    val number = runtime.wm.handleOf(window)?.substringAfterLast('-') ?: (index + 1).toString()
                                    val detail = window.title.trim().takeIf { it.isNotEmpty() && it != name }
                                    WindowMenuItem(WindowIcon.Grid, name, "window_choose_$index", "#$number", detail = detail) {
                                        if (runtime.wm.embed(window, id)) apply(scene.show(HyprWindow.Music)) else failed = true
                                    }
                                }
                            }
                            WindowMenuItem(WindowIcon.Restore, R.string.hypr_linux_back, "window_linux_back", action = { back() })
                        }
                        page == MenuPage.End -> {
                            BasicText(stringResource(R.string.window_confirm_end), Modifier.padding(8.dp),
                                style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 15.sp))
                            WindowMenuItem(WindowIcon.Close, R.string.window_end, "window_end_confirm", danger = true) {
                                runtime.windowSessions.end(id)
                                close()
                            }
                            WindowMenuItem(WindowIcon.Restore, R.string.files_cancel, "window_end_cancel", action = { back() })
                        }
                        page == MenuPage.Swap && focused != null -> {
                            for (kind in scene.visible) if (kind != focused) {
                                WindowMenuItem(kind.glyph(), kind.label(), "window_swap_$kind") { apply(scene.swap(focused,kind)) }
                            }
                            WindowMenuItem(WindowIcon.Restore, R.string.files_cancel, "window_swap_back", action = { back() })
                        }
                        adding -> {
                            for (kind in scene.order) if (kind in scene.hidden) {
                                WindowMenuItem(kind.glyph(), kind.label(), "window_show_$kind") { apply(scene.show(kind)) }
                            }
                        }
                        else -> {
                            for (kind in scene.order) {
                                val note = when {
                                    kind in scene.hidden -> stringResource(R.string.window_show)
                                    focused == kind -> null
                                    else -> stringResource(R.string.window_focus)
                                }
                                WindowMenuItem(kind.glyph(), kind.label(), "window_show_$kind", note, focused == kind) { apply(scene.show(kind)) }
                            }
                            if (canLinux || canAndroid) {
                                WindowMenuItem(WindowIcon.Grid, R.string.hypr_linux_replace, "window_replace") { page = MenuPage.Replace }
                            }
                            if (focused != null && scene.visible.size > 1) {
                                val zoomed = scene.zoom == focused
                                WindowMenuItem(if (zoomed) WindowIcon.Restore else WindowIcon.Expand,
                                    if (zoomed) R.string.window_restore else R.string.window_max, "window_toggle") { apply(scene.toggle(focused)) }
                                WindowMenuItem(WindowIcon.Swap, R.string.window_swap, "window_swap") { page = MenuPage.Swap }
                            }
                            val style = scene.style
                            if (focused != null && (!style.decorated || style.title == TitleMode.Hidden || !style.closeButton)) {
                                WindowMenuItem(WindowIcon.Close, R.string.window_hide, "window_hide", focused.label()) {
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
                            if (android.tile(id, HyprWindow.Terminal) == null && runtime.windowSessions.isLive(id)) {
                                WindowMenuItem(WindowIcon.Terminal, R.string.window_end, "window_end", danger = true) { page = MenuPage.End }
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
    danger: Boolean = false,
    action: () -> Unit,
) = WindowMenuItem(icon, stringResource(label), tag, hint, danger = danger, action = action)

@Composable
private fun WindowMenuItem(
    icon: WindowIcon,
    label: String,
    tag: String,
    hint: String? = null,
    selected: Boolean = false,
    danger: Boolean = false,
    detail: String? = null,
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
        val muted = style.copy(color = ink.muted, fontSize = 12.sp)
        Column(Modifier.weight(1f)) {
            BasicText(label, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) BasicText(detail, style = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (hint != null) BasicText(hint, Modifier.widthIn(max = 105.dp), style = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
