package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileMode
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
    typingWindow: HyprWindow = HyprWindow.Terminal,
): WindowPlan {
    val ids = scene.visible
    if (ids.isEmpty() || width <= 0 || height <= 0) return WindowPlan()
    fun px(dp: Float) = (density * dp).roundToInt().coerceAtLeast(1)
    fun single(id: HyprWindow, switcher: Boolean = false): WindowPlan {
        return WindowPlan(mapOf(id to WindowBox(0, 0, width, height)), switcher = switcher)
    }
    scene.zoom?.takeIf { it in ids }?.let { return single(it) }
    if (ids.size == 1) return single(ids.first())
    val gap = (density * scene.style.gap).roundToInt().coerceAtLeast(0)
    val minHeight = px((if (landscape) 146f else 174f) + 84f * (scale - 1f).coerceAtLeast(0f))
    val minWidth = px(138f + 54f * (scale - 1f).coerceAtLeast(0f))
    val three = ids.size == 3
    val length = if (landscape) width else height
    val breadth = if (landscape) height else width
    val minLength = if (landscape) minWidth else minHeight
    val minBreadth = if (landscape) minHeight else minWidth
    val dwindle = scene.mode == TileMode.Dwindle
    val elongated = length - gap >= 2 * breadth
    val narrow = breadth - gap < 2 * minBreadth
    val parallel = dwindle && three && (elongated || narrow) && length >= 3 * minLength + 2 * gap
    val across = dwindle && !parallel && !narrow && (three || !elongated)
    val vertical = if (across) !landscape else landscape
    val main = (if (vertical) width else height) - gap
    val cross = (if (vertical) height else width) - gap
    val mainMin = if (vertical) minWidth else minHeight
    val crossMin = if (vertical) minHeight else minWidth
    val requiredCross = if (parallel) crossMin else 2 * crossMin + gap
    val small = main < 2 * mainMin || (three && cross + gap < requiredCross)
    if (typing && typingWindow in ids && (small || height < px(555f) || landscape)) return single(typingWindow)
    if (small) return single(scene.focus?.takeIf { it in ids } ?: ids.first(), true)
    fun box(u: Int, v: Int, size: Int, span: Int) =
        if (vertical) WindowBox(v, u, span, size) else WindowBox(u, v, size, span)
    fun range(limit: Int, min: Int, trailing: Int = min): ClosedFloatingPointRange<Float> {
        val low = (min.toFloat() / limit).coerceIn(.1f, .5f)
        val high = if (trailing == min) 1f - low else ((limit - trailing).toFloat() / limit).coerceIn(low, .9f)
        return low..high
    }
    val mainRange = range(main, mainMin, if (parallel) 2 * mainMin + gap else mainMin)
    val a = (main * scene.primary.coerceIn(mainRange)).roundToInt()
    val below = main - a
    val tiles = linkedMapOf<HyprWindow, WindowBox>()
    val handles = mutableListOf(WindowHandle(true, !vertical, box(0, a, cross + gap, gap), main, a, mainRange))
    val grid = three && scene.mode == TileMode.Grid
    if (!grid) tiles[ids[0]] = box(0, 0, cross + gap, a)
    if (!three) {
        tiles[ids[1]] = box(0, a + gap, cross + gap, below)
    } else if (parallel) {
        val available = below - gap
        val secondRange = range(available, mainMin)
        val b = (available * scene.secondary.coerceIn(secondRange)).roundToInt()
        val split = a + gap + b
        tiles[ids[1]] = box(0, a + gap, cross + gap, b)
        tiles[ids[2]] = box(0, split + gap, cross + gap, available - b)
        handles += WindowHandle(false, !vertical, box(0, split, cross + gap, gap), available, b, secondRange)
    } else {
        val crossRange = range(cross, crossMin)
        val b = (cross * scene.secondary.coerceIn(crossRange)).roundToInt()
        val start = if (grid) 0 else a + gap
        val span = if (grid) a else below
        val first = if (grid) 0 else 1
        tiles[ids[first]] = box(0, start, b, span)
        tiles[ids[first + 1]] = box(b + gap, start, cross - b, span)
        if (grid) tiles[ids[2]] = box(0, a + gap, cross + gap, below)
        handles += WindowHandle(false, vertical, box(b, start, gap, span), cross, b, crossRange)
    }
    return WindowPlan(tiles, handles)
}
