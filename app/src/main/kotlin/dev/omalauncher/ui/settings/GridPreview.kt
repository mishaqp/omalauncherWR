package dev.omalauncher.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.MonoLtr
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.home.Grid
import dev.omalauncher.ui.home.GridBounds
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Tile
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.gridIdentity

private const val ROWS_PER_VIEW = 20

private data class GridPage(val number: Int, val tiles: List<Tile>)

private fun HomeLayout.numberedGrids(ids: List<Int>): List<GridPage> {
    val numbers = if (ids.size == pages.size) ids else HomeFile.numbers(pages)
    return pages.mapIndexedNotNull { index, page ->
        if (page is TilePage) GridPage(numbers[index], page.tiles) else null
    }
}

private data class GridSpot(val page: Int, val cell: Cell) {
    fun summary(withPage: Boolean) = (if (withPage) "#$page " else "") +
        "(${cell.x}, ${cell.y}) · ${cell.w}×${cell.h}"
}

private class GridItem(val tile: Tile, val target: GridSpot, val old: GridSpot?) {
    val resized = old != null && (old.cell.w != target.cell.w || old.cell.h != target.cell.h)
    val changed = old != target
    val widget = tile is WidgetTile || tile is AndroidWidgetTile
    val detail = if (old == null || !changed) target.summary(false) else {
        val pages = old.page != target.page
        old.summary(pages) + " → " + target.summary(pages)
    }
}

@Composable
internal fun GridPreview(
    before: HomeLayout, after: HomeLayout, rows: Int, label: (Tile) -> String,
    beforeIds: List<Int> = HomeFile.numbers(before.pages),
    afterIds: List<Int> = HomeFile.numbers(after.pages),
    bounds: GridBounds? = null,
    local: Set<Int> = emptySet(),
) {
    val pages = remember(after, afterIds, local) { after.numberedGrids(afterIds).filterNot { it.number in local } }
    if (pages.isEmpty() || rows < 1 || after.columns < 1) return
    val grid = remember(bounds, after.columns, rows) {
        bounds?.takeIf { it.gapX != null || it.gapY != null }?.grid(after.columns, rows, 0)
    }
    val previous = remember(before, beforeIds) {
        buildMap {
            for (page in before.numberedGrids(beforeIds)) {
                for (tile in page.tiles) tile.cell?.let { put(tile.gridIdentity(), GridSpot(page.number, it)) }
            }
        }
    }
    var pageIndex by rememberSaveable { mutableIntStateOf(0) }
    val page = pageIndex.coerceIn(pages.indices)
    var section by rememberSaveable(page) { mutableIntStateOf(0) }
    val part = section.coerceIn(0, (rows - 1) / ROWS_PER_VIEW)
    val start = part * ROWS_PER_VIEW
    val count = minOf(rows - start, ROWS_PER_VIEW)
    val visible = remember(previous, pages, page, start, count) {
        pages[page].tiles.mapNotNull { tile ->
            val cell = tile.cell ?: return@mapNotNull null
            if (cell.bottom <= start || cell.y >= start + count) return@mapNotNull null
            GridItem(tile, GridSpot(pages[page].number, cell), previous[tile.gridIdentity()])
        }
    }
    var choice by remember(visible) {
        val widget = visible.indexOfFirst { it.changed && it.widget }
        mutableIntStateOf(if (widget >= 0) widget else visible.indexOfFirst { it.changed || it.widget }.coerceAtLeast(0))
    }
    LeftToRight {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (pages.size > 1) {
                PreviewPager(
                    stringResource(R.string.pages_title), page, pages.lastIndex,
                    value = { "#${pages[it].number} (${it + 1}/${pages.size})" },
                ) { pageIndex = it }
            } else if (pages.single().number != 1) {
                BasicText("${stringResource(R.string.pages_title)}   #${pages.single().number}", style = Mono)
            }
            if (rows > ROWS_PER_VIEW) {
                PreviewPager(
                    stringResource(R.string.grid_rows), part, (rows - 1) / ROWS_PER_VIEW, vertical = true,
                    value = { "${it * ROWS_PER_VIEW + 1}–${minOf((it + 1) * ROWS_PER_VIEW, rows)} / $rows" },
                ) { section = it }
            }
            PreviewCells(visible, after.columns, count, start, choice, grid, label) { choice = it }
            val item = visible.getOrNull(choice)
            if (item != null) {
                BasicText(label(item.tile), style = Mono.copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis)
                BasicText(item.detail, style = MonoLtr.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center))
            }
        }
    }
}

@Composable
private fun PreviewPager(
    title: String, index: Int, last: Int, vertical: Boolean = false, value: (Int) -> String, go: (Int) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        for (next in listOf(false, true)) {
            val target = index + if (next) 1 else -1
            val enabled = target in 0..last
            val end = if (next) last else 0
            val direction = if (vertical) {
                if (next) R.string.editor_key_down else R.string.editor_key_up
            } else if (next) R.string.editor_key_right else R.string.editor_key_left
            Image(
                Icons.Chevron, "$title · ${stringResource(direction)}",
                Modifier.size(48.dp).combinedClickable(
                    enabled = enabled,
                    role = Role.Button,
                    onLongClickLabel = "$title · ${value(end)}",
                    onLongClick = { go(end) },
                    onClick = { go(target) },
                ).padding(14.dp).rotate((if (next) 90f else -90f) + if (vertical) 90f else 0f),
                colorFilter = ColorFilter.tint(if (enabled) Palette.foreground else Palette.muted),
            )
            if (!next) BasicText("$title   ${value(index)}", Modifier.weight(1f), style = Mono.copy(textAlign = TextAlign.Center))
        }
    }
}

@Composable
private fun PreviewCells(
    items: List<GridItem>, columns: Int, rows: Int, start: Int, choice: Int, grid: Grid?, label: (Tile) -> String, choose: (Int) -> Unit,
) {
    BoxWithConstraints(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
        val density = LocalDensity.current
        val window = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
        val line = with(density) { TextSize.Small.toDp() * 1.3f }
        val stepX = maxWidth / columns
        val stepY = minOf(stepX, 36.dp, window * .42f / rows).coerceAtLeast(14.dp)
        val insetX = if (grid == null) 1.dp else stepX * (if (grid.turned) grid.gapY / grid.cellH else grid.gapX / grid.cellW) / 2
        val insetY = if (grid == null) 1.dp else stepY * (if (grid.turned) grid.gapX / grid.cellW else grid.gapY / grid.cellH) / 2
        val empty = Palette.foreground.copy(alpha = .12f)
        Box(
            Modifier.fillMaxWidth().height(stepY * rows).drawBehind {
                val w = size.width / columns
                val h = size.height / rows
                val dx = insetX.toPx()
                val dy = insetY.toPx()
                if (w > dx * 2 && h > dy * 2) {
                    for (y in 0 until rows) for (x in 0 until columns) {
                        drawRoundRect(empty, Offset(x * w + dx, y * h + dy), Size(w - dx * 2, h - dy * 2), CornerRadius(3.dp.toPx()))
                    }
                }
            },
        ) {
            items.forEachIndexed { index, item ->
                val cell = item.target.cell
                val y = maxOf(0, cell.y - start)
                val width = stepX * cell.w
                val height = stepY * (minOf(rows, cell.bottom - start) - y)
                val title = label(item.tile)
                val color = when {
                    item.resized -> Palette.green
                    item.changed -> Palette.accent
                    else -> Palette.foreground
                }
                val active = index == choice
                Box(
                    Modifier.offset(stepX * cell.x, stepY * y).size(width, height).padding(insetX, insetY)
                        .frame(if (active) 2.dp else 1.dp, color.copy(alpha = if (active || item.changed) 1f else .5f),
                            color.copy(alpha = if (active) .26f else .1f), radius = 5.dp)
                        .clickable(role = Role.Button) { choose(index) }
                        .semantics { selected = active; contentDescription = "$title · ${item.detail}" },
                    contentAlignment = Alignment.Center,
                ) {
                    if (height - insetY * 2 >= line + 2.dp && width - insetX * 2 >= line + 4.dp) {
                        BasicText(
                            title, Modifier.padding(horizontal = 3.dp).clearAndSetSemantics {},
                            style = Mono.copy(fontSize = TextSize.Small, textAlign = TextAlign.Center),
                            maxLines = if (height - insetY * 2 >= line * 2 + 2.dp) 2 else 1, overflow = TextOverflow.Ellipsis,
                        )
                    } else Box(Modifier.size(5.dp).background(color))
                }
            }
        }
    }
}
