package dev.omalauncher.ui.home

import dev.omalauncher.widgets.Screen
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val MAX_STUDIO_PINS = 32
internal const val STUDIO_SLOT = 56
internal const val STUDIO_NOW = 48

internal data class StudioTarget(val screen: Screen, val file: String)
internal data class StudioPin(
    val key: String, val x: Float, val y: Float, val size: Int = 40, val opacity: Int = 100, val mono: Boolean = false,
)

internal data class StudioLayout(
    val pins: List<StudioPin> = emptyList(),
    val snap: Boolean = false,
    val dock: Boolean = false,
    val now: Boolean = false,
) {
    fun update(pin: StudioPin) = copy(pins = pins.map { if (it.key == pin.key) pin else it })
}

internal class StudioHistory(
    val current: StudioLayout,
    private val past: List<StudioLayout> = emptyList(),
    private val future: List<StudioLayout> = emptyList(),
) {
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun edit(layout: StudioLayout) = if (current == layout) this else StudioHistory(layout, (past + current).takeLast(40))
    fun undo() = if (!canUndo) this else StudioHistory(past.last(), past.dropLast(1), future + current)
    fun redo() = if (!canRedo) this else StudioHistory(future.last(), past + current, future.dropLast(1))
}

internal data class StudioBars(val dock: Boolean, val now: Boolean)

internal enum class StudioAxis { Row, Column }

internal data class StudioAlignment(val keys: Set<String>, val axis: StudioAxis? = null) {
    fun toggle(key: String) = StudioAlignment(if (key in keys) keys - key else keys + key)

    fun preview(layout: StudioLayout, area: StudioArea): StudioLayout? =
        axis?.let { area.align(layout, keys, it) }
}

internal class StudioArea(val width: Int, val height: Int, private val density: Float) {
    private val slot = (STUDIO_SLOT * density).roundToInt().coerceAtLeast(1)
    private val nowHeight = (STUDIO_NOW * density).roundToInt()
    val columns = (width / slot).coerceIn(1, 64)
    val rows = (height / slot).coerceIn(1, 64)
    val capacity = if (width < slot || height < slot) 0 else columns * rows

    fun fitsDock(pinCount: Int) = fitsBars(pinCount, dock = true, now = false)

    private fun remaining(dock: Boolean, now: Boolean) = height - (if (dock) slot else 0) - (if (now) nowHeight else 0)

    fun bars(layout: StudioLayout, dockActive: Boolean): StudioBars {
        val dock = layout.dock && dockActive && fitsDock(layout.pins.size)
        return StudioBars(dock, layout.now && fitsBars(layout.pins.size, dock, now = true))
    }

    fun above(bars: StudioBars) = if (bars.dock || bars.now) StudioArea(width, remaining(bars.dock, bars.now), density) else this

    fun fitsBars(pinCount: Int, dock: Boolean, now: Boolean): Boolean {
        val availableRows = (remaining(dock, now) / slot).coerceIn(0, 64)
        return width >= slot && pinCount.coerceAtLeast(1) <= availableRows * columns
    }

    fun position(pin: StudioPin, x: Float, y: Float, snap: Boolean): StudioPin {
        fun value(fraction: Float, pixels: Int, count: Int): Float {
            if (pixels <= slot) return .5f
            if (snap) return ((fraction * count).toInt().coerceIn(0, count - 1) + .5f) / count
            val margin = slot * .5f / pixels
            return fraction.coerceIn(margin, 1f - margin)
        }
        return pin.copy(x = value(x, width, columns), y = value(y, height, rows))
    }

    fun free(pin: StudioPin, pins: List<StudioPin>) = pins.none {
        it.key != pin.key && abs(it.x - pin.x) * width < slot - .5f && abs(it.y - pin.y) * height < slot - .5f
    }

    private fun nearest(pin: StudioPin, occupied: List<StudioPin>): StudioPin? {
        var best: StudioPin? = null
        var distance = Float.POSITIVE_INFINITY
        for (row in 0 until rows) for (col in 0 until columns) {
            val x = (col + .5f) / columns
            val y = (row + .5f) / rows
            val dx = (x - pin.x) * width
            val dy = (y - pin.y) * height
            val d = dx * dx + dy * dy
            if (d >= distance) continue
            val candidate = pin.copy(x = x, y = y)
            if (free(candidate, occupied)) {
                best = candidate
                distance = d
            }
        }
        return best
    }

    fun add(key: String, pins: List<StudioPin>): StudioPin? {
        if (pins.size >= minOf(capacity, MAX_STUDIO_PINS) || pins.any { it.key == key }) return null
        return nearest(StudioPin(key, .5f, .5f), pins)
    }

    fun align(layout: StudioLayout, keys: Set<String>, axis: StudioAxis): StudioLayout? {
        val row = axis == StudioAxis.Row
        val cells = if (row) columns else rows
        if (keys.size !in 2..cells || layout.pins.size > capacity) return null
        val shown = arrange(layout.pins)
        fun along(pin: StudioPin) = if (row) pin.x else pin.y
        fun across(pin: StudioPin) = if (row) pin.y else pin.x
        val group = shown.filter { it.key in keys }.sortedWith(compareBy(::along, ::across))
        if (group.size != keys.size) return null
        val points = line(along(group.first()), along(group.last()), group.size, if (row) width else height, cells, layout.snap)
        val center = group.map(::across).average().toFloat()
        val moved = group.mapIndexed { i, pin ->
            if (row) position(pin, points[i], center, layout.snap) else position(pin, center, points[i], layout.snap)
        }.associateBy { it.key }
        fun unchanged(pin: StudioPin): Boolean {
            val after = moved[pin.key] ?: return true
            return abs(after.x - pin.x) * width < .01f && abs(after.y - pin.y) * height < .01f
        }
        if (!layout.snap && layout.pins.all(::unchanged)) return layout
        val next = layout.copy(pins = layout.pins.map { moved[it.key] ?: it })
        return next.takeIf { arrange(it.pins) == shown.map { pin -> moved[pin.key] ?: pin } }
    }

    private fun line(first: Float, last: Float, count: Int, length: Int, cells: Int, snap: Boolean): List<Float> {
        val steps = count - 1
        val middle = (first.toDouble() + last) / 2
        if (snap) {
            val stride = ((last - first) * cells / steps).roundToInt().coerceIn(1, (cells - 1) / steps)
            val span = stride * steps
            val start = (middle * cells - (span + 1) * .5).roundToInt().coerceIn(0, cells - 1 - span)
            return List(count) { (start + it * stride + .5f) / cells }
        }
        val span = ((last.toDouble() - first) * length).coerceIn((slot * steps).toDouble(), (length - slot).toDouble())
        val start = (middle * length - span * .5).coerceIn(slot * .5, length - slot * .5 - span)
        return List(count) { ((start + it * span / steps) / length).toFloat() }
    }

    fun arrange(pins: List<StudioPin>): List<StudioPin> {
        if (pins.size > capacity) return arrange(pins.take(capacity))
        val placed = ArrayList<StudioPin>(pins.size)
        for (pin in pins) {
            val clamped = position(pin, pin.x, pin.y, false)
            when {
                free(clamped, placed) -> placed.add(clamped)
                else -> placed.add(nearest(clamped, placed) ?: return grid(pins))
            }
        }
        return placed
    }

    private fun grid(pins: List<StudioPin>): List<StudioPin> {
        return pins.mapIndexed { i, pin -> pin.copy(x = (i % columns + .5f) / columns, y = (i / columns + .5f) / rows) }
    }

    fun dock(pins: List<StudioPin>): List<StudioPin> {
        if (pins.size > columns) return pins
        return pins.sortedBy { it.x }.mapIndexed { i, pin ->
            pin.copy(x = (i + .5f) / pins.size, y = 1f - .5f / rows)
        }
    }
}
