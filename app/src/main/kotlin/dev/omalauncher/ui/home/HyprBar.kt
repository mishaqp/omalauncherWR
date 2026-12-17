package dev.omalauncher.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.eta.EtaTaskCapsule
import dev.omalauncher.eta.EtaTaskSlot
import dev.omalauncher.apps.androidAppKey
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.widgets.BarModule
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.WorkspaceMode

private fun HyprLayout.shows(module: BarModule) = module !in style.bar.hidden && when (module) {
    BarModule.Add -> order.size < HyprWindow.entries.size || hidden.isNotEmpty()
    BarModule.Windows -> order.any { it !in hidden }
    else -> true
}

internal fun HyprLayout.hasWindowBar() = barVisible && style.bar.order.any(::shows)

internal fun HyprLayout.visibleBarModules() = if (barVisible) style.bar.order.filter(::shows) else emptyList()

@Composable
internal fun WindowBar(
    runtime: Runtime,
    state: LauncherState,
    scene: HyprLayout,
    open: (WindowPanel) -> Unit,
    save: (HyprLayout) -> Unit,
) {
    val ink = LocalWindowInk.current
    val bar = scene.style.bar
    val shape = if (bar.floating) RoundedCornerShape(scene.style.radius.coerceAtMost(18).dp) else RectangleShape
    val visible = remember(scene.order, scene.hidden) { scene.visible }
    val modules = remember(scene.order, scene.hidden, bar) { scene.visibleBarModules() }
    val pages = if (BarModule.Workspaces in modules) runtime.widgets.pages else emptyList()
    val scale = LocalDensity.current.fontScale
    val menu = stringResource(R.string.window_bar_menu)
    val more = { open(WindowPanel.Menu) }
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(bar.height.dp).clip(shape).background(ink.surface.copy(alpha = bar.opacity / 100f))
            .testTag("window_bar").ownsWindowGesture(state) {}.padding(horizontal = 4.dp),
    ) {
        val spacing = bar.spacing.dp
        val tools = modules.sumOf { if (it == BarModule.Windows) visible.size else if (it == BarModule.Workspaces) 0 else 1 }
        val spare = maxWidth - spacing * (modules.size - 1) - 40.dp * tools
        val digits = pages.size.toString().length
        val cell = when (bar.workspaces) {
            WorkspaceMode.Dots -> 28.dp
            WorkspaceMode.Numbers -> maxOf(34f, 9f * digits * scale + 12f).dp
            WorkspaceMode.Current -> ((digits * 2 + 3) * 9f * scale + 12f).dp
        }
        val slots = when {
            pages.isEmpty() -> 0
            bar.workspaces == WorkspaceMode.Current -> 1
            else -> (spare / cell).toInt().coerceIn(1, pages.size)
        }
        val extra = spare - cell * slots
        val overflow = if (extra < 0.dp) Modifier.horizontalScroll(rememberScrollState()) else Modifier
        Row(
            Modifier.fillMaxSize().then(overflow),
            horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (module in modules) key(module) {
                when (module) {
                    BarModule.Menu -> {
                        val width = 40.dp + extra.coerceAtLeast(0.dp)
                        val plainMenu: @Composable () -> Unit = {
                            val title = width >= (42f + scale * 70f).dp
                            Row(
                                Modifier.width(width).fillMaxHeight().testTag("window_bar_menu")
                                    .semantics { contentDescription = menu }.combinedClickable(role = Role.Button, onClick = more)
                                    .padding(horizontal = if (title) 9.dp else 0.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, if (title) Alignment.Start else Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                WindowGlyph(WindowIcon.Grid, ink.accent, Modifier.size(19.dp))
                                if (title) BasicText(
                                    stringResource(R.string.hyprland_title),
                                    style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 14.sp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (extra < 94.dp || scene.id != runtime.widgets.hyprLayout(state.currentPage)?.id) plainMenu()
                        else EtaTaskSlot(empty = plainMenu) {
                            Row(Modifier.width(width).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(40.dp).testTag("window_bar_menu").semantics { contentDescription = menu }
                                    .combinedClickable(role = Role.Button, onClick = more), contentAlignment = Alignment.Center) {
                                    WindowGlyph(WindowIcon.Grid, ink.accent, Modifier.size(19.dp))
                                }
                                EtaTaskCapsule(Modifier.etaHiddenInCaptures())
                            }
                        }
                    }
                    BarModule.Workspaces -> if (slots > 0) {
                        val desks = runtime.widgets.layout.desks()
                        val index = remember(desks, pages, scene.id) {
                            pages.indexOfFirst { desks[it]?.id == scene.id }.coerceAtLeast(0)
                        }
                        WorkspaceTabs(pages, index, slots, cell, bar.workspaces, more) { page ->
                            if (!state.homeMoving() && !state.homeCovered && !state.homeMenuOpen && state.pulled == null) {
                                runtime.windowSessions.blur(scene)
                                state.requestedPage = page
                            }
                        }
                    }
                    BarModule.Windows -> Row {
                        for (kind in visible) key(kind) {
                            val linux = runtime.wm.tile?.takeIf { it.pageId == scene.id && it.kind == kind }
                            val app = runtime.androidWindows.tile(scene.id, kind)
                            val spec = scene.spec(kind)
                            val label = app?.label ?: linux?.let { runtime.linuxTitle(it) }
                                ?: hyprOwlTitle(runtime, spec) ?: stringResource(spec.content.title)
                            val chosen = kind == scene.focus && state.windowWallpaperId != scene.id
                            Box(
                                Modifier.width(40.dp).fillMaxHeight().testTag("window_tab_$kind")
                                    .semantics { contentDescription = label; selected = chosen }
                                    .combinedClickable(role = Role.Tab, onLongClickLabel = menu, onLongClick = {
                                        if (!chosen) { state.windowWallpaperId = null; save(scene.show(kind)) }
                                        more()
                                    }) { state.windowWallpaperId = null; save(scene.show(kind)) },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (chosen) Spacer(Modifier.size(35.dp, (bar.height - 6).coerceAtMost(32).dp)
                                    .background(ink.accent.copy(alpha = .14f), RoundedCornerShape(9.dp)))
                                val logo = when {
                                    app != null -> runtime.androidApps.icons[androidAppKey(app.component, null)]
                                    linux == null && spec.content == TileContent.OwlApp ->
                                        runtime.widgets.appInstance(spec.value)?.let { runtime.owlIcon(it.first, mono = false) }
                                    else -> null
                                }
                                if (logo != null) {
                                    Image(logo, null, Modifier.size(20.dp), alpha = if (chosen) 1f else .78f)
                                } else {
                                    val icon = when {
                                        app != null -> WindowIcon.Phone
                                        linux != null -> WindowIcon.Grid
                                        else -> scene.spec(kind).content.icon
                                    }
                                    WindowGlyph(icon, if (chosen) ink.accent else ink.muted)
                                }
                            }
                        }
                    }
                    BarModule.Add, BarModule.Settings -> {
                        val add = module == BarModule.Add
                        val label = stringResource(if (add) R.string.window_add else R.string.hypr_appearance)
                        Box(
                            Modifier.width(40.dp).fillMaxHeight().testTag(if (add) "window_add" else "window_style")
                                .semantics { contentDescription = label }
                                .combinedClickable(role = Role.Button, onLongClickLabel = menu, onLongClick = more) {
                                    open(if (add) WindowPanel.Add else WindowPanel.Style)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!add && modules.first() != module) {
                                Spacer(Modifier.align(Alignment.CenterStart).size(1.dp, 18.dp).background(ink.line))
                            }
                            WindowGlyph(if (add) WindowIcon.Add else WindowIcon.Settings, ink.muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkspaceTabs(
    pages: List<Int>,
    index: Int,
    slots: Int,
    cell: Dp,
    mode: WorkspaceMode,
    menu: () -> Unit,
    activate: (Int) -> Unit,
) {
    val ink = LocalWindowInk.current
    val label = stringResource(R.string.pages_title)
    val more = stringResource(R.string.window_bar_menu)
    val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = ink.accent)
    LeftToRight {
        val modifier = Modifier.width(cell * slots).fillMaxHeight().testTag("window_workspaces")
        if (mode == WorkspaceMode.Current) {
            val count = "${index + 1} / ${pages.size}"
            Box(
                modifier.semantics { contentDescription = "$label $count" }
                    .combinedClickable(role = Role.Button, onClickLabel = more, onClick = menu),
                contentAlignment = Alignment.Center,
            ) { BasicText(count, style = style, maxLines = 1) }
        } else key(index, slots, mode) {
            val start = (index - slots / 2).coerceIn(0, pages.size - slots)
            LazyRow(modifier, state = rememberLazyListState(initialFirstVisibleItemIndex = start)) {
                items(pages.size, key = { pages[it] }) { i ->
                    val active = i == index
                    val page = pages[i]
                    Box(
                        Modifier.width(cell).fillMaxHeight().testTag("window_workspace_$page")
                            .semantics { contentDescription = "$label ${i + 1}"; selected = active }
                            .combinedClickable(role = Role.Tab, onLongClickLabel = more, onLongClick = menu) {
                                if (!active) activate(page)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (mode == WorkspaceMode.Dots) {
                            Spacer(Modifier.size(if (active) 15.dp else 5.dp, 5.dp)
                                .background(if (active) ink.accent else ink.muted, RoundedCornerShape(3.dp)))
                        } else {
                            if (active) Spacer(Modifier.fillMaxSize().padding(3.dp)
                                .background(ink.accent.copy(alpha = .14f), RoundedCornerShape(7.dp)))
                            BasicText((i + 1).toString(), style = if (active) style else style.copy(color = ink.muted), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
