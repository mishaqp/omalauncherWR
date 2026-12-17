package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprLayout
import kotlin.math.abs
import kotlin.math.roundToInt

internal class DividerDrag(
    private val original: HyprLayout,
    private val initial: WindowPlan,
    index: Int,
    private val grab: Float,
    drawn: Float,
    private val layout: (HyprLayout) -> WindowPlan,
) {
    private val handle = initial.handles[index]
    private val offset = drawn - if (handle.horizontal) handle.track.y else handle.track.x
    private var cut = handle.cut
    var scene = original
        private set
    var plan = initial
        private set

    fun move(coordinate: Float, ended: Boolean = false): WindowPlan {
        val travel = coordinate - grab
        val ratio = handle.gestureRatio(travel, offset, ended)
        val pixel = (ratio * handle.length).roundToInt()
        if (pixel != cut) {
            cut = pixel
            scene = handle.resize(original, ratio)
            plan = if (scene === original) initial else layout(scene)
        }
        return plan
    }
}

internal fun WindowPlan.dividerAt(
    x: Float,
    y: Float,
    density: Float,
    drawn: (Int) -> WindowBox,
): Int? {
    var best = -1
    var nearest = Float.POSITIVE_INFINITY
    for (i in handles.indices.reversed()) {
        val track = drawn(i)
        val dx = abs(x - track.x - track.width * .5f)
        val dy = abs(y - track.y - track.height * .5f)
        val horizontal = handles[i].horizontal
        val distance = if (horizontal) dy else dx
        val along = if (horizontal) dx else dy
        val grip = distance <= 12 * density && along <= 45 * density
        if (!grip && (dx > track.width * .5f || dy > track.height * .5f)) continue
        val score = if (grip) distance else distance + 12 * density
        if (score < nearest) {
            best = i
            nearest = score
        }
    }
    return best.takeIf { it >= 0 }
}
