package dev.omalauncher.ui.home

import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FacePage
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.gridIdentity
import dev.omalauncher.widgets.hasSameGridItems
import org.junit.Assert.*
import org.junit.Test

class GridPlanTest {
    private val bounds = GridBounds(545, 996, 15, 16, false, null)
    private val widget = AndroidWidgetTile("native:12345678-1234-1234-abcd-0123456789ab", "clock/.Clock", 0, Cell(0, 7, 3, 3))
    private val clock = WidgetDimensions(384, 171, 120, 110, 0, 0, 0, 0, true, true)
    private val timer = WidgetTile("timer.owl", Cell(0, 13, 3, 2))
    private val page = TilePage(listOf(WidgetTile("weather.owl", Cell(0, 0, 2, 5)), AppTile("phone", Cell(2, 0, 1, 1)),
        AppTile("settings", Cell(3, 0, 1, 1)), AppTile("store", Cell(2, 6, 1, 1)), widget, WidgetTile("linux.owl", Cell(0, 11, 4, 2)), timer))
    private val home = HomeLayout(4, listOf(FacePage("left.owl"), page, FacePage("right.owl")))
    private val before = GridSnapshot(mapOf(Screen.MAIN to home), 4)
    private val specs = mapOf("timer.owl" to (2 to 1), "weather.owl" to (2 to 2), "linux.owl" to (3 to 1))

    @Test fun sameRequestedCountStillRepairsTheFifteenRowDesktop() {
        val plan = planGrid(before, 4, 4, mapOf(Screen.MAIN to bounds), specs, mapOf(widget.key to clock))!!
        assertEquals(4, plan.heights[Screen.MAIN])
        assertEquals(15, bounds.actualRows(home, 4, mapOf(widget.key to clock)))
        assertTrue(before.hasSameGridItems(plan.after))
        val next = plan.after.screens.getValue(Screen.MAIN)
        assertEquals(home.pages[0], next.pages[0])
        assertEquals(home.pages[2], next.pages[2])
        val tiles = next.pages.filterIsInstance<TilePage>().flatMap { it.tiles }
        assertEquals(page.tiles.size, tiles.size)
        assertTrue(tiles.all { it.cell!!.bottom <= 4 && it.cell!!.right <= 4 })
        val native = tiles.filterIsInstance<AndroidWidgetTile>().single()
        assertEquals(widget.gridIdentity(), native.gridIdentity())
        val rect = Grid(545, 996, 15, GridPad(0,0,0,0), 4, requestedRows = 4).rect(native.cell!!)
        assertTrue(rect.width >= 120 && rect.height >= 110)
        assertTrue(plan.moved > 0 && plan.resized > 0)
        assertEquals(15, timer.cell!!.bottom)
    }

    @Test fun refusesImpossibleNativeSizeAndPreservesUnknownBindings() {
        assertNull(planGrid(before, 4, 4, mapOf(Screen.MAIN to bounds), specs, mapOf(widget.key to clock.copy(minResizeWidth = 1000))))
        val proposal = planGrid(before, 4, 4, mapOf(Screen.MAIN to bounds), specs, emptyMap())!!
        val native = proposal.after.screens.getValue(Screen.MAIN).pages.filterIsInstance<TilePage>()
            .flatMap { it.tiles }.filterIsInstance<AndroidWidgetTile>().single()
        assertEquals(3 to 3, native.cell!!.let { it.w to it.h })
    }

    @Test fun autoKeepsUsedRowsAndDoesNotTouchIndependentScreens() {
        val screens = mapOf(Screen.MAIN to home, Screen.COVER to home, Screen.UNFOLDED to home.copy(columns = 9))
        val plan = planGrid(GridSnapshot(screens, 4), 6, 0, mapOf(Screen.MAIN to bounds, Screen.COVER to bounds), specs, emptyMap())!!
        assertEquals(15, plan.heights[Screen.MAIN])
        assertEquals(0, plan.after.rows)
        assertEquals(6, plan.after.screens[Screen.COVER]!!.columns)
        assertEquals(screens[Screen.UNFOLDED], plan.after.screens[Screen.UNFOLDED])
    }

    @Test fun autoRechecksTheBottomRowAfterMovingAnIconOutOfADeletedColumn() {
        val page = TilePage(listOf(AppTile("mail", Cell(5, 14, 1, 1))))
        val source = GridSnapshot(mapOf(Screen.MAIN to HomeLayout(6, listOf(page))), 15)
        val result = planGrid(source, 4, 0, mapOf(Screen.MAIN to bounds), emptyMap(), emptyMap())!!
        assertEquals(7, result.heights[Screen.MAIN])
        assertEquals(Cell(0, 0, 1, 1), (result.after.screens[Screen.MAIN]!!.pages.single() as TilePage).tiles.single().cell)
    }

    @Test fun undoCannotReplaceBindingsOrLoseFolderMembershipEvenWithTheSameCount() {
        val folder = FolderTile("Work", listOf("one", "two"), Cell(1, 1, 1, 1))
        fun snapshot(tile: FolderTile, android: AndroidWidgetTile) = GridSnapshot(mapOf(
            Screen.MAIN to HomeLayout(4, listOf(TilePage(listOf(tile, android))))), 5)
        val start = snapshot(folder, widget)
        assertTrue(start.hasSameGridItems(snapshot(folder.copy(cell = Cell(3, 3, 1, 1)), widget)))
        assertFalse(start.hasSameGridItems(snapshot(folder.copy(apps = listOf("two", "one")), widget)))
        assertFalse(start.hasSameGridItems(snapshot(folder, widget.copy(profile = 1))))
        assertFalse(start.hasSameGridItems(snapshot(folder, widget.copy(provider = "clock/.Other"))))
    }
}
