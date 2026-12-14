package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntRect
import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.withPageDesign
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PageGridsTest {
    private val none = GridPad(0, 0, 0, 0)
    private val area = GridArea(400, 800, 1, false, null, 0, 0, null, null, 16)
    private val base = Style().with(Style.ROWS, 6)
    private val custom = base.withPageDesign(1, PageDesign(columns = 4, rows = 8))
        .withPageDesign(2, PageDesign(columns = 8, rows = 0))
    private val widget = AndroidWidgetItem("clock", "app/.Clock", 0, 1, 2 to 2)
    private val info = WidgetDimensions(150, 260, 120, 240, 0, 0, 0, 0, true, true)

    private fun grids(
        style: Style = custom,
        screen: Screen = Screen.MAIN,
        frame: GridArea = area,
        items: Map<HomeItem, Cell> = emptyMap(),
        clear: (Int) -> GridPad = { none },
        portrait: (Int, Int) -> Int? = { _, _ -> null },
    ): PageGrids {
        val pages = listOf(listOf(0)) + (1..4).toList().chunked(frame.per) + listOf(listOf(5))
        val faces = setOf(0, 5)
        val inputs = frame.pageGridInputs(pages, faces, screen, style, 6, clear,
            { page -> items.keys.filter { it.page == page } },
            { key -> items.entries.find { it.key.key == key }?.value }, mapOf(widget.key to info))
        return frame.grids(inputs, faces, portrait)
    }

    @Test fun customPagesKeepTheirOwnOccupiedRowsAndWidthsWhileUnmodifiedPagesShareTheGlobalGrid() {
        val saved = mapOf<HomeItem, Cell>(
            Shortcut("a", 1, "") to Cell(5, 9, 3, 5),
            Shortcut("b", 3, "") to Cell(1, 6, 1, 1),
        )
        val pages = grids(items = saved)
        assertEquals(6, pages[1].cols)
        assertEquals(10, pages[1].rows)
        assertEquals(8, pages[2].cols)
        assertEquals(16, pages[2].rows)
        assertEquals(7, pages[3].rows)
        assertSame(pages[3], pages[4])
        val unchanged = grids(base, items = saved)
        assertSame(unchanged[1], unchanged[3])
        assertEquals(10, unchanged[3].rows)
    }

    @Test fun adjacentPageBoundsUseTheSpaceLeftByTheirOwnBars() {
        val pages = grids(clear = { if (it == 1) GridPad(20, 10, 20, 150) else none })
        val left = pages[1]
        assertEquals(IntRect(20, 10, 380, 650), left.rect(Cell(0, 0, 4, 8)))
        assertEquals(360, area.bounds(left, null).width)
        assertEquals(640, area.bounds(left, null).height)
        assertEquals(IntRect(0, 0, 400, 800), pages[2].rect(Cell(0, 0, 8, 16)))
        assertEquals(4, pages.widgets.getValue(1).columns)
        assertEquals(6, pages.widgets.getValue(0).columns)
    }

    @Test fun twoPagesHaveIndependentCellSizesAndOneFullWidthFace() {
        val pages = grids(custom.withPageDesign(5, PageDesign(columns = 9, rows = 10)), frame = area.copy(width = 800, per = 2))
        val at = Offset(560f, 90f)
        val side = pages.side(listOf(1, 2), at)
        assertEquals(1, side)
        val right = pages[2]
        assertEquals(3, right.colLine(right.local(at, side)))
        assertEquals(400, right.width)
        assertEquals(400, pages[1].width)
        assertEquals(800, pages[5].width)
        assertEquals(6, pages[5].cols)
        assertEquals(0, pages.side(listOf(5), at))
        for (screen in listOf(Screen.COVER, Screen.UNFOLDED)) {
            val alternate = grids(screen = screen)
            assertEquals(6, alternate[1].cols)
            assertSame(alternate[1], alternate[2])
        }
    }

    @Test fun landscapeReadsTheAutomaticHeightForThatPageOnly() {
        val pages = grids(frame = area.copy(width = 800, height = 400, turned = true),
            portrait = { page, cols -> if (page == 2 && cols == 8) 12 else 18 })
        assertEquals(8, pages[1].rows)
        assertEquals(12, pages[2].rows)
        assertEquals(IntRect(0, 0, 800, 400), pages[2].rect(Cell(0, 0, 8, 12)))
        assertEquals(6, pages[3].rows)
    }

    @Test fun widgetMinimumsAreScopedToTheHostingPage() {
        val pages = grids(custom.withPageDesign(2, PageDesign(columns = 4, rows = 8)),
            items = mapOf(widget to Cell(0, 0, 2, 2)))
        assertEquals(6, pages[1].rows)
        assertEquals(8, pages[2].rows)
        assertEquals(2 to 2, pages[1].widgetGrid.fit(info)?.minimum)
        assertEquals(2 to 3, pages[2].widgetGrid.fit(info)?.minimum)
    }

    @Test fun crossPageDropKeepsTheFingerAnchoredAndAdaptsToTheDestinationProviderMinimum() {
        val pages = grids()
        val source = pages[1]
        val destination = pages[2]
        val app = Shortcut("app", 1, "")
        assertEquals(Cell(3, 5, 1, 1), destination.dragCell(app, Cell(0, 0, 1, 1), source, null,
            Offset(175f, 275f), Offset(50f, 50f)))
        val cell = Cell(0, 0, 2, 2)
        assertEquals(Cell(2, 4, 3, 5), destination.dragCell(widget, cell, source, info,
            Offset(175f, 325f), Offset(100f, 100f)))
        assertNull(destination.dragCell(widget, cell, source, info.copy(minResizeWidth = 401),
            Offset(175f, 325f), Offset(100f, 100f)))
        val large = WidgetItem(WidgetSpec(File("wide.owl"), "wide", 2, 0, null, minSize = 5 to 2))
        assertNull(source.transferredCell(large, Cell(0, 0, 6, 3), null))
        assertNull(source.transferredCell(widget, Cell(0, 0, 6, 3), null))
        assertEquals(Cell(1, 2, 1, 1), source.transferredCell(app, Cell(1, 2, 2, 3), null))
    }
}
