package dev.omalauncher.widgets

import androidx.compose.ui.unit.IntRect
import kotlin.math.roundToInt

internal data class FaceViewport(val left: Int, val top: Int, val width: Int, val height: Int, val density: Float)

class FaceFrame private constructor(val words: List<String>, private val w: Measure, private val h: Measure, private val x: Anchor, private val y: Anchor) {
    private data class Measure(val value: Float, val percent: Boolean) {
        fun px(span: Int, density: Float) = (if (percent) span * (value / 100f) else value * density).roundToInt()
    }

    private data class Anchor(val edge: Int, val inset: Measure) {
        fun px(span: Int, extent: Int, density: Float) = when (edge) {
            1 -> (span - extent) / 2 + inset.px(span, density)
            2 -> span - extent - inset.px(span, density)
            else -> inset.px(span, density)
        }
    }

    internal fun resolve(view: FaceViewport, fit: Boolean = false): IntRect? {
        if (view.width < 1 || view.height < 1 || !view.density.isFinite() || view.density <= 0f) return null
        val w = w.px(view.width, view.density).let { if (fit) it.coerceIn(1, view.width) else it }
        val h = h.px(view.height, view.density).let { if (fit) it.coerceIn(1, view.height) else it }
        if (w !in 1..view.width || h !in 1..view.height) return null
        val x = x.px(view.width, w, view.density).let { if (fit) it.coerceIn(0, view.width - w) else it }
        val y = y.px(view.height, h, view.density).let { if (fit) it.coerceIn(0, view.height - h) else it }
        if (x !in 0..view.width - w || y !in 0..view.height - h) return null
        return IntRect(view.left + x, view.top + y, view.left + x + w, view.top + y + h)
    }

    override fun equals(other: Any?) = other is FaceFrame && words == other.words
    override fun hashCode() = words.hashCode()

    companion object {
        private val length = Regex("([0-9]{1,5}(?:\\.[0-9]{1,3})?)(dp|%)")
        private val zero = Measure(0f, false)

        private fun measure(text: String): Measure? {
            val match = length.matchEntire(text) ?: return null
            val value = match.groupValues[1].toFloat()
            val percent = match.groupValues[2] == "%"
            return Measure(value, percent).takeIf { value <= if (percent) 100f else 10_000f }
        }

        private fun anchor(text: String, end: String): Anchor? = when {
            text == "center" -> Anchor(1, zero)
            text == end -> Anchor(2, zero)
            text.startsWith("$end-") -> measure(text.substringAfter('-'))?.let { Anchor(2, it) }
            else -> measure(text)?.let { Anchor(0, it) }
        }

        fun parse(words: List<String>): FaceFrame? {
            if (words.size != 4) return null
            val w = measure(words[0])?.takeIf { it.value > 0 } ?: return null
            val h = measure(words[1])?.takeIf { it.value > 0 } ?: return null
            val x = anchor(words[2], "right") ?: return null
            val y = anchor(words[3], "bottom") ?: return null
            return FaceFrame(words.toList(), w, h, x, y)
        }
    }
}

internal fun IntRect.intersectsFrame(other: IntRect) = left < other.right && other.left < right && top < other.bottom && other.top < bottom

internal fun resolveFaceFrames(view: FaceViewport, fixed: List<IntRect>, frames: Map<Int, FaceFrame>): Map<Int, IntRect> {
    val grid = fixed.filter { it.width > 0 && it.height > 0 }
    val authored = frames.toSortedMap().mapNotNull { (id, frame) -> frame.resolve(view, fit = true)?.let { id to it } }
    val occupied = grid.toMutableList()
    val visible = HashMap<Int, IntRect>()
    val displaced = ArrayList<Pair<Int, IntRect>>()
    for ((id, rect) in authored) {
        if (occupied.none(rect::intersectsFrame)) {
            visible[id] = rect
            occupied += rect
        } else {
            displaced += id to rect
        }
    }
    var complete = true
    for ((id, rect) in displaced.largestFirst()) {
        val open = nearestFreeFrame(view, rect, occupied)
        if (open == null) complete = false
        val at = open ?: rect
        visible[id] = at
        occupied += at
    }
    return if (complete) visible else repackCollidingFrames(view, grid, authored) ?: visible
}

private fun List<Pair<Int, IntRect>>.largestFirst() = sortedByDescending { (_, rect) -> rect.width.toLong() * rect.height }

private fun repackCollidingFrames(view: FaceViewport, grid: List<IntRect>, authored: List<Pair<Int, IntRect>>): Map<Int, IntRect>? {
    val (moving, pinned) = authored.partition { (id, rect) ->
        grid.any(rect::intersectsFrame) || authored.any { (otherId, other) -> otherId != id && rect.intersectsFrame(other) }
    }
    if (moving.size < 2) return null
    val order = moving.largestFirst()
    fun pack(top: Boolean): Map<Int, IntRect>? {
        val visible = pinned.toMap().toMutableMap()
        val occupied = (grid + visible.values).toMutableList()
        for ((id, rect) in order) {
            val y = if (top) view.top else view.top + view.height - rect.height
            val prefer = IntRect(rect.left, y, rect.right, y + rect.height)
            val at = nearestFreeFrame(view, prefer, occupied) ?: return null
            visible[id] = at
            occupied += at
        }
        return visible
    }
    return listOfNotNull(pack(top = true), pack(top = false)).minByOrNull { fit ->
        moving.sumOf { (id, before) ->
            val after = fit.getValue(id)
            val dx = after.left.toLong() - before.left
            val dy = after.top.toLong() - before.top
            dx * dx + dy * dy
        }
    }
}

private fun nearestFreeFrame(view: FaceViewport, wanted: IntRect, occupied: List<IntRect>): IntRect? {
    val maxLeft = view.left + view.width - wanted.width
    val maxTop = view.top + view.height - wanted.height
    val xEdges = buildSet {
        add(wanted.left)
        add(view.left)
        add(maxLeft)
        for (r in occupied) {
            add((r.left - wanted.width).coerceIn(view.left, maxLeft))
            add(r.right.coerceIn(view.left, maxLeft))
        }
    }
    val byTop = occupied.sortedBy(IntRect::top)
    var closest: IntRect? = null
    var bestDistance = Long.MAX_VALUE

    for (x in xEdges) {
        val right = x + wanted.width
        val dx = x.toLong() - wanted.left
        if (dx * dx > bestDistance) continue
        fun consider(min: Int, max: Int) {
            val y = wanted.top.coerceIn(min, max)
            val dy = y.toLong() - wanted.top
            val distance = dx * dx + dy * dy
            val best = closest
            if (best == null || distance < bestDistance || distance == bestDistance && (y < best.top || y == best.top && x < best.left)) {
                closest = IntRect(x, y, right, y + wanted.height)
                bestDistance = distance
            }
        }

        var firstFreeTop = view.top
        for (r in byTop) {
            if (x >= r.right || r.left >= right || r.bottom <= firstFreeTop) continue
            val freeUntil = minOf(r.top - wanted.height, maxTop)
            if (freeUntil >= firstFreeTop) consider(firstFreeTop, freeUntil)
            firstFreeTop = r.bottom
            if (firstFreeTop > maxTop) break
        }
        if (firstFreeTop <= maxTop) consider(firstFreeTop, maxTop)
    }
    return closest
}
