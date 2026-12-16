package dev.omalauncher.ui.home

import dev.omalauncher.widgets.DockNode
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow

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
): SnapTarget? {
    if (switcher || source !in tiles || x !in 0f..width.toFloat() || y !in 0f..height.toFloat()) return null
    val band = minOf((if (tree is DockNode.Split) 13f else 42f) * density, width * .19f)
    val end = minOf(23f * density, height * .15f)
    val edge = when {
        y < end -> SnapSide.Top
        y > height - end -> SnapSide.Bottom
        x < band -> SnapSide.Left
        x > width - band -> SnapSide.Right
        else -> null
    }
    if (edge != null) return SnapTarget(null, edge)
    var nearest = Float.POSITIVE_INFINITY
    var slot: HyprWindow? = null
    var side: SnapSide? = null
    for ((id, box) in tiles) {
        if (id == source) continue
        val left = x - box.x
        val top = y - box.y
        val right = box.width - left
        val bottom = box.height - top
        val dx = minOf(left, right)
        val dy = minOf(top, bottom)
        if (id in floating) {
            if (dx >= 0f && dy >= 0f) return null
            continue
        }
        val gap = maxOf(0f, -dx, -dy)
        if (gap > 16f * density || gap >= nearest) continue
        nearest = gap
        slot = id
        val nearX = dx <= minOf(38f * density, box.width * .23f)
        val nearY = dy <= minOf(24f * density, box.height * .23f)
        side = when {
            nearX && (!nearY || dx < dy) -> if (left < right) SnapSide.Left else SnapSide.Right
            nearY -> if (top < bottom) SnapSide.Top else SnapSide.Bottom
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

internal fun WindowPlan.proposal(
    scene: HyprLayout,
    source: HyprWindow,
    target: SnapTarget,
    layout: (HyprLayout) -> WindowPlan,
): SnapProposal? {
    if (source !in tiles || scene.zoom != null || switcher) return null
    val side = target.side
    if (side == null) {
        val other = target.neighbor ?: return null
        val swapped = scene.show(source).swap(source, other)
        return SnapProposal(swapped, layout(swapped), swap = true)
    }
    val ready = scene.show(source).let { if (source in floating) it.toggleFloating(source) else it }
    val rest = tree?.keep(tiles.keys - source)
    if (rest == null) {
        if (source !in floating) return null
        return SnapProposal(ready, layout(ready), swap = false)
    }
    for (branch in rest.insertions(target.neighbor, source, side)) {
        val next = branch.arrange(ready)
        val proposed = layout(next)
        if (proposed.docked && proposed.tiles.keys == tiles.keys) return SnapProposal(next, proposed, swap = false)
    }
    val order = (ready.order - source).toMutableList()
    val neighbor = target.neighbor
    val position = if (neighbor == null) {
        if (side.before) 0 else order.size
    } else order.indexOf(neighbor) + if (side.before) 0 else 1
    order.add(position, source)
    val auto = ready.copy(order = order, docking = "")
    val result = layout(auto)
    if (result.switcher || result.tiles.keys != tiles.keys) return null
    if (neighbor != null) {
        val box = result.tiles.getValue(source)
        val beside = result.tiles.getValue(neighbor)
        val fits = when (side) {
            SnapSide.Left -> box.x + box.width <= beside.x
            SnapSide.Right -> beside.x + beside.width <= box.x
            SnapSide.Top -> box.y + box.height <= beside.y
            SnapSide.Bottom -> beside.y + beside.height <= box.y
        }
        if (!fits) return null
    }
    return SnapProposal(auto, result, swap = false)
}
