package dev.omalauncher.ui.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.Style
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.gridTiles
import dev.omalauncher.widgets.hasSameGridItems
import org.junit.Assert.*
import org.junit.Test

class PocoGridTest {
    @Test fun bottomShortcutNoLongerForcesFifteenRowsWhenTheUserAppliesFourBySix() {
        val page = TilePage(listOf(
            AppTile("settings", Cell(3, 0, 1, 1)), AppTile("phone", Cell(4, 0, 1, 1)),
            WidgetTile("remote.owl", Cell(0, 5, 4, 2)), AppTile("store", Cell(1, 11, 1, 1)),
            AppTile("other", Cell(1, 14, 1, 1)),
        ))
        val home = HomeLayout(6, listOf(page))
        val before = GridSnapshot(mapOf(Screen.MAIN to home), 4)
        val bounds = GridBounds(545, 996, 15, 24, false, null, 12, 9)
        assertEquals(15, bounds.actualRows(home, 4, emptyMap()))
        val plan = requireNotNull(planGrid(before, 4, 6, mapOf(Screen.MAIN to bounds), mapOf("remote.owl" to (2 to 1)), emptyMap()))
        val next = plan.after.screens.getValue(Screen.MAIN)
        assertTrue(before.hasSameGridItems(plan.after))
        assertEquals(0, plan.addedPages)
        assertEquals(4, next.columns)
        assertEquals(6, bounds.actualRows(next, plan.after.rows, emptyMap()))
        val grid = bounds.liveGrid(4, 6)
        val style = Style().with(Style.HOME_ICON_DP, 56).with(Style.HOME_ICON_PAD, 2)
        val occupied = mutableListOf<Cell>()
        for (item in next.gridTiles()) {
            val cell = requireNotNull(item.cell)
            assertFalse(occupied.any { it.overlaps(cell) })
            occupied += cell
            assertTrue(cell.right <= 4 && cell.bottom <= 6)
            if (item is AppTile) with(Density(1.5f)) {
                val r = grid.rect(cell)
                val pads = 2 * homeIconInset(r.width, r.height, style)
                val icon = homeIconFit(style, (r.width - pads).toDp(), (r.height - pads).toDp(), true)
                assertEquals(56.dp, icon.size)
            }
        }
        assertEquals(5, occupied.size)
    }
}
