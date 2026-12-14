package dev.omalauncher.ui.home

import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.theme.Style
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.GridLimit
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Tile
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.gridIdentity
import dev.omalauncher.widgets.gridTiles
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.project
import dev.omalauncher.widgets.reflowGrid

internal data class MeasuredGrid(
    val bounds: GridBounds,
    val columns: Int,
    val rows: Int,
    val shared: MeasuredGrid? = null,
    val viewport: PageViewport? = null,
)

internal data class GridBounds(
    val width: Int,
    val height: Int,
    val gap: Int,
    val minCell: Int,
    val turned: Boolean,
    val portraitRows: Int?,
    val gapX: Int? = null,
    val gapY: Int? = null,
    val liveGapX: Int? = null,
    val liveGapY: Int? = null,
) {
    fun liveGrid(columns: Int, rows: Int) =
        copy(gapX = liveGapX ?: gapX, gapY = liveGapY ?: gapY).grid(columns, rows, 0)

    fun grid(columns: Int, rows: Int, used: Int, minimums: List<Pair<Int, Int>> = emptyList()) = Grid(
        width, height, gap, GridPad(0, 0, 0, 0), columns, turned, portraitRows,
        used = used, requestedRows = rows, minCell = minCell, rowMinimums = minimums, requestedGapX = gapX, requestedGapY = gapY,
    )

    fun actualRows(layout: HomeLayout, rows: Int, dimensions: Map<String, WidgetDimensions>): Int {
        val tiles = layout.gridTiles()
        val minimums = tiles.filterIsInstance<AndroidWidgetTile>().mapNotNull { item ->
            val h = item.cell?.h ?: return@mapNotNull null
            dimensions[item.key]?.let { h to it.minimumRowPixels(turned) }
        }
        return grid(layout.columns, rows, tiles.usedRows(), minimums).rows
    }
}

private fun List<Tile>.usedRows() = maxOfOrNull { it.cell?.bottom ?: 0 } ?: 0

internal data class GridPlan(
    val after: GridSnapshot,
    val heights: Map<Screen, Int>,
    val moved: Int,
    val resized: Int,
    val addedPages: Int,
)

internal fun planGrid(
    before: GridSnapshot,
    columns: Int,
    rows: Int,
    bounds: Map<Screen, GridBounds>,
    owlMinimums: Map<String, Pair<Int, Int>>,
    dimensions: Map<String, WidgetDimensions>,
): GridPlan? {
    if (columns !in Style.COLUMNS.range || (rows != 0 && rows !in Style.ROWS.range)) return null
    val heights = mutableMapOf<Screen, Int>()
    var moved = 0
    var resized = 0
    var added = 0
    val plan = before.screens.mapValues { (screen, original) ->
        if (screen.ownColumns) return@mapValues original
        val ids = before.pageIds.getValue(screen)
        val local = original.pages.indices.filter { original.pages[it] is TilePage && before.design(ids[it], screen).columns != null }
        val source = original.copy(pages = original.pages.mapIndexed { i, page ->
            if (i in local) TilePage(emptyList()) else page
        })
        val area = bounds[screen] ?: return null
        if (area.width < 1 || area.height < 1) return null
        val tiles = source.gridTiles()
        var grid = area.grid(columns, rows, if (rows == 0) tiles.usedRows() else 0)
        var result: HomeLayout
        while (true) {
            val limits = grid.limits(tiles, owlMinimums, dimensions) ?: return null
            result = reflowGrid(source, columns, grid.rows, limits) ?: return null
            val actual = area.actualRows(result, rows, dimensions)
            if (actual == grid.rows) break
            if (rows != 0 || actual >= grid.rows) return null
            grid = area.grid(columns, rows, actual)
        }
        heights[screen] = grid.rows
        val previous = mutableMapOf<Tile, Pair<Int, Cell?>>()
        source.pages.forEachIndexed { index, page ->
            if (page is TilePage) for (tile in page.tiles) previous[tile.gridIdentity()] = index to tile.cell
        }
        result.pages.forEachIndexed { index, page ->
            if (page is TilePage) for (tile in page.tiles) {
                val (pageIndex, old) = previous[tile.gridIdentity()] ?: return null
                val next = tile.cell ?: return null
                if (pageIndex != index || old?.x != next.x || old.y != next.y) moved++
                if (old != null && (old.w != next.w || old.h != next.h)) resized++
            }
        }
        added += result.pages.size - source.pages.size
        result.copy(pages = result.pages.mapIndexed { i, page -> if (i in local) original.pages[i] else page })
    }
    val after = before.project(plan, rows) ?: return null
    return GridPlan(after, heights, moved, resized, added)
}

internal fun Grid.limits(
    tiles: List<Tile>,
    owlMinimums: Map<String, Pair<Int, Int>>,
    dimensions: Map<String, WidgetDimensions>,
): Map<Tile, GridLimit>? {
    val limits = mutableMapOf<Tile, GridLimit>()
    for (tile in tiles) {
        val old = tile.cell?.let { it.w to it.h }
        limits[tile] = when (tile) {
            is WidgetTile -> {
                val min = owlMinimums[tile.file] ?: return null
                GridLimit(min, old ?: min, cols to rows)
            }
            is AndroidWidgetTile -> {
                val info = dimensions[tile.key]
                if (info != null) widgetGrid.fit(info) ?: return null
                else old?.let { GridLimit(it, it, it) } ?: return null
            }
            else -> continue
        }
    }
    return limits
}
