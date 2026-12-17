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
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.holdsKeys
import dev.omalauncher.SettingsPage
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TileSpec
import dev.omalauncher.widgets.TileClose

private enum class MenuPage {
    Windows, Add, Swap, End, Replace, Linux, Android, Recents, Move, CloseApp,
    Web, Folder, Owl, OwlApp, Shortcut, Icon, Transfer, Remove,
}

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
    initialAdd: Boolean,
    appearance: () -> Unit,
) {
    var adding by remember(id) { mutableStateOf(initialAdd) }
    var page by remember(id) { mutableStateOf(if (initialAdd) MenuPage.Add else MenuPage.Windows) }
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
    val canLinux = tile == null && focused != null && local == null
    val canAndroid = android.supported && focused != null && (tile?.kind != focused || embedded == null)
    val picker = page == MenuPage.Android || page == MenuPage.Recents
    val pending = replacement
    val slots = scene.order.size < HyprWindow.entries.size
    val desks = runtime.widgets.layout.desks()
    val destinations = runtime.widgets.pages.mapIndexedNotNull { index, number ->
        val other = desks[number] ?: return@mapIndexedNotNull null
        if (!other.enabled || other.id == id || other.order.size >= HyprWindow.entries.size) null
        else (index + 1) to (number to other.id)
    }
    val field = picker || page == MenuPage.Web || page == MenuPage.Folder || page == MenuPage.Shortcut || page == MenuPage.Icon
    if (page == MenuPage.Recents) {
        DisposableEffect(android) {
            android.loadRecents()
            onDispose { android.clearRecents() }
        }
    }
    val title = stringResource(when (if (pending != null) MenuPage.Replace else page) {
        MenuPage.Windows -> R.string.windows_name
        MenuPage.Add -> R.string.window_add
        MenuPage.Web -> R.string.hypr_web
        MenuPage.Folder -> R.string.home_folder
        MenuPage.Owl -> R.string.hypr_owl
        MenuPage.OwlApp -> R.string.hypr_owl_app
        MenuPage.Shortcut -> R.string.hypr_shortcut
        MenuPage.Icon -> R.string.hypr_icon
        MenuPage.Transfer -> R.string.hypr_move_desk
        MenuPage.Remove -> R.string.hypr_remove_window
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
        this == tile?.kind && embedded != null -> embedded
        else -> hyprOwlTitle(runtime, scene.spec(this)) ?: stringResource(scene.spec(this).content.title)
    }
    fun HyprWindow.glyph() = when {
        android.tile(id, this) != null -> WindowIcon.Phone
        this == tile?.kind && embedded != null -> WindowIcon.Grid
        else -> scene.spec(this).content.icon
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
            MenuPage.Add -> if (initialAdd) close() else { adding = false; page = MenuPage.Windows }
            MenuPage.Linux, MenuPage.Android, MenuPage.Recents -> page = if (adding) MenuPage.Add else MenuPage.Replace
            MenuPage.Web, MenuPage.Folder, MenuPage.Owl, MenuPage.OwlApp, MenuPage.Shortcut, MenuPage.Icon -> page = MenuPage.Add
            else -> page = MenuPage.Windows
        }
    }
    fun apply(next: HyprLayout) {
        state.windowWallpaperId = null
        save(next)
        close()
    }
    fun create(type: TileContent, value: String = "") {
        scene.add(TileSpec(type, value))?.let(::apply)
    }
    fun available(kind: HyprWindow) = runtime.wm.tile?.let { it.kind != kind || it.pageId != id } != false
    fun put(kind: HyprWindow, choice: AndroidChoice, next: HyprLayout = scene) {
        val accepted = available(kind) && android.tile(id, kind) == null && if (choice.recent != null) {
            android.take(id, kind, choice.recent, choice.app.label)
        } else {
            android.open(id, kind, choice.app.component, choice.app.label)
        }
        if (accepted) apply(next.withAndroidApp(kind, choice.app.component.flattenToString()).show(kind)) else {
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
            Modifier.then(if (field && pending == null) Modifier.imePadding() else Modifier).padding(10.dp)
                .widthIn(max = 332.dp).fillMaxWidth().clip(shape).background(ink.surface).border(1.dp, ink.line, shape)
                .holdsKeys().testTag("window_menu").semantics { paneTitle = title; isTraversalGroup = true }
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                if (page != MenuPage.Windows && (page != MenuPage.Add || !initialAdd)) {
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
                if (page == MenuPage.Add || page == MenuPage.Windows) {
                    BasicText("${scene.order.size}/${HyprWindow.entries.size}", style = TextStyle(
                        fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = ink.muted))
                }
                WindowTool(WindowIcon.Close, stringResource(R.string.link_close), "window_menu_close", { close() })
            }
            if (failed || pending?.owner?.error != null) {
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
                            WindowMenuItem(kind.glyph(), stringResource(R.string.hypr_tasks_use, kind.label()),
                                "window_android_use_$kind") { put(kind, pending.choice) }
                        }
                        WindowMenuItem(WindowIcon.Phone, R.string.style_replace, "window_android_confirm", danger = true) {
                            val owner = pending.owner
                            val kind = owner.kind
                            val choice = pending.choice
                            if (android.tile(id, kind) === owner && available(kind) &&
                                (choice.recent == null || choice.recent in android.recents.orEmpty()) &&
                                android.canPlace(id, kind, choice.app.component, choice.recent)) {
                                failed = false
                                android.restoreBefore(listOf(owner)) {
                                    if (state.windowMenuId == id && replacement === pending &&
                                        runtime.widgets.layout.desks().values.any { it == scene }) {
                                        put(kind, choice)
                                    }
                                }
                            } else failed = true
                        }
                        WindowMenuItem(WindowIcon.Restore, R.string.files_cancel, "window_android_cancel", action = { back() })
                    }
                } else if (page == MenuPage.Shortcut || page == MenuPage.Icon) {
                    AndroidPicker(runtime, false, query, { query = it }) {
                        val component = it.app.component.flattenToString()
                        if (page == MenuPage.Icon) {
                            save(scene.addIcon(component))
                            if (scene.visible.isNotEmpty()) state.windowWallpaperId = id
                            close()
                        } else create(TileContent.Shortcut, component)
                    }
                } else if (page == MenuPage.Folder) {
                    HyprFolderPicker(runtime) { create(TileContent.Folder, it) }
                } else if (page == MenuPage.Web) {
                    WebAddress(query, { query = it }) { create(TileContent.Web, it) }
                } else if (picker) {
                    AndroidPicker(runtime, page == MenuPage.Recents, query, { query = it }) { choice ->
                        failed = false
                        declined = null
                        when {
                            adding -> {
                                val next = scene.add(TileSpec(TileContent.Android, choice.app.component.flattenToString()))
                                val slot = next?.focus
                                if (next != null && slot != null) put(slot, choice, next = next) else failed = true
                            }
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
                        if (android.canLaunchNormally(local)) {
                            WindowMenuItem(WindowIcon.Phone, stringResource(R.string.hypr_android_launch),
                                "window_android_regular", detail = local.menuLabel) {
                                android.restore(local)
                                close()
                                runtime.androidApps.open(local.component, null)
                            }
                        }
                        WindowMenuItem(WindowIcon.Swap, R.string.hypr_tasks_move, "window_android_move") { page = MenuPage.Move }
                        if (local.live) {
                            WindowMenuItem(WindowIcon.Restore, stringResource(R.string.hypr_android_close),
                                "window_android_restore", detail = stringResource(scene.spec(local.kind).content.title)) {
                                android.restore(local)
                                close()
                            }
                        }
                        if (local.live || local.error == null) {
                            WindowMenuItem(WindowIcon.Close, stringResource(R.string.link_close),
                                "window_android_close", detail = local.menuLabel, danger = true) { page = MenuPage.CloseApp }
                        } else {
                            WindowMenuItem(WindowIcon.Restore, stringResource(R.string.hypr_android_close),
                                "window_android_close", detail = stringResource(scene.spec(local.kind).content.title)) {
                                android.restore(local)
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
                                WindowMenuItem(kind.glyph(), stringResource(scene.spec(kind).content.title), "window_android_move_$kind",
                                    hint = hint, detail = target?.menuLabel) {
                                    val from = local.kind
                                    if (available(kind) && android.tile(id, kind) === target && android.move(local, kind)) {
                                        apply(scene.movedAndroid(from, kind, local.component.flattenToString(),
                                            target?.component?.flattenToString()).show(kind))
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
                                        val next = if (adding) scene.add(TileSpec(TileContent.Linux)) else scene
                                        val slot = next?.focus
                                        if (next != null && slot != null && runtime.wm.embed(window, id, slot)) {
                                            apply(next.show(slot))
                                        } else failed = true
                                    }
                                }
                            }
                            WindowMenuItem(WindowIcon.Restore, R.string.hypr_linux_back, "window_linux_back", action = { back() })
                        }
                        page == MenuPage.End -> {
                            BasicText(stringResource(R.string.window_confirm_end), Modifier.padding(8.dp),
                                style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 15.sp))
                            WindowMenuItem(WindowIcon.Close, R.string.window_end, "window_end_confirm", danger = true) {
                                if (focused != null) runtime.windowSessions.end(scene.sessionKey(focused))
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
                        page == MenuPage.Add -> {
                            if (slots) {
                                WindowChoices(runtime, select = { type ->
                                    when (type) {
                                        TileContent.Android -> if (android.settings.enabled) page = MenuPage.Android else {
                                            close()
                                            state.show(SettingsPage.AndroidWindows)
                                        }
                                        TileContent.Linux -> page = MenuPage.Linux
                                        TileContent.Web -> page = MenuPage.Web
                                        TileContent.Owl -> page = MenuPage.Owl
                                        TileContent.OwlApp -> page = MenuPage.OwlApp
                                        TileContent.Shortcut -> page = MenuPage.Shortcut
                                        TileContent.Folder -> page = MenuPage.Folder
                                        else -> create(type)
                                    }
                                })
                                if (android.supported && android.settings.enabled) {
                                    WindowMenuItem(WindowIcon.Reset, R.string.hypr_tasks_recents, "window_recent") { page = MenuPage.Recents }
                                }
                            }
                            if (scene.icons.size < 24) {
                                WindowMenuItem(WindowIcon.Home, R.string.hypr_icon, "window_create_Icon") { page = MenuPage.Icon }
                            }
                            for (kind in scene.order) if (kind in scene.hidden) {
                                WindowMenuItem(kind.glyph(), kind.label(), "window_show_$kind", stringResource(R.string.window_show)) { apply(scene.show(kind)) }
                            }
                        }
                        page == MenuPage.Owl || page == MenuPage.OwlApp -> {
                            val apps = page == MenuPage.OwlApp
                            val type = if (apps) TileContent.OwlApp else TileContent.Owl
                            val choices = if (apps) {
                                val engine = runtime.widgets
                                val used = desks.values.flatMap { it.order.map(it::spec) }
                                    .filter { it.content == type }.mapTo(HashSet()) { it.value }
                                engine.apps().filter {
                                    it.file.name !in used && engine.instance(it) != null && engine.missing[it.file.name].isNullOrEmpty()
                                }
                            } else hyprOwlChoices(runtime)
                            if (!apps && choices.isEmpty()) BasicText(stringResource(R.string.hypr_no_owl), Modifier.padding(12.dp),
                                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = ink.muted))
                            choices.forEachIndexed { index, choice ->
                                val tag = if (apps) "window_owl_app_$index" else "window_owl_$index"
                                WindowMenuItem(type.icon, choice.name, tag) { create(type, choice.file.name) }
                            }
                            WindowMenuItem(WindowIcon.Add, if (apps) R.string.store_apps_title else R.string.store_widgets_title,
                                "window_owl_store") {
                                close()
                                state.show(if (apps) SettingsPage.AppStore else SettingsPage.Store)
                            }
                        }
                        page == MenuPage.Transfer && focused != null -> {
                            for ((number, destination) in destinations) {
                                WindowMenuItem(WindowIcon.Grid, stringResource(R.string.hyprland_title) + " · " + number, "window_transfer_$number") {
                                    if (!state.transferTile(runtime, scene, focused, destination)) failed = true
                                }
                            }
                        }
                        page == MenuPage.Remove && focused != null -> {
                            BasicText(stringResource(R.string.hypr_tasks_end, focused.label()), Modifier.padding(8.dp),
                                style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 14.sp))
                            WindowMenuItem(WindowIcon.Close, R.string.hypr_remove_window, "window_remove_confirm", danger = true) {
                                apply(scene.remove(focused))
                            }
                            WindowMenuItem(WindowIcon.Restore, R.string.files_cancel, "window_remove_back", action = { back() })
                        }
                        else -> {
                            if (focused != null) {
                                val spec = scene.spec(focused)
                                val floating = spec.floating != null
                                val remove = spec.close == TileClose.Remove
                                WindowMenuItem(if (floating) WindowIcon.Grid else WindowIcon.Float,
                                    if (floating) R.string.hypr_tile_window else R.string.hypr_float_window,
                                    "window_float", hint = focused.label()) { apply(scene.toggleFloating(focused)) }
                                if (canLinux || canAndroid) {
                                    WindowMenuItem(WindowIcon.Grid, R.string.hypr_linux_replace, "window_replace") { page = MenuPage.Replace }
                                }
                                if (destinations.isNotEmpty()) {
                                    WindowMenuItem(WindowIcon.Shortcut, R.string.hypr_move_desk, "window_transfer") { page = MenuPage.Transfer }
                                }
                                if (scene.visible.size > 1 || scene.zoom == focused || floating) {
                                    val zoomed = scene.zoom == focused
                                    WindowMenuItem(if (zoomed) WindowIcon.Restore else WindowIcon.Expand,
                                        if (zoomed) R.string.window_restore else R.string.window_max, "window_toggle") { apply(scene.toggle(focused)) }
                                }
                                if (scene.visible.size > 1) {
                                    WindowMenuItem(WindowIcon.Swap, R.string.window_swap, "window_swap") { page = MenuPage.Swap }
                                }
                                WindowMenuItem(WindowIcon.Restore, R.string.window_hide, "window_hide") { apply(scene.hide(focused)) }
                                WindowMenuItem(WindowIcon.Settings, R.string.hypr_close_action, "window_close_action",
                                    stringResource(if (remove) R.string.hypr_remove_window else R.string.window_hide)) {
                                    save(scene.edit(focused, spec.copy(close = if (remove) TileClose.Hide else TileClose.Remove)))
                                }
                                WindowMenuItem(WindowIcon.Close, R.string.hypr_remove_window, "window_remove", danger = true) {
                                    if (spec.content == TileContent.Terminal && runtime.windowSessions.isLive(scene.sessionKey(focused)) ||
                                        local != null || embedded != null && tile?.kind == focused
                                    ) page = MenuPage.Remove else apply(scene.remove(focused))
                                }
                                if (local == null && spec.content == TileContent.Terminal && runtime.windowSessions.isLive(scene.sessionKey(focused))) {
                                    WindowMenuItem(WindowIcon.Terminal, R.string.window_end, "window_end", danger = true) { page = MenuPage.End }
                                }
                            }
                            if (EtaEntry.Hold in LocalEtaEntries.current) {
                                WindowMenuItem(WindowIcon.Agent, R.string.eta_surface_ask, "window_ask_eta") { state.openEta() }
                            }
                            if (slots || scene.hidden.isNotEmpty() || scene.icons.size < 24) {
                                WindowMenuItem(WindowIcon.Add, R.string.window_add, "window_menu_add") { adding = true; page = MenuPage.Add }
                            }
                            if (scene.icons.isNotEmpty() && scene.visible.isNotEmpty()) {
                                val desktop = state.windowWallpaperId == id
                                WindowMenuItem(WindowIcon.Home, if (desktop) R.string.windows_name else R.string.style_icons, "window_desktop_icons") {
                                    state.windowWallpaperId = if (desktop) null else id
                                    close()
                                }
                            }
                            fun status(enabled: Boolean) = if (enabled) R.string.style_on else R.string.style_off
                            WindowMenuItem(WindowIcon.Settings, R.string.hypr_dock, "window_toggle_dock", stringResource(status(scene.dock))) {
                                save(scene.copy(dock = !scene.dock))
                            }
                            WindowMenuItem(WindowIcon.Settings, R.string.hypr_editor_bar, "window_toggle_bar", stringResource(status(scene.barVisible))) {
                                save(scene.copy(barVisible = !scene.barVisible))
                            }
                            WindowMenuItem(WindowIcon.Settings, R.string.hypr_appearance, "window_menu_style", action = appearance)
                            WindowMenuItem(WindowIcon.Reset, R.string.window_reset, "window_reset") {
                                apply(scene.copy(primary = .49f, secondary = .51f, splits = emptyList(), zoom = null, docking = ""))
                            }
                            WindowMenuItem(WindowIcon.Grid, R.string.settings_pages, "window_pages") {
                                close()
                                state.show(SettingsPage.Pages)
                            }
                            for (kind in scene.order) {
                                val note = when {
                                    kind in scene.hidden -> stringResource(R.string.window_show)
                                    focused == kind -> null
                                    else -> stringResource(R.string.window_focus)
                                }
                                WindowMenuItem(kind.glyph(), kind.label(), "window_show_$kind", note, focused == kind) { apply(scene.show(kind)) }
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
