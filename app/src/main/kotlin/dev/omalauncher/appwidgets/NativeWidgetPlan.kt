package dev.omalauncher.appwidgets

import dev.omalauncher.widgets.Cell

internal fun planNativeWidget(
    grid: WidgetGrid,
    dimensions: WidgetDimensions,
    occupied: List<Cell>,
    current: Cell? = null,
    x: Int? = null,
    y: Int? = null,
    w: Int? = null,
    h: Int? = null,
): Cell? {
    if ((x == null) != (y == null)) return null
    val spans = grid.fit(dimensions) ?: return null
    val widths = spans.minimum.first..spans.maximum.first
    val heights = spans.minimum.second..spans.maximum.second
    if (w != null && w !in widths || h != null && h !in heights) return null
    val width = w ?: (current?.w ?: spans.preferred.first).coerceIn(widths)
    val height = h ?: (current?.h ?: spans.preferred.second).coerceIn(heights)
    fun at(left: Int, top: Int, cw: Int, ch: Int): Cell? {
        if (left !in 0..grid.columns - cw || top !in 0..grid.rows - ch) return null
        return Cell(left, top, cw, ch).takeUnless { cell -> occupied.any(cell::overlaps) }
    }
    var best: Cell? = null
    for (cw in width downTo (w ?: widths.first)) {
        for (ch in height downTo (h ?: heights.first)) {
            if (best != null && cw * ch <= best.w * best.h) break
            val free = if (x != null && y != null) at(x, y, cw, ch)
            else current?.let { at(it.x, it.y, cw, ch) } ?: grid.freeCell(cw to ch, occupied)
            if (free != null) {
                if (cw == width && ch == height) return free
                best = free
                break
            }
        }
    }
    return best
}
