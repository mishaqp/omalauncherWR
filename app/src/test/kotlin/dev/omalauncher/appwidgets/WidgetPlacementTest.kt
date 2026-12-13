package dev.omalauncher.appwidgets

import dev.omalauncher.widgets.Cell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetPlacementTest {
    private val grid = WidgetGrid(6, 9, 100f, 90f, 8, false)

    @Test fun accountsForProviderPaddingWithoutEnablingMissingResizeBounds() {
        val info = WidgetDimensions(188, 80, 90, 0, 0, 0, 0, 0, true, false)
        val padded = info.withPadding(16, 12)
        assertEquals(0, padded.maxResizeWidth)
        assertEquals(0, padded.minResizeHeight)
        assertEquals(2 to 1, grid.fit(info)?.preferred)
        assertEquals(3 to 2, grid.fit(padded)?.preferred)
        assertEquals(2 to 2, grid.fit(padded)?.minimum)
    }

    @Test fun rebindClampsToTheCurrentGridWithoutDisplacingNeighbours() {
        val spans = WidgetSpans(3 to 2, 4 to 2, 5 to 2)
        val before = Cell(5, 0, 1, 1)
        assertEquals(Cell(3, 0, 3, 2), grid.restoredCell(before, spans, emptyList()))
        assertEquals(Cell(0, 0, 3, 2), grid.restoredCell(before, spans, listOf(Cell(4, 0, 1, 1))))
        assertNull(grid.restoredCell(before, spans, listOf(Cell(0, 0, 5, 9))))
        val valid = Cell(0, 2, 5, 2)
        assertEquals(valid, grid.restoredCell(valid, spans, emptyList()))
    }

    @Test fun fillsHolesWithoutTouchingOtherTiles() {
        val taken = listOf(Cell(0, 0, 4, 3), Cell(4, 0, 2, 1))
        assertEquals(Cell(4, 1, 2, 3), grid.freeCell(2 to 3, taken))
        assertNull(grid.freeCell(3 to 7, taken))
        assertNull(grid.freeCell(0 to 2, taken))
        assertNull(grid.freeCell(7 to 1, emptyList()))
    }

    @Test fun preservesOrderWhenInsertingBesideAFace() {
        val plan = widgetDestination(-1, listOf(-1, 0, 1, 2), setOf(-1, 0, 2), false)
        assertEquals(3, plan.page)
        assertEquals(listOf(-1, 3, 0, 1, 2), plan.reorder)
        assertEquals(1, widgetDestination(0, listOf(0, 1), setOf(0), true).page)
        assertEquals(1, widgetDestination(0, listOf(0), setOf(0), false).page)
        assertEquals(2, widgetDestination(2, listOf(1), emptySet(), true).page)
    }

    @Test fun usesMinimumForResizableWidgetsAndHonoursFixedAxes() {
        val horizontal = WidgetDimensions(670, 150, 210, 0, 405, 0, 7, 2, true, false)
        val spec = requireNotNull(grid.fit(horizontal))
        assertEquals(3 to 2, spec.minimum)
        assertEquals(4 to 2, spec.preferred)
        assertEquals(4 to 2, spec.maximum)
        assertNull(grid.fit(horizontal.copy(horizontal = false)))
        assertNull(grid.fit(horizontal.copy(minResizeWidth = 720)))
    }

    @Test fun rotatedGridSwapsResizeAxes() {
        val info = WidgetDimensions(180, 82, 85, 0, 395, 0, 2, 1, true, false)
        val size = requireNotNull(grid.copy(turned = true).fit(info))
        assertEquals(2 to 2, grid.copy(turned = true).fit(info.copy(height = 83))?.preferred)
        assertEquals(1 to 2, size.preferred)
        assertEquals(1 to 4, size.maximum)
        val cell = Cell(2, 5, 1, 2)
        assertEquals(Cell(2, 3, 1, 4), size.resize(cell, Cell(0, 0, 3, 7)))
    }

    @Test fun noAccidentalHorizontalPagingWhileScrollingAList() {
        assertEquals(DragAxis.Pending, dragAxis(3f, 2f, 8f))
        assertEquals(DragAxis.Vertical, dragAxis(4f, -21f, 8f))
        assertEquals(DragAxis.Horizontal, dragAxis(-30f, 5f, 8f))
    }
}
