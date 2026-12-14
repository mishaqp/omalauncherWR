package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class FolderGeometry(
    width: Int,
    height: Int,
    cellW: Float,
    cellH: Float,
    gapX: Int,
    private val count: Int,
    density: Density,
    safe: GridPad,
    gapY: Int = gapX,
) {
    private val safeLeft = safe.left
    private val safeTop = safe.top
    private val safeBottom = height - safe.bottom
    val actionSpace = IntSize((width - safe.left - safe.right).coerceAtLeast(1), (safeBottom - safeTop).coerceAtLeast(1))
    private val margin = with(density) { 8.dp.roundToPx() }
    private val pad = with(density) { 12.dp.roundToPx() }
    private val head = with(density) { 40.dp.roundToPx() }
    private val dots = with(density) { 22.dp.roundToPx() }
    private val minCell = with(density) { 60.dp.roundToPx().coerceAtLeast(1) }
    private val maxCell = with(density) { 92.dp.toPx().coerceAtLeast(minCell.toFloat()) }
    private val roomW = (width - safe.left - safe.right - 2 * margin - 2 * pad).coerceAtLeast(1)
    private val roomH = (height - safe.top - safe.bottom - 2 * margin - 2 * pad - head).coerceAtLeast(1)
    val cols = minOf(ceil(sqrt(count.toFloat())).toInt().coerceIn(2, 4), (roomW / minCell).coerceAtLeast(1))
    private val needed = ((count + cols - 1) / cols).coerceAtLeast(1)
    private val foot = if (needed > (roomH / minCell).coerceIn(1, 4)) dots else 0
    private val rows = minOf(needed, ((roomH - foot) / minCell).coerceIn(1, 4))
    val capacity = cols * rows
    val pageCount = ((count + capacity - 1) / capacity).coerceAtLeast(1)
    private val w = minOf(cellW.coerceIn(minCell.toFloat(), maxCell), roomW / cols.toFloat())
    private val h = minOf(cellH.coerceIn(minCell.toFloat(), maxCell), (roomH - foot).coerceAtLeast(1) / rows.toFloat())
    private val target = with(density) { 48.dp.roundToPx() }
    private val insetX = gapX.coerceIn(0, (w.toInt() - target).coerceAtLeast(0)) / 2f
    private val insetY = gapY.coerceIn(0, (h.toInt() - target).coerceAtLeast(0)) / 2f
    val panel: IntRect =
        run {
            val pw = (cols * w).roundToInt() + 2 * pad
            val ph = (rows * h).roundToInt() + 2 * pad + head + foot
            val left = safe.left + (width - safe.left - safe.right - pw) / 2
            val top = safe.top + (height - safe.top - safe.bottom - ph) / 2
            IntRect(left, top, left + pw, top + ph)
        }
    val header = IntRect(panel.left, panel.top, panel.right, panel.top + pad + head)
    val body = IntRect(panel.left + pad, header.bottom, panel.right - pad, panel.bottom - pad - foot)

    fun indices(page: Int, size: Int = count): IntRange {
        if (page !in 0 until pageCount) return IntRange.EMPTY
        val first = page * capacity
        return first until minOf(first + capacity, size)
    }

    fun app(i: Int): IntRect {
        val slot = i % capacity
        val left = body.left + (slot % cols) * w
        val top = body.top + (slot / cols) * h
        return IntRect((left + insetX).roundToInt(), (top + insetY).roundToInt(), (left + w - insetX).roundToInt(), (top + h - insetY).roundToInt())
    }

    fun actionsAt(index: Int, size: IntSize): IntOffset {
        val tile = app(index)
        val top = when {
            panel.top - size.height - margin >= safeTop -> panel.top - size.height - margin
            panel.bottom + margin + size.height <= safeBottom -> panel.bottom + margin
            tile.center.y < panel.center.y -> panel.bottom - size.height
            else -> panel.top
        }
        return IntOffset(
            tile.left.coerceAtMost(panel.right - size.width).coerceAtLeast(safeLeft),
            top.coerceIn(safeTop, (safeBottom - size.height).coerceAtLeast(safeTop)),
        )
    }

    fun nearest(page: Int, position: Offset, size: Int): Int? =
        indices(page, size).minByOrNull { (app(it).center.toOffset() - position).getDistanceSquared() }

    fun neighbour(page: Int, position: Offset, edge: Int): Int? {
        if (!panel.has(position)) return null
        val next = when {
            position.x < panel.left + edge -> page - 1
            position.x > panel.right - edge -> page + 1
            else -> return null
        }
        return next.takeIf { it in 0 until pageCount }
    }
}

internal class FolderPageHover {
    private var direction: Int? = null
    private var since = 0L
    val waiting get() = direction != null

    fun turn(edge: Int?, now: Long, scrolling: Boolean = false): Boolean {
        if (direction != edge) {
            direction = edge
            since = now
        }
        if (edge == null || scrolling || now - since < 450L) return false
        since = now
        return true
    }
}
