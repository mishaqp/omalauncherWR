package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FACE_PAGE
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.runtime.WidgetInstance

internal data class GridArea(
    val width: Int,
    val height: Int,
    val per: Int,
    val turned: Boolean,
    val side: HomeSide?,
    val outer: Int,
    val gap: Int,
    val gapX: Int?,
    val gapY: Int?,
    val minCell: Int,
) {
    private val pageWidth = width / per

    fun padding(clear: GridPad): GridPad {
        val xLimit = (pageWidth - clear.left - clear.right).coerceAtLeast(0) / 4
        val yLimit = (height - clear.top - clear.bottom).coerceAtLeast(0) / 4
        return GridPad(
            left = clear.left + minOf(xLimit, if (side == HomeSide.Left) gap else outer),
            top = clear.top + minOf(yLimit, outer),
            right = clear.right + minOf(xLimit, if (side == HomeSide.Right) gap else outer),
            bottom = clear.bottom + minOf(yLimit, if (side == null) gap else outer),
        )
    }

    fun grids(
        inputs: Map<Int, PageGridInput>,
        faces: Set<Int>,
        portraitRows: (Int, Int) -> Int?,
    ): PageGrids {
        val grids = inputs.mapValues { (page, input) ->
            val portrait = if (turned && input.rows == 0) portraitRows(page, input.columns) else null
            Grid(pageWidth, height, gap, padding(input.clear), input.columns, turned, portrait,
                input.used, per, input.rows, minCell, input.rowMinimums, gapX, gapY, input.columnMinimums)
        }
        val base = grids.getValue(FACE_PAGE)
        val wide = if (per == 1) base else Grid(width, height, gap, base.pad, base.cols, turned,
            requestedRows = base.rows, minCell = minCell, requestedGapX = gapX, requestedGapY = gapY)
        return PageGrids(grids, wide, faces)
    }

    fun bounds(grid: Grid, portraitRows: Int?) = GridBounds(
        grid.width - grid.pad.left - grid.pad.right, grid.height - grid.pad.top - grid.pad.bottom,
        gap, minCell, turned, portraitRows, gapX, gapY, gapX?.let { grid.gapX }, gapY?.let { grid.gapY },
    )
}

internal data class PageViewport(val area: GridArea, val system: GridPad, val metrics: HomeBarMetrics) {
    fun bounds(bars: HomeBars<WidgetInstance>, measured: Int, portraitRows: Int?): GridBounds {
        val pad = area.padding(metrics.keepClear(system, bars, area.side, measured))
        return GridBounds(
            area.width / area.per - pad.left - pad.right, area.height - pad.top - pad.bottom,
            area.gap, area.minCell, area.turned, portraitRows, area.gapX, area.gapY,
        )
    }
}

internal class PageGrids(
    val grids: Map<Int, Grid>,
    private val wide: Grid,
    private val faces: Set<Int>,
) {
    val widgets = grids.mapValues { it.value.widgetGrid }

    operator fun get(page: Int) = if (page in faces) wide else grids[page] ?: grids.getValue(FACE_PAGE)

    fun side(shown: List<Int>, position: Offset) = get(shown.first()).side(position)
}

internal data class PageGridInput(
    val columns: Int,
    val rows: Int,
    val clear: GridPad,
    val used: Int,
    val rowMinimums: List<Pair<Int, Int>>,
    val columnMinimums: List<Pair<Int, Int>>,
)

internal fun GridArea.pageGridInputs(
    slots: List<List<Int>>,
    faces: Set<Int>,
    screen: Screen,
    style: Style,
    columns: Int,
    keepClear: (Int) -> GridPad,
    itemsOn: (Int) -> List<HomeItem>,
    cellOf: (String) -> Cell?,
    dimensions: Map<String, WidgetDimensions>,
): Map<Int, PageGridInput> {
    val rows = if (screen.ownColumns) 0 else style[Style.ROWS]
    val defaultClear = keepClear(FACE_PAGE)
    fun input(items: List<HomeItem>, cols: Int, count: Int, clear: GridPad, custom: Boolean): PageGridInput {
        var used = 0
        var width = cols
        val rowMinimums = mutableListOf<Pair<Int, Int>>()
        val columnMinimums = mutableListOf<Pair<Int, Int>>()
        for (item in items) {
            val cell = cellOf(item.key)
            used = maxOf(used, occupiedRows(item, cell))
            if (cell == null || item.isFace) continue
            if (custom) width = maxOf(width, if (item.resizable) cell.right else cell.x + 1)
            if (item !is AndroidWidgetItem) continue
            val info = dimensions[item.key] ?: continue
            if (count != 0 || (if (turned) gapX else gapY) != null) rowMinimums += cell.h to info.minimumRowPixels(turned)
            if ((if (turned) gapY else gapX) != null) columnMinimums += cell.w to info.minimumRowPixels(!turned)
        }
        return PageGridInput(width, count, clear, used, rowMinimums, columnMinimums)
    }
    val shared = mutableListOf<HomeItem>()
    val inputs = mutableMapOf<Int, PageGridInput>()
    for (slot in slots) {
        val clear = keepClear(slot.first())
        for (page in slot) {
            val design = style.pageDesign(page, screen)
            val items = itemsOn(page)
            if (page > FACE_PAGE && page !in faces && (design.columns != null || design.rows != null || clear != defaultClear)) {
                inputs[page] = input(items, design.columns ?: columns, design.rows ?: rows, clear, true)
            } else {
                shared += items
            }
        }
    }
    inputs[FACE_PAGE] = input(shared, columns, rows, defaultClear, false)
    return inputs
}

internal fun Grid.transferredCell(item: HomeItem, cell: Cell, info: WidgetDimensions?): Cell? {
    if (item.isFace) return Cell(0, 0, cols, rows)
    if (!item.resizable) return cell.copy(w = 1, h = 1)
    if (info != null) return widgetGrid.fit(info)?.resize(cell, cell)
    if (item is AndroidWidgetItem && (cell.w > cols || cell.h > rows)) return null
    val (minW, minH) = item.minSize
    if (minW > cols || minH > rows) return null
    return cell.copy(w = cell.w.coerceIn(minW, cols), h = cell.h.coerceIn(minH, rows))
}

internal fun Grid.dragCell(
    item: HomeItem,
    cell: Cell,
    source: Grid,
    info: WidgetDimensions?,
    at: Offset,
    hold: Offset,
): Cell? {
    val changing = source.widgetGrid != widgetGrid
    val target = if (changing) transferredCell(item, cell, info) ?: return null else cell
    val grab = if (changing) {
        val before = source.rect(item, cell)
        val after = rect(item, target)
        Offset(hold.x * after.width / before.width.coerceAtLeast(1), hold.y * after.height / before.height.coerceAtLeast(1))
    } else hold
    val x = colLine(at - grab).coerceIn(0, (cols - target.w).coerceAtLeast(0))
    val y = rowLine(at - grab).coerceIn(0, (rows - target.h).coerceAtLeast(0))
    return target.copy(x = x, y = y)
}
