package dev.omalauncher.ui.home

import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.Style
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Shortcut
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeGridDensityTest {
    private val none = GridPad(0, 0, 0, 0)

    @Test fun automaticRowsStillUseTheOldSquareCellsAndPortraitCache() {
        val grid = Grid(360, 720, 8, none, 6)
        assertEquals(11, grid.rows)
        assertEquals(368f / 6, grid.cellW, 0.001f)
        assertEquals(728f / 11, grid.cellH, 0.001f)
        assertEquals(8, grid.gapX)
        assertEquals(8, grid.gapY)
        assertEquals(11, Grid(660, 360, 8, none, 6, turned = true, portraitRows = grid.rows).rows)
        assertEquals(14, Grid(660, 360, 8, none, 6, turned = true, portraitRows = grid.rows, requestedRows = 14).rows)
    }

    @Test fun fewerRowsNeverClipOrRelocateAPreviouslyPlacedAndroidWidget() {
        val widget = AndroidWidgetItem("widget", "app/.Clock", 0L, 3, 3 to 4, 2 to 2)
        val cell = Cell(2, 8, 3, 4)
        val used = occupiedRows(widget, cell)
        val grid = Grid(360, 720, 6, none, 6, used = used, requestedRows = 4)
        assertEquals(12, grid.rows)
        assertEquals(cell, grid.fit(cell, widget))
        assertEquals(720, grid.rect(widget, cell).bottom)
        assertEquals(12, grid.widgetGrid.rows)
        val turned = Grid(720, 360, 6, none, 6, turned = true, used = cell.bottom, requestedRows = 4)
        assertEquals(cell, turned.fit(cell, widget))
        assertEquals(grid.rect(cell).height, turned.rect(cell).width)
        assertEquals(grid.rect(cell).width, turned.rect(cell).height)
    }

    @Test fun restoringAWidgetReservesItsHeightButOldShortcutsOnlyUseOneRow() {
        val widget = AndroidWidgetItem("widget", "app/.Clock", 0L, 3, 3 to 7, 2 to 2)
        assertEquals(7, occupiedRows(widget, null))
        assertEquals(3, occupiedRows(Shortcut("shortcut", 1, "Clock"), Cell(2, 2, 2, 7)))
    }

    @Test fun denseRowsRespectTheProvidersMinimumOnThePhysicalRowAxis() {
        val fixed = dev.omalauncher.appwidgets.WidgetDimensions(280, 300, 160, 170, 0, 0, 0, 0, false, false)
        val resizable = fixed.copy(horizontal = true, vertical = true)
        val cell = Cell(0, 0, 2, 2)
        for (turned in listOf(false, true)) {
            val w = if (turned) 1960 else 1200
            val h = if (turned) 1200 else 1960
            fun grid(info: dev.omalauncher.appwidgets.WidgetDimensions, used: Int = 2, rows: Int = 20) =
                Grid(w, h, 20, none, 6, turned, used = used, requestedRows = rows, minCell = 48,
                    rowMinimums = listOf(2 to info.minimumRowPixels(turned)))
            val constrained = grid(fixed)
            assertEquals(if (turned) 13 else 12, constrained.rows)
            assertTrue(constrained.rect(cell).height >= fixed.height)
            assertTrue(constrained.rect(cell).width >= fixed.width)
            assertEquals(20, grid(resizable).rows)
            assertEquals(18, grid(fixed, used = 18).rows)
            assertEquals(10, grid(fixed, rows = 10).rows)
            assertEquals(Grid(w, h, 20, none, 6, turned).rows, grid(fixed, rows = 0).rows)
        }
    }

    @Test fun narrowGridLeavesRoomForIconsInBothOrientations() {
        val pad = GridPad(48, 48, 48, 48)
        val style = Style().with(Style.HOME_ICONS.scale, 50)
        for (turned in listOf(false, true)) {
            val grid = Grid(240, 500, 24, pad, 12, turned = turned, requestedRows = 20)
            for (x in 0 until 12) for (y in 0 until 20) {
                val cell = grid.rect(Cell(x, y, 1, 1))
                val inset = iconInset(cell.width, cell.height, 4)
                val width = (cell.width - inset * 2).dp
                val height = (cell.height - inset * 2).dp
                assertTrue(Style.HOME_ICONS.fit(style, width, height, 18.dp).size >= 1.dp)
            }
        }
        assertEquals(4, iconInset(52, 48, 4))
    }

    @Test fun previewLimitsSpacingBeforeDistributingTheRemainingWidth() {
        for (width in listOf(96, 144, 240)) {
            val row = width - 2 * iconInset(width, Int.MAX_VALUE, 48)
            val gap = minOf(24, gridGapLimit(row, 12, 16))
            val tile = (row - gap * 11) / 12
            assertTrue(tile - iconInset(tile, tile, 4) * 2 > 0)
        }
    }

    @Test fun tightGridsClampGapsAndReportTheSameGeometryToAndroidWidgets() {
        val pad = GridPad(48, 48, 48, 48)
        for (turned in listOf(false, true)) {
            val grid = Grid(320, 500, 24, pad, 12, turned = turned, requestedRows = 20)
            assertTrue(grid.gapX in 1 until 24)
            assertEquals(grid.gapX, grid.gapY)
            assertEquals(grid.gapX, grid.widgetGrid.gapX)
            assertEquals(grid.gapY, grid.widgetGrid.gapY)
            assertEquals(grid.cellW, grid.widgetGrid.cellW, 0f)
            assertEquals(grid.cellH, grid.widgetGrid.cellH, 0f)
            val last = grid.rect(Cell(11, 19, 1, 1))
            assertTrue(last.width > 0 && last.height > 0)
            assertEquals(320 - 48, last.right)
            assertEquals(500 - 48, last.bottom)
        }
    }
}
