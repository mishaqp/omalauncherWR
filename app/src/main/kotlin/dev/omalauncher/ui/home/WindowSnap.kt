package dev.omalauncher.ui.home

import dev.omalauncher.widgets.DockNode
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import kotlin.math.abs

internal enum class SnapSide(val horizontal: Boolean, val before: Boolean) {
    Left(false, true), Right(false, false), Top(true, true), Bottom(true, false)
}

internal data class SnapTarget(val neighbor: HyprWindow?, val side: SnapSide?)
internal data class SnapProposal(val scene: HyprLayout, val plan: WindowPlan, val swap: Boolean)

internal fun WindowPlan.snapTarget(
    source: HyprWindow,
    x: Float,
    y: Float,
    width: Int,
    height: Int,
    density: Float,
): SnapTarget? = dragSnapTarget(source, x, y, width, height, density, 0f, 0f, null)

internal fun WindowPlan.dragSnapTarget(
    source: HyprWindow,
    x: Float,
    y: Float,
    width: Int,
    height: Int,
    density: Float,
    dx: Float,
    dy: Float,
    previous: SnapTarget?,
): SnapTarget? {
    if (switcher || source !in tiles || x !in 0f..width.toFloat() || y !in 0f..height.toFloat()) return null
    val moving = dx != 0f || dy != 0f
    val split = tree is DockNode.Split
    val band = minOf((if (split) 13f else 42f) * density, width * .19f)
    val end = minOf((if (split && moving) 12f else 23f) * density, height * .15f)
    val slop = 5f * density
    fun edge(side: SnapSide, distance: Float, motion: Float, across: Float, zone: Float): Boolean {
        if (previous != null && previous.neighbor == null && previous.side == side) return distance < zone + slop
        if (distance >= zone || moving && motion < maxOf(3f * density, abs(across) * .5f)) return false
        return previous?.neighbor == null || previous.side != side || distance < zone - slop
    }
    val outer = when {
        edge(SnapSide.Top, y, -dy, dx, end) -> SnapSide.Top
        edge(SnapSide.Bottom, height - y, dy, dx, end) -> SnapSide.Bottom
        edge(SnapSide.Left, x, -dx, dy, band) -> SnapSide.Left
        edge(SnapSide.Right, width - x, dx, dy, band) -> SnapSide.Right
        else -> null
    }
    if (outer != null) return SnapTarget(null, outer)
    var nearest = Float.POSITIVE_INFINITY
    var slot: HyprWindow? = null
    var side: SnapSide? = null
    for ((id, box) in tiles) {
        if (id == source) continue
        val left = x - box.x
        val top = y - box.y
        val right = box.width - left
        val bottom = box.height - top
        val horizontal = minOf(left, right)
        val vertical = minOf(top, bottom)
        if (id in floating) {
            if (horizontal >= 0f && vertical >= 0f) return null
            continue
        }
        val keep = previous?.takeIf { it.neighbor == id }?.side
        val gap = maxOf(0f, -horizontal, -vertical)
        val distance = if (keep == null) gap else gap - slop
        if (gap > 16f * density || distance >= nearest) continue
        nearest = distance
        slot = id
        val across = if (left < right) SnapSide.Left else SnapSide.Right
        val along = if (top < bottom) SnapSide.Top else SnapSide.Bottom
        val edgeX = if (keep == across) horizontal - slop else horizontal
        val edgeY = if (keep == along) vertical - slop else vertical
        val nearX = edgeX <= minOf(38f * density, box.width * .23f)
        val nearY = edgeY <= minOf(24f * density, box.height * .23f)
        side = when {
            nearX && (!nearY || edgeX < edgeY) -> across
            nearY -> along
            else -> null
        }
    }
    return if (slot != null && (side != null || source !in floating)) SnapTarget(slot, side) else null
}

private fun DockNode.insertions(near: HyprWindow?, source: HyprWindow, side: SnapSide): List<DockNode> {
    val added = DockNode.Leaf(source)
    fun insert(node: DockNode) = if (side.before) DockNode.Split(side.horizontal, added, node)
        else DockNode.Split(side.horizontal, node, added)
    if (near == null) return listOf(insert(this))
    fun candidates(node: DockNode): List<DockNode> = when (node) {
        is DockNode.Leaf -> if (node.slot == near) listOf(insert(node)) else emptyList()
        is DockNode.Split -> {
            val left = candidates(node.first)
            val right = if (left.isEmpty()) candidates(node.second) else emptyList()
            when {
                left.isNotEmpty() -> left.map { node.copy(first = it) } + insert(node)
                right.isNotEmpty() -> right.map { node.copy(second = it) } + insert(node)
                else -> emptyList()
            }
        }
    }
    return candidates(this)
}

private val WindowBox.right get() = x + width
private val WindowBox.bottom get() = y + height
private val WindowPlan.gapPx get() = handles.firstOrNull()?.let { if (it.horizontal) it.track.height else it.track.width } ?: 0

private fun WindowBox.beside(other: WindowBox, side: SnapSide, gap: Int): Boolean {
    if (side.horizontal) {
        if (maxOf(x, other.x) >= minOf(right, other.right)) return false
        return if (side.before) bottom + gap == other.y else other.bottom + gap == y
    }
    if (maxOf(y, other.y) >= minOf(bottom, other.bottom)) return false
    return if (side.before) right + gap == other.x else other.right + gap == x
}

private fun WindowPlan.atEdge(box: WindowBox, side: SnapSide): Boolean {
    if (tiles.size - floating.size == 1) return true
    if (side.horizontal) {
        val height = tiles.values.maxOf { it.bottom }
        return box.height < height && (if (side.before) box.y == 0 else box.bottom == height)
    }
    val width = tiles.values.maxOf { it.right }
    return box.width < width && (if (side.before) box.x == 0 else box.right == width)
}

private fun WindowPlan.movement(source: HyprWindow, proposed: WindowPlan): Long {
    var total = 0L
    for ((id, before) in tiles) {
        if (id == source) continue
        val after = proposed.tiles.getValue(id)
        total += abs(before.x - after.x) + abs(before.right - after.right)
        total += abs(before.y - after.y) + abs(before.bottom - after.bottom)
    }
    return total
}

internal fun WindowPlan.proposal(
    scene: HyprLayout,
    source: HyprWindow,
    target: SnapTarget,
    layout: (HyprLayout) -> WindowPlan,
): SnapProposal? {
    if (source !in tiles || scene.zoom != null || switcher) return null
    val neighbor = target.neighbor
    if (neighbor != null && (neighbor == source || neighbor !in tiles || neighbor in floating)) return null
    val side = target.side
    if (side == null) {
        if (neighbor == null || source in floating) return null
        val swapped = scene.show(source).swap(source, neighbor)
        val plan = layout(swapped)
        if (plan.switcher || plan.tiles.keys != tiles.keys ||
            plan.tiles[source] != tiles[neighbor] || plan.tiles[neighbor] != tiles[source]) return null
        return SnapProposal(swapped, plan, swap = true)
    }
    val ready = scene.show(source).let { if (source in floating) it.toggleFloating(source) else it }
    val opposite = if (neighbor == null) emptyList() else tiles.keys.filter {
        it != source && it !in floating && tiles.getValue(it).beside(tiles.getValue(neighbor), side, gapPx)
    }
    var winner: SnapProposal? = null
    var between = false
    var least = Long.MAX_VALUE
    fun consider(next: HyprLayout, proposed: WindowPlan = layout(next)) {
        if (proposed.switcher || proposed.tiles.keys != tiles.keys || source in proposed.floating ||
            proposed !== this && next.docking.isNotEmpty() && proposed.tree is DockNode.Split && !proposed.docked) return
        val placed = proposed.tiles.getValue(source)
        if (neighbor == null) {
            if (!proposed.atEdge(placed, side)) return
        } else if (!placed.beside(proposed.tiles.getValue(neighbor), side, proposed.gapPx)) return
        val bridges = opposite.any { proposed.tiles.getValue(it).beside(placed, side, proposed.gapPx) }
        val cost = movement(source, proposed)
        if (bridges && !between || bridges == between && cost < least) {
            winner = SnapProposal(next, proposed, swap = false)
            between = bridges
            least = cost
        }
    }
    if (source !in floating && tree is DockNode.Split) {
        consider(ready, this)
        if (winner != null && opposite.isEmpty()) return winner
    }
    val saved = DockNode.read(scene.docking, scene)
    val rest = saved?.keep(scene.order - source) ?: tree?.keep(tiles.keys - source)
    if (rest == null) {
        if (source in floating) consider(ready)
        return winner
    }
    for (branch in rest.insertions(neighbor, source, side)) consider(branch.arrange(ready))
    if (winner == null && neighbor == null && rest is DockNode.Split && rest.horizontal == side.horizontal) {
        val across = rest.copy(horizontal = !rest.horizontal)
        val branch = across.insertions(null, source, side).single()
        consider(branch.arrange(ready))
    }
    if (winner != null) return winner
    val others = ready.order - source
    for (index in 0..others.size) {
        val order = others.toMutableList().apply { add(index, source) }
        consider(ready.reorder(order))
    }
    return winner
}
