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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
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
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.PanelTitle
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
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
    val towardHome = when {
        !vertical -> Key.DirectionUp
        homeSide() == HomeSide.Left -> Key.DirectionRight
        else -> Key.DirectionLeft
    }
    val bounds = if (vertical) modifier.width(DockHeight).fillMaxHeight()
        else modifier.height(DockHeight).padding(horizontal = EdgeGap).fillMaxWidth()
    BoxWithConstraints(bounds, contentAlignment = Alignment.Center) {
        val length = if (vertical) maxHeight else maxWidth
        val share = length / items.size
        val scroll = share < 48.dp
        val span = if (scroll) DockHeight else minOf(share, 72.dp)
        val icon = minOf(40.dp, span * .84f)
        val slot = if (vertical) Modifier.size(DockHeight, span) else Modifier.size(span, DockHeight)
        val strip = Modifier.tileFrame(false)
            .onKeyEvent { event ->
                interactive && event.type == KeyEventType.KeyDown && event.key == towardHome && state.focusHome()
            }
            .then(
                when {
                    !scroll -> Modifier
                    vertical -> Modifier.verticalScroll(rememberScrollState())
                    else -> Modifier.horizontalScroll(rememberScrollState())
                },
            )
        val content = @Composable {
            for ((index, item) in items.withIndex()) key(item.keys.first()) {
                DockSlot(runtime, state, item, index, icon, interactive, slot)
            }
        }
        if (vertical) Column(strip) { content() } else Row(strip) { content() }
    }
}

@Composable
private fun DockSlot(
    runtime: Runtime, state: LauncherState, item: DockItem, index: Int, size: Dp, interactive: Boolean, modifier: Modifier,
) {
    val preview = ArrayList<AppHit?>(4)
    var dot = false
    for (id in item.keys) {
        val app = studioApp(runtime, id)
        if (preview.size < 4) preview.add(app)
        if (app?.hasDot == true) dot = true
        if (dot && preview.size == 4) break
    }
    val first = preview.firstOrNull()
    val label = if (item.folder) stringResource(R.string.home_folder_named, item.title) else first?.spoken ?: stringResource(R.string.studio_missing)
    val target = if (!interactive) modifier.clearAndSetSemantics {} else modifier.dockAction(state, label, dot) {
        when {
            item.folder -> state.dockFolder = index
            first != null -> first.open(runtime)
            else -> state.editingDock = true
        }
    }
    Box(target, contentAlignment = Alignment.Center) {
        if (!item.folder) {
            DockIcon(runtime, first, size)
        } else {
            val mini = size * .38f
            val gap = size * .06f
            Column(
                Modifier.size(size).notificationDot(dot).frame(1.dp, Palette.border, Palette.surface, radius = 12.dp)
                    .clearAndSetSemantics {},
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
            ) {
                repeat(2) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        repeat(2) { column ->
                            val at = row * 2 + column
                            Box(Modifier.size(mini), contentAlignment = Alignment.Center) {
                                if (at < preview.size) DockIcon(runtime, preview[at], mini)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockIcon(runtime: Runtime, app: AppHit?, size: Dp) {
    if (app != null) StudioAppIcon(runtime, app, size, LauncherStyle.monochromeIcons)
    else Image(Icons.Refresh, null, Modifier.size(size * .7f), colorFilter = ColorFilter.tint(Palette.muted))
}

@Composable
private fun Modifier.dockAction(state: LauncherState, name: String, dot: Boolean, open: () -> Unit): Modifier {
    val claim = LocalLongPressClaim.current
    val label = if (dot) stringResource(R.string.home_app_has_notifications, name) else name
    return clip(LauncherStyle.shape(12.dp))
        .semantics { contentDescription = label }
        .combinedClickable(
            role = Role.Button,
            onLongClickLabel = stringResource(R.string.dock_edit),
            onLongClick = {
                claim?.claim()
                state.dockFolder = null
                state.editingDock = true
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
        LazyVerticalGrid(
            columns = GridCells.Adaptive(80.dp),
            modifier = Modifier.fillMaxWidth().heightIn(max = 432.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(folder.keys, key = { it }) { id ->
                val app = studioApp(runtime, id)
                val label = app?.spoken ?: stringResource(R.string.studio_missing)
                Column(
                    Modifier.dockAction(state, label, app?.hasDot == true) {
                        dismiss()
                        if (app != null) app.open(runtime) else state.editingDock = true
                    }.padding(horizontal = 4.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) { DockIcon(runtime, app, 42.dp) }
                    BasicText(
                        app?.label ?: label, Modifier.clearAndSetSemantics {},
                        style = Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
