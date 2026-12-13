package dev.omalauncher.ui.home

import dev.omalauncher.widgets.Screen
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val MAX_STUDIO_PINS = 32
internal const val STUDIO_SLOT = 56

internal data class StudioTarget(val screen: Screen, val file: String)
internal data class StudioPin(
    val key: String, val x: Float, val y: Float, val size: Int = 40, val opacity: Int = 100, val mono: Boolean = false,
)

internal data class StudioLayout(
    val pins: List<StudioPin> = emptyList(),
    val snap: Boolean = false,
    val dock: Boolean = false,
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

internal class StudioArea(val width: Int, val height: Int, density: Float) {
    private val slot = (STUDIO_SLOT * density).roundToInt().coerceAtLeast(1)
    val columns = (width / slot).coerceIn(1, 64)
    val rows = (height / slot).coerceIn(1, 64)
    val capacity = if (width < slot || height < slot) 0 else columns * rows

    fun fitsDock(pinCount: Int) = width >= slot && rows > 1 && pinCount <= (rows - 1) * columns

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
