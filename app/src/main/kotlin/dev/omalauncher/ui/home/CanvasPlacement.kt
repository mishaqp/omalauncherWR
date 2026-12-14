package dev.omalauncher.ui.home

import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.GridLimit
import dev.omalauncher.widgets.Tile
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.gridIdentity
import kotlin.math.abs

internal class CanvasPlacement(
    val page: TilePage,
    val columns: Int,
    val rows: Int,
    limits: Map<Tile, GridLimit>,
) {
    val keys = page.tiles.map { it.gridIdentity() }
    private val spans = keys.map { limits[it] }
    val valid = columns > 0 && rows > 0 && page.tiles.indices.all { i ->
        val cell = page.tiles[i].cell ?: return@all false
        fits(i, cell)
    }

    fun fits(index: Int, cell: Cell): Boolean {
        if (cell.w !in 1..columns || cell.h !in 1..rows || cell.x !in 0..columns - cell.w || cell.y !in 0..rows - cell.h) return false
        val tile = page.tiles[index]
        val old = tile.cell ?: return false
        val limit = spans[index]
        when {
            tile is AppTile || tile is FolderTile -> if (cell.w != 1 || cell.h != 1) return false
            limit == null -> if (cell.w != old.w || cell.h != old.h) return false
            cell.w !in limit.minimum.first..limit.maximum.first || cell.h !in limit.minimum.second..limit.maximum.second -> return false
        }
        for ((i, other) in page.tiles.withIndex()) {
            if (i != index && cell.overlaps(other.cell ?: return false)) return false
        }
        return true
    }

    fun edit(index: Int, cell: Cell): TilePage? {
        val tile = page.tiles[index]
        if (!valid || tile.cell == cell || !fits(index, cell)) return null
        val moved = when (tile) {
            is AppTile -> tile.copy(cell = cell)
            is FolderTile -> tile.copy(cell = cell)
            is AndroidWidgetTile -> tile.copy(cell = cell)
            is WidgetTile -> tile.copy(cell = cell)
        }
        return TilePage(page.tiles.toMutableList().apply { set(index, moved) })
    }

    class Choices(val columns: List<Cell>, val rows: List<Cell>, val widths: List<Cell>, val heights: List<Cell>)

    fun choices(index: Int): Choices {
        val from = checkNotNull(page.tiles[index].cell)
        val positions = buildList {
            for (x in 0..columns - from.w) for (y in 0..rows - from.h) {
                val target = from.copy(x = x, y = y)
                if (fits(index, target)) add(target)
            }
        }
        return Choices(
            positions.groupBy { it.x }.values.map { group -> group.minBy { abs(it.y - from.y) } },
            positions.groupBy { it.y }.values.map { group -> group.minBy { abs(it.x - from.x) } }.sortedBy { it.y },
            (1..columns - from.x).map { from.copy(w = it) }.filter { fits(index, it) },
            (1..rows - from.y).map { from.copy(h = it) }.filter { fits(index, it) },
        )
    }
}
