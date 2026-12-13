package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Test

class RegridCellsTest {
    private val personal = Shortcut("personal", 1, "Mail")
    private val work = Shortcut("work", 1, "Mail", profile = 14L)
    private val cells = Screen.entries.associateWith {
        mutableMapOf(personal.key to Cell(0, 0, 1, 1), work.key to Cell(1, 0, 1, 1))
    }

    @Test fun coverCollisionsUseTheCoversOwnPages() {
        val unfolded = cells.getValue(Screen.UNFOLDED).toMap()
        regridCells(cells, Screen.MAIN, 12, 6) { screen ->
            val other = if (screen == Screen.COVER) work else work.copy(page = 2)
            listOf(personal, other).groupBy { it.page }
        }
        val left = Cell(0, 0, 1, 1)
        assertEquals(mapOf(personal.key to left, work.key to left), cells[Screen.MAIN])
        assertEquals(mapOf(personal.key to left), cells[Screen.COVER])
        assertEquals(unfolded, cells[Screen.UNFOLDED])
    }

    @Test fun mainCollisionsLeaveSeparateCoverPagesAlone() {
        regridCells(cells, Screen.MAIN, 12, 6) { screen ->
            val other = if (screen == Screen.MAIN) work else work.copy(page = 2)
            listOf(personal, other).groupBy { it.page }
        }
        val left = Cell(0, 0, 1, 1)
        assertEquals(mapOf(personal.key to left), cells[Screen.MAIN])
        assertEquals(mapOf(personal.key to left, work.key to left), cells[Screen.COVER])
    }

    @Test fun unfoldedColumnsOnlyChangeTheInnerGridAndHonorWidgetMinimums() {
        val widget = AndroidWidgetItem("clock", "app/.Clock", 14L, 1, 4 to 2, 3 to 2)
        val inner = cells.getValue(Screen.UNFOLDED)
        inner[widget.key] = Cell(0, 0, 4, 2)
        inner[work.key] = Cell(4, 0, 1, 1)
        val main = cells.getValue(Screen.MAIN).toMap()
        regridCells(cells, Screen.UNFOLDED, 12, 6) { screen ->
            assertEquals(Screen.UNFOLDED, screen)
            mapOf(1 to listOf(widget, personal, work))
        }
        assertEquals(mapOf(widget.key to Cell(0, 0, 3, 2)), inner)
        assertEquals(main, cells[Screen.MAIN])
        assertEquals(main, cells[Screen.COVER])
    }
}
