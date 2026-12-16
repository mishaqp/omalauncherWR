package dev.omalauncher.ui.home

import dev.omalauncher.widgets.FloatRect
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileClose
import dev.omalauncher.widgets.TileContent

internal fun HyprLayout.closeTile(slot: HyprWindow) =
    if (spec(slot).close == TileClose.Remove) remove(slot) else hide(slot)

internal fun HyprLayout.toggleFloating(slot: HyprWindow): HyprLayout {
    val tile = spec(slot)
    val offset = order.count { spec(it).floating != null } % 6
    val rect = if (tile.floating == null) FloatRect(.06f + offset * .035f, .07f + offset * .077f, .76f, .43f) else null
    return edit(slot, tile.copy(floating = rect)).copy(zoom = null)
}

internal fun adjacentDesktop(desks: Map<Int, HyprLayout>, id: String, direction: Int): Pair<Int, String>? {
    if (direction != 1 && direction != -1) return null
    val pages = desks.entries.filter { it.value.enabled }.sortedBy { it.key }
    val current = pages.indexOfFirst { it.value.id == id }
    if (current < 0) return null
    val target = pages.getOrNull(current + direction) ?: return null
    return if (target.value.order.size < HyprWindow.entries.size) target.key to target.value.id else null
}

internal fun HyprLayout.withAndroidApp(slot: HyprWindow, component: String): HyprLayout {
    val tile = spec(slot)
    return if (tile.content == TileContent.Android) edit(slot, tile.copy(value = component)) else this
}

internal fun HyprLayout.movedAndroid(from: HyprWindow, to: HyprWindow, moving: String, other: String?): HyprLayout {
    fun launcher(slot: HyprWindow) = spec(slot).takeIf { it.content == TileContent.Android && it.value.isNotBlank() }?.value
    val next = withAndroidApp(to, launcher(from) ?: moving)
    val back = launcher(to) ?: other ?: return next
    return next.withAndroidApp(from, back)
}
