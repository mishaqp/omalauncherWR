package dev.omalauncher.ui.home

import dev.omalauncher.widgets.DeskIcon
import dev.omalauncher.widgets.HyprLayout
import kotlin.math.abs

internal fun HyprLayout.addIcon(component: String, x: Float? = null, y: Float? = null): HyprLayout {
    if (component.isBlank()) return this
    val current = icons.firstOrNull { it.component == component }
    if (current == null && icons.size >= 24) return this
    fun occupied(px: Float, py: Float) = icons.firstOrNull {
        it !== current && abs(it.x - px) < .14f && abs(it.y - py) < .10f
    }
    if (x != null && y != null && x.isFinite() && y.isFinite()) {
        val placed = DeskIcon(component, x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        val other = occupied(placed.x, placed.y)
        if (current != null) {
            return copy(icons = icons.map {
                when (it) {
                    current -> placed
                    other -> it.copy(x = current.x, y = current.y)
                    else -> it
                }
            })
        }
        if (other == null) return copy(icons = icons + placed)
    }
    if (current != null) return this
    val points = (0 until 24).map { DeskIcon(component, (it % 4) / 3f, (it / 4) / 5f) }
    val space = points.maxBy { point ->
        icons.minOfOrNull { minOf(1f, maxOf(abs(it.x - point.x) / .16f, abs(it.y - point.y) / .12f)) } ?: 1f
    }
    return copy(icons = icons + space)
}

internal fun HyprLayout.pinDock(component: String): HyprLayout =
    if (component.isBlank() || component in dockApps || dockApps.size >= 6) this
    else copy(dockApps = dockApps + component)

internal fun HyprLayout.moveDock(component: String, target: Int): HyprLayout =
    if (component !in dockApps || target !in dockApps.indices || dockApps[target] == component) this
    else copy(dockApps = dockApps.toMutableList().apply {
        remove(component)
        add(target, component)
    })
