package dev.omalauncher.ui.home

import dev.omalauncher.widgets.DockNode
import dev.omalauncher.widgets.ratioAt
import dev.omalauncher.widgets.FloatRect
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileMode
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class WindowBox(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun clamped(width: Int, height: Int, density: Float): WindowBox {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val sizeX = this.width.coerceIn(maxOf(132 * density, .1f * w).roundToInt().coerceIn(1, w), w)
        val sizeY = this.height.coerceIn(maxOf(116 * density, .1f * h).roundToInt().coerceIn(1, h), h)
        return WindowBox(x.coerceIn(0, w - sizeX), y.coerceIn(0, h - sizeY), sizeX, sizeY)
    }

    fun resized(dx: Float, dy: Float, width: Int, height: Int, density: Float): WindowBox {
        val origin = clamped(width, height, density)
        val w = (origin.width + dx).roundToInt().coerceAtMost(width - origin.x)
        val h = (origin.height + dy).roundToInt().coerceAtMost(height - origin.y)
        return origin.copy(width = w, height = h).clamped(width, height, density)
    }

    fun normalized(width: Int, height: Int): FloatRect {
        val w = width.coerceAtLeast(1).toFloat()
        val h = height.coerceAtLeast(1).toFloat()
        return FloatRect(x / w, y / h, this.width / w, this.height / h).bounded()
    }
}

internal fun FloatRect.bounds(width: Int, height: Int, density: Float): WindowBox {
    val r = bounded()
    return WindowBox((r.x * width).roundToInt(), (r.y * height).roundToInt(),
        (r.width * width).roundToInt(), (r.height * height).roundToInt()).clamped(width, height, density)
}

private fun Float.weighted(weight: Float) = if (weight == 1f) this else this / (this + (1f - this) * weight)

internal data class WindowHandle(
    val index: Int,
    val horizontal: Boolean,
    val track: WindowBox,
    val length: Int,
    val cut: Int,
    val range: ClosedFloatingPointRange<Float>,
    private val weight: Float,
) {
    val primary get() = index == 0

    fun ratio(delta: Float) = ((cut + delta) / length).coerceIn(range)

    fun gestureRatio(travel: Float, motionOffset: Float, ended: Boolean) =
        ratio(if (ended && abs(travel) < .5f) 0f else travel + motionOffset)

    fun resize(scene: HyprLayout, ratio: Float): HyprLayout {
        val bounded = ratio.coerceIn(range)
        if ((bounded * length).roundToInt() == cut) return scene
        return storeRatio(scene, bounded.weighted(1f / weight).coerceIn(.1f, .9f))
    }

    fun storeRatio(scene: HyprLayout, value: Float): HyprLayout {
        if (value == scene.ratioAt(index)) return scene
        return when (index) {
            0 -> scene.copy(primary = value)
            1 -> scene.copy(secondary = value)
            else -> scene.copy(splits = List(maxOf(index - 1, scene.splits.size)) {
                if (it == index - 2) value else scene.splits.getOrElse(it) { .5f }
            })
        }
    }
}

internal data class WindowPlan(
    val tiles: Map<HyprWindow, WindowBox> = emptyMap(),
    val handles: List<WindowHandle> = emptyList(),
    val switcher: Boolean = false,
    val floating: Set<HyprWindow> = emptySet(),
    val tree: DockNode? = null,
    val docked: Boolean = false,
) {
    fun dropTarget(source: HyprWindow, x: Float, y: Float): HyprWindow? {
        fun WindowBox.contains() = x >= this.x && x < this.x + width && y >= this.y && y < this.y + height
        if (source in floating || floating.any { tiles.getValue(it).contains() }) return null
        return tiles.entries.firstOrNull { (kind, box) -> kind != source && box.contains() }?.key
    }
}

private sealed class TileShape(val minWidth: Int, val minHeight: Int) {
    class Leaf(val slot: HyprWindow, width: Int, height: Int) : TileShape(width, height)

    class Split(
        val first: TileShape,
        val second: TileShape,
        val horizontal: Boolean,
        gap: Int,
        val weight: Float = 1f,
        val index: Int = -1,
    ) : TileShape(
        if (horizontal) maxOf(first.minWidth, second.minWidth) else first.minWidth + gap + second.minWidth,
        if (horizontal) first.minHeight + gap + second.minHeight else maxOf(first.minHeight, second.minHeight),
    )
}

private fun DockNode.shape(gap: Int, width: Int, height: Int): TileShape = when (this) {
    is DockNode.Leaf -> TileShape.Leaf(slot, width, height)
    is DockNode.Split -> TileShape.Split(first.shape(gap, width, height), second.shape(gap, width, height),
        horizontal, gap, index = index)
}

private fun partition(
    ids: List<HyprWindow>,
    mode: TileMode,
    landscape: Boolean,
    width: Int,
    height: Int,
    gap: Int,
    minWidth: Int,
    minHeight: Int,
): TileShape {
    val length = if (landscape) width else height
    val breadth = if (landscape) height else width
    val minLength = if (landscape) minWidth else minHeight
    val minBreadth = if (landscape) minHeight else minWidth
    val elongated = length - gap >= 2 * breadth
    val narrow = breadth - gap < 2 * minBreadth
    if (ids.size == 2) {
        val horizontal = if (mode == TileMode.Dwindle && !narrow && !elongated) landscape else !landscape
        fun pane(slot: HyprWindow) = if (horizontal) TileShape.Leaf(slot, 1, minHeight) else TileShape.Leaf(slot, minWidth, 1)
        return TileShape.Split(pane(ids[0]), pane(ids[1]), horizontal, gap)
    }
    val slots = ids.map { TileShape.Leaf(it, minWidth, minHeight) }
    fun along(a: TileShape, b: TileShape, weight: Float = 1f) = TileShape.Split(a, b, !landscape, gap, weight)
    fun across(a: TileShape, b: TileShape) = TileShape.Split(a, b, landscape, gap)
    if (slots.size == 3) {
        val (a, b, c) = slots
        return when (mode) {
            TileMode.Master -> along(a, across(b, c))
            TileMode.Grid -> along(across(a, b), c)
            TileMode.Dwindle -> when {
                (elongated || narrow) && length >= 3 * minLength + 2 * gap -> along(a, along(b, c))
                !narrow -> across(a, along(b, c))
                else -> along(a, across(b, c))
            }
        }
    }

    fun stack(items: List<TileShape>): TileShape = when (items.size) {
        1 -> items[0]
        2 -> along(items[0], items[1])
        else -> along(items[0], along(items[1], items[2]), 2f)
    }
    fun grid(items: List<TileShape>) = stack(items.chunked(2) { row ->
        if (row.size == 1) row[0] else across(row[0], row[1])
    })
    val shape = when (mode) {
        TileMode.Grid -> grid(slots)
        TileMode.Master -> along(slots[0], grid(slots.drop(1)), if (slots.size == 6) 1.5f else 1f)
        TileMode.Dwindle -> {
            val next = if (slots.size == 6) 3 else 2
            val tail = across(stack(slots.subList(1, next)), stack(slots.drop(next)))
            along(slots[0], tail, if (slots.size >= 5) 1.5f else 1f)
        }
    }
    return if (shape.minWidth <= width && shape.minHeight <= height) shape else grid(slots)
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
    val visible = scene.visible
    if (visible.isEmpty() || width <= 0 || height <= 0) return WindowPlan()
    val viewport = WindowBox(0, 0, width, height)
    fun px(dp: Float) = (density * dp).roundToInt().coerceAtLeast(1)
    fun single(id: HyprWindow, switcher: Boolean = false) = WindowPlan(mapOf(id to viewport), switcher = switcher)
    scene.zoom?.takeIf { it in visible }?.let { return single(it) }
    val typingHere = typing && typingWindow in visible
    if (typingHere && (height < px(555f) || landscape)) return single(typingWindow)

    val floating = linkedMapOf<HyprWindow, WindowBox>()
    for (id in visible) {
        val bounds = scene.tiles[id]?.floating ?: continue
        floating[id] = bounds.bounds(width, height, density)
    }
    val ids = if (floating.isEmpty()) visible else visible.filterNot { it in floating }
    val tiles = linkedMapOf<HyprWindow, WindowBox>()
    val handles = mutableListOf<WindowHandle>()
    val gap = (density * scene.style.gap).roundToInt().coerceAtLeast(0)

    var docked = false
    fun place(shape: TileShape, box: WindowBox): DockNode {
        if (shape is TileShape.Leaf) {
            tiles[shape.slot] = box
            return DockNode.Leaf(shape.slot)
        }
        shape as TileShape.Split
        val horizontal = shape.horizontal
        val index = if (shape.index < 0) handles.size else shape.index
        val size = (if (horizontal) box.height else box.width) - gap
        val required = if (horizontal) shape.first.minHeight else shape.first.minWidth
        val trailing = if (horizontal) shape.second.minHeight else shape.second.minWidth
        val low = maxOf(.1f.weighted(shape.weight), required.toFloat() / size)
        val high = minOf(.9f.weighted(shape.weight), (size - trailing).toFloat() / size)
        val range = low..high
        val ratio = scene.ratioAt(index)
        val cut = (size * ratio.weighted(shape.weight).coerceIn(range)).roundToInt()
        fun region(offset: Int, length: Int) =
            if (horizontal) box.copy(y = box.y + offset, height = length)
            else box.copy(x = box.x + offset, width = length)
        handles += WindowHandle(index, horizontal, region(cut, gap), size, cut, range, shape.weight)
        val first = place(shape.first, region(0, cut))
        val second = place(shape.second, region(cut + gap, size - cut))
        return DockNode.Split(horizontal, first, second, cut.toFloat() / size)
    }

    var tree: DockNode? = null
    if (ids.size == 1) {
        tree = DockNode.Leaf(ids.first())
        tiles[ids.first()] = viewport
    }
    if (ids.size >= 2) {
        val compact = ids.size >= 4
        val extra = (scale - 1f).coerceAtLeast(0f)
        val minHeight = px(if (compact) 122f + 42f * extra else (if (landscape) 146f else 174f) + 84f * extra)
        val minWidth = px(if (compact) 128f + 36f * extra else 138f + 54f * extra)
        val custom = if (scene.docking.isNotEmpty() && ids.all { it.ordinal.digitToChar() in scene.docking }) {
            DockNode.read(scene.docking, scene)?.keep(ids)?.shape(gap, minWidth, minHeight)
                ?.takeIf { it.minWidth <= width && it.minHeight <= height }
        } else null
        docked = custom != null
        val shape = custom ?: partition(ids, scene.mode, landscape, width, height, gap, minWidth, minHeight)
        if (shape.minWidth > width || shape.minHeight > height) {
            if (typingHere) return single(typingWindow)
            return single(scene.focus?.takeIf { it in visible } ?: visible.first(), true)
        }
        tree = place(shape, viewport)
    }
    tiles.putAll(floating)
    return WindowPlan(tiles, handles, floating = floating.keys, tree = tree, docked = docked)
}
