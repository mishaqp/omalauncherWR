package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.OwlKind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class TileDestinationTest {
    private fun face(page: Int) = WidgetItem(WidgetSpec(File("$page.owl"), "TOJI", page, 0, null, kind = OwlKind.Face))
    private fun pin(page: Int) = Shortcut("app:$page", page, "App")

    private fun destination(
        source: Int,
        items: List<HomeItem>,
        size: Pair<Int, Int> = 1 to 1,
        cells: Map<String, Cell> = emptyMap(),
    ): Int {
        val pages = items.groupBy { it.page }
        return tilePageNear(source, pages.keys.sorted(), { pages[it].orEmpty() }, size, 4 to 4, cells::get)
    }

    @Test fun aFaceOnTheRightUsesItsNearestGridInsteadOfPageOne() {
        assertEquals(5, destination(6, listOf(pin(1), pin(5), face(6))))
    }

    @Test fun preferTheGridOnTheRightAtEqualDistanceAndSkipOtherFaces() {
        assertEquals(9, destination(2, listOf(pin(1), face(2), pin(9))))
        assertEquals(1, destination(2, listOf(pin(1), face(2), face(3), pin(4))))
        assertEquals(4, destination(-1, listOf(face(-1), face(0), face(1), pin(4))))
    }

    @Test fun onlyFacesNeedANewGridWithoutReorderingAnything() {
        assertEquals(1, destination(-1, listOf(face(-1), face(0))))
        assertEquals(4, destination(2, listOf(face(1), face(2), face(3))))
    }

    @Test fun aPinAndAWideWidgetCanNeedDifferentPagesWithoutChangingExistingCells() {
        val items = listOf(pin(1), face(2), pin(3))
        val cells = mapOf(pin(3).key to Cell(1, 1, 1, 1))
        assertEquals(3, destination(2, items, cells = cells))
        assertEquals(1, destination(2, items, 3 to 3, cells))
        assertEquals(4, destination(2, items, 4 to 4, cells))
    }

    @Test fun skipAnOccupiedGridEvenWhenThereIsNoFreeCellForAPin() {
        val tile = WidgetItem(WidgetSpec(File("wide.owl"), "Wide", 1, 0, null, size = 4 to 4))
        val items = listOf(face(0), tile, pin(3))
        assertEquals(3, destination(0, items))
        assertEquals(3, destination(0, items, cells = mapOf(tile.key to Cell(0, 0, 4, 4))))
    }

    @Test fun aFullSelectedPagePinsToTheNearestPageWithSpace() {
        val full = WidgetItem(WidgetSpec(File("wide.owl"), "Wide", 2, 0, null, size = 4 to 4))
        val cells = mapOf(full.key to Cell(0, 0, 4, 4))
        assertEquals(1, destination(2, listOf(pin(1), full), cells = cells))
        assertEquals(3, destination(2, listOf(pin(1), full, pin(3)), cells = cells))
    }

    @Test fun keepTheSelectedGridIncludingAnEmptyNewOne() {
        val items = listOf(pin(1), face(2), pin(3))
        assertEquals(3, destination(3, items))
        assertEquals(4, destination(4, items))
    }
}
