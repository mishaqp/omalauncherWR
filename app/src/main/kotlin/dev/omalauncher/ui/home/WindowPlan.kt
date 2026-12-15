package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.HyprLayout
import kotlin.math.roundToInt

internal data class WindowBox(val x: Int, val y: Int, val width: Int, val height: Int)

internal data class WindowHandle(
    val primary: Boolean,
    val horizontal: Boolean,
    val track: WindowBox,
    val length: Int,
    val cut: Int,
    val range: ClosedFloatingPointRange<Float>,
) {
    fun ratio(delta: Float) = ((cut + delta) / length).coerceIn(range)
}

internal data class WindowPlan(
    val tiles: Map<HyprWindow, WindowBox> = emptyMap(),
    val handles: List<WindowHandle> = emptyList(),
    val switcher: Boolean = false,
) {
    fun dropTarget(source: HyprWindow, x: Float, y: Float): HyprWindow? =
        tiles.entries.firstOrNull { (kind, box) ->
            kind != source && x >= box.x && x < box.x + box.width && y >= box.y && y < box.y + box.height
        }?.key
}

internal fun windowPlan(
    scene: HyprLayout,
    width: Int,
    height: Int,
    density: Float,
    scale: Float,
    typing: Boolean = false,
    landscape: Boolean = width > height,
): WindowPlan {
    val ids = scene.visible
    if (ids.isEmpty() || width <= 0 || height <= 0) return WindowPlan()
    fun px(dp: Float) = (density * dp).roundToInt().coerceAtLeast(1)
    fun single(id: HyprWindow, switcher: Boolean = false): WindowPlan {
        return WindowPlan(mapOf(id to WindowBox(0, 0, width, height)), switcher = switcher)
    }
    scene.zoom?.takeIf { it in ids }?.let { return single(it) }
    if (ids.size == 1) return single(ids.first())
    val gap = px(scene.style.gap.toFloat())
    val minHeight = px((if (landscape) 146f else 174f) + 84f * (scale - 1f).coerceAtLeast(0f))
    val minWidth = px(138f + 54f * (scale - 1f).coerceAtLeast(0f))
    val main = (if (landscape) width else height) - gap
    val cross = (if (landscape) height else width) - gap
    val mainMin = if (landscape) minWidth else minHeight
    val crossMin = if (landscape) minHeight else minWidth
    val small = main < 2 * mainMin || (ids.size == 3 && cross < 2 * crossMin)
    if (typing && HyprWindow.Terminal in ids && (small || height < px(555f) || landscape)) return single(HyprWindow.Terminal)
    if (small) return single(scene.focus?.takeIf { it in ids } ?: ids.first(), true)
    fun box(u: Int, v: Int, size: Int, span: Int) =
        if (landscape) WindowBox(v, u, span, size) else WindowBox(u, v, size, span)
    fun range(limit: Int, min: Int): ClosedFloatingPointRange<Float> {
        val low = (min.toFloat() / limit).coerceIn(.1f, .5f)
        return low..(1f - low)
    }
    val mainRange = range(main, mainMin)
    val a = (main * scene.primary.coerceIn(mainRange)).roundToInt()
    val below = main - a
    val tiles = linkedMapOf(ids[0] to box(0, 0, cross + gap, a))
    val handles = mutableListOf(WindowHandle(true, !landscape, box(0, a, cross + gap, gap), main, a, mainRange))
    if (ids.size == 2) {
        tiles[ids[1]] = box(0, a + gap, cross + gap, below)
    } else {
        val crossRange = range(cross, crossMin)
        val b = (cross * scene.secondary.coerceIn(crossRange)).roundToInt()
        tiles[ids[1]] = box(0, a + gap, b, below)
        tiles[ids[2]] = box(b + gap, a + gap, cross - b, below)
        handles += WindowHandle(false, landscape, box(b, a + gap, gap, below), cross, b, crossRange)
    }
    return WindowPlan(tiles, handles)
}
