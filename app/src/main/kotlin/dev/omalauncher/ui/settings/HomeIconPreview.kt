package dev.omalauncher.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntRect
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.home.MeasuredGrid
import dev.omalauncher.ui.home.ShortcutTileContent
import dev.omalauncher.ui.home.familiarApps
import dev.omalauncher.ui.home.homeIconFit
import dev.omalauncher.ui.home.homeIconInset
import dev.omalauncher.ui.home.icons
import dev.omalauncher.ui.home.tileFrame
import dev.omalauncher.widgets.Cell
import kotlin.math.roundToInt

internal fun MeasuredGrid.homeIconCells(): List<IntRect> {
    val grid = bounds.liveGrid(columns, rows)
    return List(minOf(4, if (bounds.turned) rows else columns)) { i ->
        grid.rect(if (bounds.turned) Cell(0, i, 1, 1) else Cell(i, 0, 1, 1))
    }
}

@Composable
internal fun HomeIconPreview(runtime: Runtime) {
    val measured = runtime.measuredGrids[runtime.widgets.layout.screen]
    val caption = Mono.copy(color = Palette.muted, fontSize = TextSize.Small)
    if (measured == null) {
        BasicText(stringResource(R.string.grid_reflow_unavailable), style = caption)
        return
    }
    val cells = remember(measured) { measured.homeIconCells() }
    val first = cells.firstOrNull() ?: return
    val apps by remember(runtime) { derivedStateOf { familiarApps(runtime, 4) } }
    val mono = LauncherStyle.monochromeIcons
    val density = LocalDensity.current
    val style = LauncherStyle.style
    val size = with(density) {
        val pads = 2 * homeIconInset(first.width, first.height, style)
        homeIconFit(style, (first.width - pads).toDp(), (first.height - pads).toDp(), LauncherStyle.bareAppIcons).size
    }
    BasicText(stringResource(R.string.grid_reflow_live, measured.columns, measured.rows), style = caption)
    BasicText(stringResource(R.string.icon_custom_scale) + "  ${size.value.roundToInt()} dp", style = caption)
    val gap = cells.getOrNull(1)?.let { it.left - first.right } ?: 0
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(with(density) { gap.toDp() }),
    ) {
        for ((i, cell) in cells.withIndex()) {
            val app = apps.getOrNull(i)
            val bounds = with(density) { Modifier.size(cell.width.toDp(), cell.height.toDp()) }
            ShortcutTileContent(
                app?.label ?: stringResource(R.string.style_preview_app),
                app?.icons(runtime)?.let { if (mono) it.second else it.first },
                bounds.tileFrame(focused = false),
            )
        }
    }
}
