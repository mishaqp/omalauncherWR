package dev.omalauncher.ui.home

import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.OwlKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GridDropTest {
    private fun app(key: String) = Shortcut(key, 1, key)

    private fun widget(key: String, kind: OwlKind = OwlKind.Widget) =
        WidgetItem(WidgetSpec(File(key), key, 1, 0, null, kind = kind))

    private val moved = widget("drag.owl")
    private val tile = Cell(1, 0, 2, 2)
    private val slot = GridTarget(1, 4, 3, tile, emptyList(), null)

    @Test fun displacedIconsPreviewInTheNearestVacantCells() {
        val calendar = widget("calendar.owl") to Cell(0, 2, 4, 1)
        val a = app("a") to Cell(1, 0, 1, 1)
        val b = app("b") to Cell(2, 0, 1, 1)
        val folder = Folder("folder", 1, listOf(app("x"), app("y"))) to Cell(1, 1, 1, 1)
        val target = slot.copy(others = listOf(folder, calendar, b, a), under = a)
        val drop = requireNotNull(target.plan(moved))
        assertEquals(tile, drop.cell)
        assertNull(drop.partner)
        assertEquals(mapOf("a" to Cell(0, 0, 1, 1), "b" to Cell(3, 0, 1, 1), "folder" to Cell(0, 1, 1, 1)), drop.shifted)
        assertEquals(drop, target.copy(others = target.others.reversed()).plan(moved))
        assertEquals(Cell(1, 0, 1, 1), target.others.last().second)
    }

    @Test fun retriesAnEarlierChoiceToFitBothWidgetsWithoutResizingEither() {
        val a = widget("a") to Cell(1, 0, 2, 1)
        val b = widget("b") to Cell(0, 1, 2, 1)
        val drop = requireNotNull(slot.copy(others = listOf(b, a), under = a).plan(moved))
        assertEquals(mapOf("a" to Cell(0, 2, 2, 1), "b" to Cell(2, 2, 2, 1)), drop.shifted)
    }

    @Test fun refusesTheWholePlanWhenTheLastWidgetHasNoContiguousSpace() {
        val a = widget("a") to Cell(1, 0, 2, 1)
        val b = widget("b") to Cell(0, 1, 2, 1)
        val fixed = app("x") to Cell(3, 2, 1, 1)
        val original = listOf(a, b, fixed)
        val target = slot.copy(others = original.toMutableList(), under = b)
        assertNull(target.plan(moved))
        assertEquals(original, target.others)
        assertEquals(GridDrop(tile), slot.plan(moved))
    }

    @Test fun shortcutsStillGroupAndEqualSizedWidgetsStillTrade() {
        val a = app("a") to Cell(1, 0, 1, 1)
        val target = slot.copy(others = listOf(a), under = a, cell = a.second)
        assertEquals(GridDrop(a.second, a.first, grouping = true), target.plan(app("b")))
        val folder = Folder("folder", 1, listOf(app("x"), app("y"))) to a.second
        assertEquals(GridDrop(folder.second, folder.first, grouping = true), target.copy(others = listOf(folder), under = folder).plan(app("b")))
        val peer = widget("peer") to Cell(0, 1, 2, 2)
        assertEquals(GridDrop(peer.second, peer.first), slot.copy(others = listOf(peer), under = peer).plan(moved))
        assertNull(target.copy(others = listOf(peer), under = peer).plan(app("b")))
        val fromFolder = app("b").copy(folder = "f")
        assertEquals(GridDrop(a.second, a.first, grouping = true), target.plan(fromFolder))
        val smallWidget = moved to a.second
        assertNull(target.copy(others = listOf(smallWidget), under = smallWidget).plan(fromFolder))
    }

    @Test fun facesAndCellsOutsideTheGridAreNeverDisplaced() {
        val face = widget("face", OwlKind.Face) to Cell(0, 0, 4, 3)
        assertNull(slot.copy(others = listOf(face), under = face).plan(moved))
        assertNull(slot.copy(page = 0).plan(moved))
        assertNull(slot.copy(page = -2).plan(app("b")))
        assertNull(slot.copy(cell = Cell(-1, 0, 2, 2)).plan(moved))
        assertNull(slot.copy(cell = Cell(0, 2, 2, 2)).plan(moved))
        assertNull(slot.copy(cell = Cell(3, 0, 2, 2)).plan(moved))
        assertNull(slot.copy(cell = Cell(0, 0, 0, 1)).plan(moved))
        assertNull(slot.copy(others = listOf(app("x") to Cell(0, 3, 1, 1))).plan(moved))
    }

    @Test fun everyThreeByThreeIconArrangementFitsExactlyWhenThereIsCapacity() {
        val all = List(9) { app("app$it") to Cell(it % 3, it / 3, 1, 1) }
        for (mask in 0 until 512) {
            val others = all.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
            val drop = slot.copy(others = others, cols = 3).plan(moved)
            if (others.size > 5) {
                assertNull(drop)
                continue
            }
            requireNotNull(drop)
            val actual = others.map { (item, cell) -> drop.shifted[item.key] ?: cell }
            assertEquals(others.size, actual.distinct().size)
            assertTrue(actual.all { !it.overlaps(tile) && it.x in 0..2 && it.y in 0..2 })
            assertEquals(others.filter { it.second.overlaps(tile) }.map { it.first.key }.toSet(), drop.shifted.keys)
        }
    }

    @Test fun cancelledDragClearsPreviewIncludingNeighbors() {
        val arrange = Arrange()
        arrange.holding = true
        arrange.preview = GridDrop(tile, shifted = mapOf("a" to Cell(0, 1, 1, 1)))
        arrange.drop()
        assertNull(arrange.preview)
        assertTrue(!arrange.holding)
    }
}
