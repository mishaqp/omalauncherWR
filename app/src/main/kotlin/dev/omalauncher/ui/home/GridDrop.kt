package dev.omalauncher.ui.home

import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.isFacePage

internal data class GridDrop(
    val cell: Cell,
    val partner: HomeItem? = null,
    val grouping: Boolean = false,
    val shifted: Map<String, Cell> = emptyMap(),
)

internal data class GridTarget(
    val page: Int,
    val cols: Int,
    val rows: Int,
    val cell: Cell,
    val others: List<Pair<HomeItem, Cell>>,
    val under: Pair<HomeItem, Cell>?,
) {
    private fun Cell.fits() = w in 1..cols && h in 1..rows && x in 0..cols - w && y in 0..rows - h

    fun plan(item: HomeItem): GridDrop? {
        if (item.isFace) return if (others.isEmpty()) GridDrop(cell) else null
        if (isFacePage(page) || !cell.fits() || others.any { it.first.isFace || !it.second.fits() }) return null
        if (under != null) {
            val (target, spot) = under
            if (item is Shortcut && (target is Shortcut || target is Folder)) return GridDrop(spot, target, grouping = true)
            if (item is Shortcut && item.folder != null) return null
            if (cell.w == spot.w && cell.h == spot.h) return GridDrop(spot, target)
            if (cell.w == 1 && cell.h == 1) return null
        }
        val hit = others.filter { it.second.overlaps(cell) }
        if (hit.isEmpty()) return GridDrop(cell)
        if (cell.w == 1 && cell.h == 1) return null
        if (cols !in 1..20 || rows !in 1..4096 || others.sumOf { it.second.w * it.second.h } + cell.w * cell.h > cols * rows) return null
        val space = DropSpace(cols, rows)
        space.mark(cell)
        for ((_, other) in others) if (!other.overlaps(cell)) space.mark(other)
        val largestFirst = compareByDescending<Pair<HomeItem, Cell>> { it.second.w * it.second.h }.thenBy { it.second.y }.thenBy { it.second.x }
        return GridDrop(cell, shifted = space.place(hit.sortedWith(largestFirst)) ?: return null)
    }
}

private class DropSpace(
    private val cols: Int,
    private val rows: Int,
) {
    private val occupied = IntArray(rows)
    private var candidateBudget = 32_768

    private val Cell.mask get() = ((1 shl w) - 1) shl x

    fun mark(cell: Cell) {
        for (row in cell.y until cell.bottom) occupied[row] = occupied[row] or cell.mask
    }

    private fun free(cell: Cell): Boolean {
        for (row in cell.y until cell.bottom) if (occupied[row] and cell.mask != 0) return false
        return true
    }

    private fun distance(
        origin: Cell,
        x: Int,
        y: Int,
    ): Int {
        val dx = x - origin.x
        val dy = y - origin.y
        return dx * dx + dy * dy
    }

    private fun closestIcon(origin: Cell): Cell? {
        var best = Int.MAX_VALUE
        var position = -1
        for (y in 0 until rows) {
            val dy = y - origin.y
            if (dy * dy >= best) continue
            var empty = occupied[y].inv() and ((1 shl cols) - 1)
            while (empty != 0) {
                val x = empty.countTrailingZeroBits()
                val cost = distance(origin, x, y)
                if (cost < best) {
                    best = cost
                    position = y * cols + x
                }
                empty = empty and (empty - 1)
            }
        }
        return if (position < 0) null else Cell(position % cols, position / cols, 1, 1)
    }

    fun place(hit: List<Pair<HomeItem, Cell>>): Map<String, Cell>? {
        val moves = mutableMapOf<String, Cell>()
        val widgets = hit.count { it.second.w > 1 || it.second.h > 1 }
        val options = List(widgets) { i ->
            val origin = hit[i].second
            candidateBudget -= (rows - origin.h + 1) * (cols - origin.w + 1)
            if (candidateBudget < 0) return null
            val candidates = ArrayList<Cell>()
            for (y in 0..rows - origin.h) for (x in 0..cols - origin.w) {
                val candidate = origin.copy(x = x, y = y)
                if (free(candidate)) candidates += candidate
            }
            if (candidates.isEmpty()) return null
            candidates.sortBy { distance(origin, it.x, it.y) }
            candidates
        }
        fun fit(i: Int): Boolean {
            if (i == widgets) return true
            for (spot in options[i]) {
                if (--candidateBudget < 0) return false
                if (!free(spot)) continue
                mark(spot)
                if (fit(i + 1)) {
                    moves[hit[i].first.key] = spot
                    return true
                }
                for (row in spot.y until spot.bottom) occupied[row] = occupied[row] and spot.mask.inv()
            }
            return false
        }
        if (!fit(0)) return null
        for (i in widgets until hit.size) {
            val (item, origin) = hit[i]
            val spot = closestIcon(origin) ?: return null
            mark(spot)
            moves[item.key] = spot
        }
        return moves
    }
}
