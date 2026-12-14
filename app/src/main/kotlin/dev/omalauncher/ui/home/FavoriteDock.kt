package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.DockAppearance
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.PanelTitle
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.widgets.render.Backdrop
import dev.omalauncher.widgets.render.LocalBackdrop
import dev.omalauncher.widgets.render.LocalLongPressClaim

internal val DockHeight = STUDIO_SLOT.dp

@Composable
internal fun FavoriteDock(
    runtime: Runtime,
    state: LauncherState,
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
    interactive: Boolean = true,
) {
    val items = runtime.dockRecord?.current?.items.orEmpty()
    if (items.isEmpty()) return
    val style = LauncherStyle.style
    val page = state.currentPage
    val appearance = remember(style, page) { DockAppearance.from(style, page) }
    DockStrip(runtime, items, appearance, state.takeIf { interactive }, modifier, vertical)
}

@Composable
internal fun FavoriteDockPreview(runtime: Runtime, appearance: DockAppearance) {
    val items = runtime.dockRecord?.current?.items.orEmpty()
    val shown = items.ifEmpty {
        val samples by remember(runtime) {
            derivedStateOf { familiarApps(runtime, 5).map { DockItem("", listOf(it.key)) } }
        }
        samples
    }
    val backdrop = LocalBackdrop.current ?: remember(runtime) { Backdrop({ runtime.themes.background }, { .5f }) }
    if (shown.isNotEmpty()) CompositionLocalProvider(LocalBackdrop provides backdrop) {
        DockStrip(runtime, shown, appearance, null, Modifier, vertical = false)
    }
}

@Composable
private fun DockStrip(
    runtime: Runtime,
    items: List<DockItem>,
    appearance: DockAppearance,
    state: LauncherState?,
    modifier: Modifier,
    vertical: Boolean,
) {
    val towardHome = when {
        !vertical -> Key.DirectionUp
        homeSide() == HomeSide.Left -> Key.DirectionRight
        else -> Key.DirectionLeft
    }
    val bounds = if (vertical) modifier.width(DockHeight).fillMaxHeight()
        else modifier.height(DockHeight).padding(horizontal = EdgeGap).fillMaxWidth()
    val alignment = when (appearance.align) {
        "start" -> if (vertical) Alignment.TopCenter else Alignment.CenterStart
        "end" -> if (vertical) Alignment.BottomCenter else Alignment.CenterEnd
        else -> Alignment.Center
    }
    BoxWithConstraints(bounds, contentAlignment = alignment) {
        val length = if (vertical) constraints.maxHeight else constraints.maxWidth
        val density = LocalDensity.current
        val count = items.size
        val iconScale = LauncherStyle.style[Style.DOCK_ICONS.scale]
        val geometry = remember(length, density, count, appearance, iconScale) {
            dockGeometry(length, density, count, appearance, iconScale)
        }
        val inset = with(density) { geometry.inset.toDp() }
        val strip = Modifier.dockDecoration(appearance)
            .onKeyEvent { event ->
                state != null && event.type == KeyEventType.KeyDown && event.key == towardHome && state.focusHome()
            }
            .then(if (vertical) Modifier.padding(vertical = inset) else Modifier.padding(horizontal = inset))
            .then(
                when {
                    !geometry.scroll -> Modifier
                    vertical -> Modifier.verticalScroll(rememberScrollState())
                    else -> Modifier.horizontalScroll(rememberScrollState())
                },
            )
        val content = @Composable {
            for ((index, item) in items.withIndex()) key(item.keys.first()) {
                if (index > 0) {
                    val gap = with(density) { geometry.gaps[index - 1].toDp() }
                    if (gap > 0.dp) Spacer(if (vertical) Modifier.height(gap) else Modifier.width(gap))
                }
                val span = with(density) { geometry.slots[index].toDp() }
                val width = if (vertical) DockHeight else span
                val height = if (vertical) span else DockHeight
                DockSlot(runtime, state, item, index, width, height, appearance, index == geometry.highlight)
            }
        }
        if (vertical) Column(strip) { content() } else Row(strip) { content() }
    }
}

@Composable
private fun DockSlot(
    runtime: Runtime, state: LauncherState?, item: DockItem, index: Int, width: Dp, height: Dp,
    appearance: DockAppearance, highlight: Boolean,
) {
    val preview = dockPreview(runtime, item, appearance.dots)
    val first = preview.icons.firstOrNull()
    val quick = if (item.folder) preview.quick else null
    val label = if (item.folder) stringResource(R.string.home_folder_named, item.title) else first?.spoken ?: stringResource(R.string.studio_missing)
    val slot = Modifier.size(width, height)
    val target = if (state == null) slot.clearAndSetSemantics {} else slot.dockAction(runtime, state, label, preview.dot, quick) {
        when {
            item.folder -> state.dockFolder = index
            first != null -> first.open(runtime)
            else -> state.editingDock = true
        }
    }
    key(quick?.key) {
        val title = if (item.folder) item.title else first?.label ?: label
        val trim = if (appearance.preset == "classic") 0.dp else appearance.border.dp * 2
        PinContent(Style.DOCK_ICONS, title, dockIconDp(appearance, index, highlight), width - trim, height - trim, target) { size ->
            if (highlight) {
                Box(Modifier.size(size).dockRing(appearance), contentAlignment = Alignment.Center) {
                    DockArtwork(runtime, item, preview, size * .82f, appearance.dots)
                }
            } else DockArtwork(runtime, item, preview, size, appearance.dots)
        }
    }
}

@Composable
private fun DockArtwork(runtime: Runtime, item: DockItem, preview: DockPreview<AppHit>, size: Dp, dots: Boolean) {
    if (!item.folder) {
        DockIcon(runtime, preview.icons.firstOrNull(), size, dots)
        return
    }
    val mini = size * .38f
    val gap = size * .06f
    Column(
        Modifier.size(size).notificationDot(preview.dot).frame(1.dp, Palette.border, Palette.surface, radius = 12.dp)
            .clearAndSetSemantics {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
    ) {
        repeat(2) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                repeat(2) { column ->
                    val at = row * 2 + column
                    Box(Modifier.size(mini), contentAlignment = Alignment.Center) {
                        if (at < preview.icons.size) DockIcon(runtime, preview.icons[at], mini, dots)
                    }
                }
            }
        }
    }
}

@Composable
private fun dockPreview(runtime: Runtime, item: DockItem, dots: Boolean, quickOnly: Boolean = false): DockPreview<AppHit> {
    val preview = DockPreview<AppHit>(showDots = dots && !quickOnly)
    for (id in item.keys) {
        val app = studioApp(runtime, id)
        val paused = preview.quick == null && app?.paused(runtime) == true
        val hasDot = preview.needsDot && app?.hasDot == true
        preview.add(app, paused, hasDot)
        if (preview.complete || quickOnly && preview.quick != null) break
    }
    return preview
}

@Composable
internal fun DockQuickHint(runtime: Runtime, folder: DockItem, dots: Boolean = true) {
    val app = dockPreview(runtime, folder, dots, quickOnly = true).quick ?: return
    Row(
        Modifier.fillMaxWidth().padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        StudioAppIcon(runtime, app, 28.dp, LauncherStyle.monochromeIcons, showDot = dots)
        BasicText(stringResource(R.string.dock_quick_hint, app.spoken), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}

@Composable
private fun DockIcon(runtime: Runtime, app: AppHit?, size: Dp, dots: Boolean) {
    if (app != null) StudioAppIcon(runtime, app, size, LauncherStyle.monochromeIcons, options = Style.DOCK_ICONS, showDot = dots)
    else Image(Icons.Refresh, null, Modifier.size(size * .7f), colorFilter = ColorFilter.tint(Palette.muted))
}

@Composable
private fun Modifier.dockAction(
    runtime: Runtime, state: LauncherState, name: String, dot: Boolean, quick: AppHit? = null, open: () -> Unit,
): Modifier {
    val claim = LocalLongPressClaim.current
    val label = if (dot) stringResource(R.string.home_app_has_notifications, name) else name
    return clip(LauncherStyle.shape(12.dp))
        .semantics { contentDescription = label }
        .combinedClickable(
            enabled = !runtime.terminals.locked,
            role = Role.Button,
            onLongClickLabel = if (quick == null) stringResource(R.string.dock_edit)
                else stringResource(R.string.dock_quick_launch, quick.spoken),
            onLongClick = {
                claim?.claim()
                if (quick != null && !quick.paused(runtime)) {
                    quick.open(runtime)
                } else {
                    state.dockFolder = null
                    state.editingDock = true
                }
            },
            onClick = open,
        )
}

@Composable
internal fun DockFolder(runtime: Runtime, state: LauncherState, index: Int) {
    val folder = runtime.dockRecord?.current?.items?.getOrNull(index)?.takeIf { it.folder }
    val dismiss = { if (state.dockFolder == index) state.dockFolder = null }
    if (folder == null) {
        LaunchedEffect(index) { dismiss() }
        return
    }
    BackHandler(onBack = dismiss)
    DialogFrame(dismiss) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { PanelTitle(folder.title) }
            Image(
                Icons.Gear, stringResource(R.string.dock_edit),
                Modifier.size(48.dp).clickable(role = Role.Button) {
                    dismiss()
                    state.editingDock = true
                }.padding(13.dp),
                colorFilter = ColorFilter.tint(Palette.accent),
            )
            Image(
                Icons.Close, stringResource(R.string.link_close),
                Modifier.size(48.dp).clickable(role = Role.Button, onClick = dismiss).padding(13.dp),
                colorFilter = ColorFilter.tint(Palette.foreground),
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = 432.dp)) {
            val columns = (maxWidth / 80.dp).toInt().coerceIn(1, 4)
            val options = Style.DOCK_ICONS
            val showLabel = LauncherStyle.style[options.labels] != "off"
            val dots = DockAppearance.from(LauncherStyle.style, state.currentPage).dots
            val icon = minOf(maxWidth / columns - 8.dp, 42.dp * (LauncherStyle.style[options.scale] / 100f)).coerceAtLeast(0.dp)
            val rowHeight = maxOf(48.dp, icon + if (showLabel) 44.dp else 24.dp)
            val rows = ((maxHeight - 78.dp) / rowHeight).toInt().coerceIn(1, 4)
            val pages = folder.keys.chunked(columns * rows)
            val pager = rememberPagerState { pages.size }
            val space = if (pages.size > 1) Modifier.padding(bottom = 22.dp).fillMaxHeight() else Modifier
            HorizontalPager(pager, Modifier.fillMaxWidth().then(space), verticalAlignment = Alignment.Top) { page ->
                val pageKeys = pages[page]
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(pageKeys, key = { it }) { id ->
                        val app = studioApp(runtime, id)
                        val label = app?.spoken ?: stringResource(R.string.studio_missing)
                        Column(
                            Modifier.dockAction(runtime, state, label, dots && app?.hasDot == true) {
                                dismiss()
                                if (app != null) app.open(runtime) else state.editingDock = true
                            }.heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            DockIcon(runtime, app, icon, dots)
                            if (showLabel) BasicText(
                                app?.label ?: label, Modifier.clearAndSetSemantics {},
                                style = Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) { DockQuickHint(runtime, folder, dots) }
                }
            }
            if (pages.size > 1) FolderDots(pager, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(22.dp))
        }
    }
}
