package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GridSpacingTest {
    private val none = GridPad(0, 0, 0, 0)
    private val bounds = GridBounds(400, 600, 8, 16, false, null, gapX = 32, gapY = 4)
    private val first = Cell(0, 0, 1, 1)

    @Test fun physicalGapsFollowEachAxisAndKeepTheLastCellInsideTheScreen() {
        for (turned in listOf(false, true)) {
            val grid = bounds.copy(turned = turned).grid(4, 6, 0)
            val a = grid.rect(first)
            val b = grid.rect(Cell(1, 1, 1, 1))
            assertEquals(32, b.left - a.right)
            assertEquals(4, b.top - a.bottom)
            val last = grid.rect(Cell(3, 5, 1, 1))
            assertEquals(400, last.right)
            assertEquals(600, last.bottom)
            assertEquals(grid.gapX, grid.widgetGrid.gapX)
            assertEquals(grid.gapY, grid.widgetGrid.gapY)
            val (w, h) = grid.widgetGrid.tilePx(1 to 1)
            assertTrue(w in a.width - 1..a.width && h in a.height - 1..a.height)
        }
    }

    @Test fun dragUsesEachCellCenterEvenWithUnequalInsetsOrWhenTurned() {
        val pad = GridPad(11, 12, 9, 8)
        for (turned in listOf(false, true)) {
            val grid = Grid(420, 620, 8, pad, 4, turned, requestedRows = 6, requestedGapX = 32, requestedGapY = 4)
            val c = grid.rect(Cell(2, 3, 1, 1)).center
            val topLeft = Offset(c.x - 2f, c.y - 2f)
            val bottomRight = Offset(c.x + 2f, c.y + 2f)
            assertEquals(2, grid.colLine(topLeft))
            assertEquals(3, grid.rowLine(topLeft))
            assertEquals(3, grid.colLine(bottomRight))
            assertEquals(4, grid.rowLine(bottomRight))
        }
    }

    @Test fun independentGapsAreBoundedForTinyScreensAndCanInheritOneAxis() {
        val inherited = Grid(240, 720, 24, none, 12, requestedRows = 8)
        assertEquals(5, inherited.gapX)
        assertEquals(5, inherited.gapY)
        val vertical = Grid(240, 720, 24, none, 12, requestedRows = 8, requestedGapY = 32)
        assertEquals(inherited.gapX, vertical.gapX)
        assertEquals(32, vertical.gapY)
        val dense = Grid(240, 720, 24, none, 12, requestedRows = 8, requestedGapX = 120, requestedGapY = 0)
        assertEquals(15, dense.rect(first).width)
        assertEquals(90, dense.rect(first).height)
    }

    @Test fun exactSixCellWidgetsDoNotGetRoundedUpToSeven() {
        val full = WidgetDimensions(545, 996, 0, 0, 0, 0, 0, 0, false, false)
        val grid = Grid(545, 996, 6, none, 6, requestedRows = 6, requestedGapX = 8, requestedGapY = 8)
        val placement = grid.widgetGrid
        assertEquals(6 to 6, placement.fit(full)?.minimum)
        assertEquals(545 to 996, placement.tilePx(6 to 6))
        assertEquals(null, placement.fit(full.copy(width = 546)))
        assertEquals(null, placement.fit(full.copy(height = 997)))
        val max = full.copy(minResizeWidth = 1, minResizeHeight = 1, maxResizeWidth = 545, maxResizeHeight = 996, horizontal = true, vertical = true)
        assertEquals(6 to 6, placement.fit(max)?.maximum)
        assertEquals(5 to 5, placement.fit(max.copy(maxResizeWidth = 544, maxResizeHeight = 995))?.maximum)
    }

    @Test fun androidWidgetMinimumsUseThePhysicalRowAxis() {
        val row = listOf(1 to 94)
        for (turned in listOf(false, true)) {
            val area = if (!turned) bounds else bounds.copy(width = 600, height = 400, turned = true, gapX = 4, gapY = 32)
            val model = area.grid(4, 6, 1, row)
            assertEquals(6, model.rows)
            val constrained = area.copy(gapX = 32, gapY = 32).grid(4, 6, 1, row)
            assertEquals(6, constrained.rows)
            assertEquals(7, if (turned) constrained.gapX else constrained.gapY)
            assertEquals(32, if (turned) constrained.gapY else constrained.gapX)
        }
    }

    @Test fun largeCustomGapsRespectExistingWidgetSpansWithoutConstrainingFuturePlans() {
        for (turned in listOf(false, true)) {
            val width = if (turned) 600 else 400
            val height = if (turned) 400 else 600
            val grid = Grid(width, height, 8, none, 4, turned, used = 6, requestedRows = 6, requestedGapX = 32, requestedGapY = 32,
                columnMinimums = listOf(2 to 190), rowMinimums = listOf(1 to 95))
            val tile = Cell(0, 0, 2, 1)
            assertEquals(6, grid.rows)
            val rect = grid.rect(tile)
            assertEquals(190, if (turned) rect.height else rect.width)
            assertEquals(95, if (turned) rect.width else rect.height)
            assertEquals(20, if (turned) grid.gapY else grid.gapX)
            assertEquals(6, if (turned) grid.gapX else grid.gapY)
            val bounds = GridBounds(width, height, 8, 16, turned, null, 32, 32, grid.gapX, grid.gapY)
            assertEquals(grid.rect(tile), bounds.liveGrid(4, 6).rect(tile))
            val fresh = bounds.grid(4, 6, 0)
            assertEquals(32, fresh.gapX)
            assertEquals(32, fresh.gapY)
        }
    }

    @Test fun planForFormerFifteenRowHomePreservesAppsAndFitsAndroidWidgets() {
        val tile = AndroidWidgetTile("native:12345678-1234-1234-abcd-0123456789ab", "clock/.Clock", 0, first)
        val list = listOf(tile, AppTile("phone", Cell(4, 0, 1, 1)), AppTile("store", Cell(1, 11, 1, 1)), AppTile("other", Cell(1, 14, 1, 1)))
        val home = HomeLayout(6, listOf(TilePage(list)))
        val dims = WidgetDimensions(85, 87, 0, 0, 0, 0, 0, 0, false, false)
        val before = GridSnapshot(mapOf(Screen.MAIN to home), 6)
        val devices = mapOf(tile.key to dims)
        assertEquals(15, bounds.actualRows(home, 6, devices))
        val plan = planGrid(before, 4, 6, mapOf(Screen.MAIN to bounds), emptyMap(), devices)!!
        val result = plan.after.screens.getValue(Screen.MAIN)
        val grid = bounds.grid(4, 6, 0)
        assertEquals(6, bounds.actualRows(result, 6, devices))
        assertEquals(4, result.columns)
        val tiles = (result.pages.single() as TilePage).tiles
        assertEquals(list.size, tiles.size)
        val widget = tiles.filterIsInstance<AndroidWidgetTile>().single().cell!!
        assertEquals(2 to 1, widget.w to widget.h)
        assertTrue(grid.rect(widget).width >= dims.width && grid.rect(widget).height >= dims.height)
        assertTrue(tiles.all { it.cell!!.bottom <= 6 && it.cell!!.right <= 4 })
        assertTrue(grid.rect(first).height > bounds.grid(6, 6, 15).rect(first).height)
    }

    @Test fun folderPreservesIndependentGapsAndMinimumHitArea() {
        val folder = FolderGeometry(400, 600, 90f, 90f, 32, 4, Density(1f), none, 4)
        val a = folder.app(0)
        val b = folder.app(3)
        assertEquals(32, b.left - a.right)
        assertEquals(4, b.top - a.bottom)
        assertTrue(a.width >= 48 && a.height >= 48)
    }

    @Test fun folderLimitsEachGapOnlyByItsOwnAxis() {
        for ((width, height) in listOf(60 to 90, 90 to 60)) {
            val folder = FolderGeometry(400, 600, width.toFloat(), height.toFloat(), 32, 4, Density(1f), none, 32)
            val a = folder.app(0)
            val b = folder.app(3)
            assertEquals(minOf(32, width - 48), b.left - a.right)
            assertEquals(minOf(32, height - 48), b.top - a.bottom)
            assertTrue(a.width >= 48 && a.height >= 48)
        }
    }

    @Test fun tallShortcutMenusStayInsideTheGridIncludingAtTheEdgesInLandscape() {
        val pad = GridPad(32, 24, 16, 84)
        val grid = Grid(648, 372, 8, pad, 4, turned = true, requestedRows = 6, requestedGapY = 32)
        val size = IntSize(218, 198)
        for (x in 0 until 4) for (y in 0 until 6) {
            val tile = grid.rect(Cell(x, y, 1, 1))
            val bar = grid.actionRect(tile, size, 8, 28)
            assertEquals(size, bar.size)
            assertTrue(bar.left >= pad.left && bar.right <= grid.width - pad.right)
            assertTrue(bar.top >= pad.top && bar.bottom <= grid.height - pad.bottom)
        }
    }

    @Test fun folderMenusCanScrollWithinTheSafeAreaInLandscape() {
        val pad = GridPad(32, 24, 16, 84)
        val folder = FolderGeometry(648, 372, 90f, 60f, 32, 9, Density(1f), pad, 12)
        val size = folder.actionSpace
        assertEquals(IntSize(600, 264), size)
        for (index in 0 until 9) {
            val pos = folder.actionsAt(index, size)
            assertEquals(pad.left, pos.x)
            assertEquals(pad.top, pos.y)
        }
    }

    @Test fun shortEditBarStaysClearOfTheSelectedTileIfThereIsRoom() {
        val grid = Grid(400, 600, 8, none, 4, requestedRows = 6, requestedGapY = 32)
        val size = IntSize(200, 48)
        val top = grid.rect(first)
        val bottom = grid.rect(Cell(3, 5, 1, 1))
        assertEquals(top.bottom + 8, grid.actionRect(top, size, 8, 28).top)
        assertEquals(bottom.top - 8, grid.actionRect(bottom, size, 8, 28).bottom)
    }
}
