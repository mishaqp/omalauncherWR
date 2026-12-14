package dev.omalauncher.ui.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.DockAppearance
import dev.omalauncher.theme.Style

internal data class DockGeometry(
    val slots: List<Int>,
    val gaps: List<Int>,
    val inset: Int,
    val highlight: Int?,
    val scroll: Boolean,
) {
    val length = slots.sum() + gaps.sum() + inset * 2
}

internal fun dockIconDp(appearance: DockAppearance, index: Int, highlighted: Boolean) =
    (if (highlighted) 54.dp else 40.dp) * (appearance.scales.getOrElse(index) { 100 } / 100f)

internal fun dockGeometry(
    length: Int,
    density: Density,
    count: Int,
    appearance: DockAppearance,
    iconScale: Int = Style.DOCK_ICONS.scale.default,
): DockGeometry = with(density) {
    require(count in 1..MAX_DOCK_ITEMS)
    val middle = count / 2
    val highlight = middle.takeIf { appearance.center && count % 2 == 1 }
    val inset = if (appearance.preset == "classic") 0 else 10.dp.roundToPx().coerceAtMost(length / 4)
    val gaps = MutableList(count - 1) { index ->
        val after = index + 1
        val group = if (after in appearance.after) appearance.extra else 0
        val center = if (appearance.center && count % 2 == 0 && after == middle) 20 else 0
        (appearance.gap.coerceAtLeast(0) + group + center).dp.roundToPx()
    }
    val available = length - gaps.sum() - 2 * inset
    val slots = if (appearance.gap < 0) {
        val share = available / count
        val span = if (share < 48.dp.roundToPx()) DockHeight.roundToPx() else minOf(share, 72.dp.roundToPx())
        List(count) { span }
    } else {
        List(count) { index ->
            val icon = dockIconDp(appearance, index, highlight == index) * (iconScale / 100f)
            icon.coerceIn(48.dp, DockHeight).roundToPx()
        }
    }
    val remaining = available - slots.sum()
    if (appearance.align == "spread" && remaining > 0 && gaps.isNotEmpty()) {
        for (i in gaps.indices) gaps[i] += remaining / gaps.size + if (i < remaining % gaps.size) 1 else 0
    }
    DockGeometry(slots, gaps, inset, highlight, scroll = remaining < 0)
}
