package dev.omalauncher.widgets

import dev.omalauncher.appwidgets.WidgetGrid
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.withPageDesign
import org.junit.Assert.*
import org.junit.Test

class PageMeasurementsTest {
    private val shared = WidgetGrid(6, 8, 100f, 100f, 0, false)
    private val small = WidgetGrid(4, 4, 150f, 200f, 0, false)
    private val large = WidgetGrid(10, 8, 60f, 100f, 0, false)
    private val measured = PageMeasurements(1, small, mapOf(0 to shared, 1 to small, 2 to large))

    @Test fun anUnconfiguredPageUsesSharedGeometryWhenTheActivePageHasAnOverride() {
        assertSame(small, measured.active)
        assertSame(small, measured.geometry(1))
        assertSame(large, measured.geometry(2))
        assertSame(shared, measured.geometry(3))
    }

    @Test fun aFullPageSearchesEachNearbyGridWithItsOwnDimensions() {
        val pages = listOf(1, 2, 3)
        val cells = mapOf("1" to Cell(0, 0, 4, 4), "2" to Cell(0, 0, 6, 8))
        val apps = pages.associateWith { listOf(AndroidWidgetItem(it.toString(), "p/.Clock", 0, it, 1 to 1)) }
        val page = tilePageNear(1, pages, apps::getValue, 4 to 4, 4 to 4, cells::get) { number ->
            measured.geometry(number).let { it.columns to it.rows }
        }
        assertEquals(2, page)
    }

    @Test fun globalColumnChangesLeaveOnlyTheCustomMainPageAndItsFolderMembersAlone() {
        val app = Shortcut("app", 1, "app")
        val folder = Folder("folder", 1, listOf(app))
        val neighbor = Shortcut("next", 2, "next")
        val cells = Screen.entries.associateWith { mutableMapOf(
            "folder" to Cell(1, 0, 1, 1), "app" to Cell(2, 0, 1, 1), "next" to Cell(1, 0, 1, 1),
        ) }
        val style = Style().withPageDesign(1, PageDesign(columns = 4, rows = 4))
        regridCells(cells, Screen.MAIN, 6, 12, style) { mapOf(1 to listOf(folder), 2 to listOf(neighbor)) }
        assertEquals(1, cells[Screen.MAIN]?.get("folder")?.x)
        assertEquals(2, cells[Screen.MAIN]?.get("app")?.x)
        assertEquals(2, cells[Screen.MAIN]?.get("next")?.x)
        assertEquals(2, cells[Screen.COVER]?.get("folder")?.x)
        assertEquals(4, cells[Screen.COVER]?.get("app")?.x)
        assertEquals(1, cells[Screen.UNFOLDED]?.get("next")?.x)
    }

    @Test fun unfoldedSeedingUsesTheSourcePagesOwnColumnsForEachHalf() {
        val cells = seedUnfolded(
            listOf(Triple("left", 1, Cell(2, 0, 2, 1)), Triple("right", 2, Cell(4, 0, 4, 1))),
            6, 12, columnsOn = { if (it == 1) 4 else 8 },
        ) { 1 }
        assertEquals(Cell(3, 0, 3, 1), cells["left"]?.second)
        assertEquals(Cell(9, 0, 3, 1), cells["right"]?.second)
    }
}
