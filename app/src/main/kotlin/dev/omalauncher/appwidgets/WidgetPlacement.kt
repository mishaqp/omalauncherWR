package dev.omalauncher.appwidgets

import dev.omalauncher.widgets.Cell
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

internal enum class DragAxis { Pending, Horizontal, Vertical }

internal fun dragAxis(dx: Float, dy: Float, slop: Float) = when {
    maxOf(abs(dx), abs(dy)) <= slop -> DragAxis.Pending
    abs(dy) > abs(dx) -> DragAxis.Vertical
    else -> DragAxis.Horizontal
}

internal data class WidgetDimensions(
    val width: Int,
    val height: Int,
    val minResizeWidth: Int,
    val minResizeHeight: Int,
    val maxResizeWidth: Int,
    val maxResizeHeight: Int,
    val targetWidth: Int,
    val targetHeight: Int,
    val horizontal: Boolean,
    val vertical: Boolean,
) {
    fun withPadding(x: Int, y: Int): WidgetDimensions {
        fun Int.padded(padding: Int) = if (this <= 0) 0 else this.coerceAtMost(Int.MAX_VALUE - padding) + padding
        return copy(
            width = width.padded(x), height = height.padded(y),
            minResizeWidth = minResizeWidth.padded(x), minResizeHeight = minResizeHeight.padded(y),
            maxResizeWidth = maxResizeWidth.padded(x), maxResizeHeight = maxResizeHeight.padded(y),
        )
    }
}

internal data class WidgetSpans(
    val minimum: Pair<Int, Int>,
    val preferred: Pair<Int, Int>,
    val maximum: Pair<Int, Int>,
) {
    fun resize(current: Cell, proposed: Cell): Cell {
        val w = proposed.w.coerceIn(minimum.first, maximum.first)
        val h = proposed.h.coerceIn(minimum.second, maximum.second)
        return Cell(
            if (proposed.x != current.x) current.right - w else current.x,
            if (proposed.y != current.y) current.bottom - h else current.y,
            w,
            h,
        )
    }
}

internal data class WidgetGrid(
    val columns: Int,
    val rows: Int,
    val cellW: Float,
    val cellH: Float,
    val gapX: Int,
    val turned: Boolean,
    val gapY: Int = gapX,
) {
    private val horizontal = if (turned) rows else columns
    private val vertical = if (turned) columns else rows
    private val across = (horizontal * cellW).roundToInt()
    private val down = (vertical * cellH).roundToInt()

    fun tilePx(cells: Pair<Int, Int>): Pair<Int, Int> {
        val (w, h) = if (turned) cells.second to cells.first else cells
        return (w.toLong() * across / horizontal).toInt() - gapX to (h.toLong() * down / vertical).toInt() - gapY
    }

    fun fit(info: WidgetDimensions): WidgetSpans? {
        fun axis(count: Int, extent: Int, gap: Int, px: Int, target: Int, low: Int, high: Int, canResize: Boolean): Triple<Int, Int, Int>? {
            if (extent <= 0 || count <= 0) return null
            fun cells(pixels: Int) = (pixels.toDouble() + gap) * count / extent
            fun span(pixels: Int) = ceil(cells(pixels)).toInt().coerceAtLeast(1)
            val min = span(if (canResize && low > 0) low else px)
            if (min > count) return null
            val max = if (canResize && high > 0) cells(high).toInt().coerceIn(min, count) else count
            val preferred = (if (target > 0) target else span(px)).coerceIn(min, max)
            return if (canResize) Triple(min, preferred, max) else Triple(preferred, preferred, preferred)
        }
        val w = axis(horizontal, across, gapX, info.width, info.targetWidth, info.minResizeWidth, info.maxResizeWidth, info.horizontal) ?: return null
        val h = axis(vertical, down, gapY, info.height, info.targetHeight, info.minResizeHeight, info.maxResizeHeight, info.vertical) ?: return null
        fun pair(width: Int, height: Int) = if (turned) height to width else width to height
        return WidgetSpans(pair(w.first, h.first), pair(w.second, h.second), pair(w.third, h.third))
    }

    fun restoredCell(cell: Cell, spans: WidgetSpans, occupied: List<Cell>): Cell? {
        val fit = spans.resize(cell, cell)
        if (fit == cell) return cell
        val anchored = Cell(fit.x.coerceIn(0, columns - fit.w), fit.y.coerceIn(0, rows - fit.h), fit.w, fit.h)
        if (occupied.none(anchored::overlaps)) return anchored
        return freeCell(fit.w to fit.h, occupied)
    }

    fun freeCell(size: Pair<Int, Int>, occupied: List<Cell>): Cell? {
        val (w, h) = size
        if (w !in 1..columns || h !in 1..rows) return null
        for (y in 0..rows - h) for (x in 0..columns - w) {
            val cell = Cell(x, y, w, h)
            if (occupied.none(cell::overlaps)) return cell
        }
        return null
    }
}

internal data class WidgetDestination(val page: Int, val reorder: List<Int>? = null)

internal fun widgetDestination(source: Int, pages: List<Int>, faces: Set<Int>, hasSpace: Boolean): WidgetDestination {
    val index = pages.indexOf(source)
    val existing = when {
        source in faces -> pages.getOrNull(index + 1)
        source > 0 -> source
        else -> pages.firstOrNull()
    }
    if (hasSpace && existing != null && existing > 0 && existing !in faces) return WidgetDestination(existing)
    val next = maxOf(1, (pages.maxOrNull() ?: 0) + 1)
    if (index < 0 || index == pages.lastIndex) return WidgetDestination(next)
    return WidgetDestination(next, pages.toMutableList().apply { add(index + 1, next) })
}
