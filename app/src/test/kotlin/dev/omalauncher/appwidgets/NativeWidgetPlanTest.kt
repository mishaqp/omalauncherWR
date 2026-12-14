package dev.omalauncher.appwidgets

import dev.omalauncher.widgets.Cell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class NativeWidgetPlanTest {
    private val grid = WidgetGrid(6, 6, 100f, 100f, 0, false)
    private val info = WidgetDimensions(400, 200, 200, 100, 500, 300, 4, 2, true, true)

    @Test fun prefersProviderSizeThenShrinksOnlyUnspecifiedAxes() {
        val taken = listOf(Cell(3, 0, 3, 6))
        assertEquals(Cell(0, 0, 4, 2), planNativeWidget(grid, info, emptyList()))
        assertEquals(Cell(0, 0, 3, 2), planNativeWidget(grid, info, taken))
        assertNull(planNativeWidget(grid, info, taken, w = 4))
        assertNull(planNativeWidget(grid, info, taken, x = 2, y = 0))
        assertNull(planNativeWidget(grid, info, listOf(Cell(0, 0, 6, 6))))
    }

    @Test fun everySuggestionFitsAndLeavesOccupiedCellsIntact() {
        for (columns in 4..12) for (rows in 4..20) for (turned in listOf(false, true)) {
            val page = grid.copy(columns = columns, rows = rows, turned = turned)
            val bounds = page.fit(info) ?: continue
            val used = listOf(Cell(0, 0, columns, 2), Cell(0, 2, 1, rows - 2))
            val cell = planNativeWidget(page, info, used) ?: continue
            assertFalse(used.any(cell::overlaps))
            assertTrue(cell.x >= 0 && cell.y >= 0 && cell.right <= columns && cell.bottom <= rows)
            assertTrue(cell.w in bounds.minimum.first..bounds.maximum.first)
            assertTrue(cell.h in bounds.minimum.second..bounds.maximum.second)
            assertEquals(cell, planNativeWidget(page, info, used, null, cell.x, cell.y, cell.w, cell.h))
        }
    }

    @Test fun movingAndResizingRespectsExplicitInputsFixedAxesAndRotation() {
        val old = Cell(1, 3, 3, 2)
        assertEquals(Cell(1, 3, 5, 2), planNativeWidget(grid, info, emptyList(), old, w = 5))
        assertEquals(Cell(0, 0, 3, 2), planNativeWidget(grid, info, listOf(old), old))
        assertEquals(Cell(2, 1, 3, 2), planNativeWidget(grid, info, emptyList(), old, 2, 1))
        assertNull(planNativeWidget(grid, info, emptyList(), x = 2))
        assertNull(planNativeWidget(grid, info, emptyList(), x = Int.MAX_VALUE, y = 1))
        assertNull(planNativeWidget(grid, info, emptyList(), w = 6))
        assertNull(planNativeWidget(grid, info, emptyList(), w = 1))
        val fixed = info.copy(vertical = false)
        assertNull(planNativeWidget(grid, fixed, emptyList(), h = 1))
        assertEquals(Cell(0, 0, 2, 4), planNativeWidget(grid.copy(turned = true), fixed, emptyList()))
    }
}
