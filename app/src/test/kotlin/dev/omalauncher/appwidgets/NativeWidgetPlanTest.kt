package dev.omalauncher.appwidgets

import dev.omalauncher.widgets.Cell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
