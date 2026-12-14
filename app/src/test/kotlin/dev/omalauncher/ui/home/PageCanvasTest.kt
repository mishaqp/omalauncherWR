package dev.omalauncher.ui.home

import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.GridLimit
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.gridIdentity
import org.junit.Assert.*
import org.junit.Test

class PageCanvasTest {
    private val clock = WidgetTile("clock.owl", Cell(0, 0, 3, 2))
    private val weather = AndroidWidgetTile("native:weather", "weather/.Forecast", 42, Cell(0, 3, 2, 2))
    private val mail = AppTile("mail", Cell(4, 1, 1, 1))
    private val work = FolderTile("Work", listOf("chat", "calendar"), Cell(4, 3, 1, 1))
    private val page = TilePage(listOf(clock, weather, mail, work))
    private val limits = mapOf(
        clock.gridIdentity() to GridLimit(2 to 1, 3 to 2, 5 to 5),
        weather.gridIdentity() to GridLimit(2 to 2, 2 to 2, 3 to 2),
    )
    private val canvas = CanvasPlacement(page, 5, 5, limits)

    @Test fun moveKeepsOrderBindingProfileAndOtherTiles() {
        val target = Cell(1, 3, 2, 2)
        val moved = canvas.edit(1, target)!!
        assertEquals(listOf(clock, weather.copy(cell = target), mail, work), moved.tiles)
        assertEquals(Cell(0, 3, 2, 2), weather.cell)
        assertNull(canvas.edit(1, weather.cell!!))
        assertNull(canvas.edit(1, target.copy(x = 3)))
        assertNull(canvas.edit(1, target.copy(y = 4)))
        assertNull(canvas.edit(1, target.copy(x = -1)))
    }

    @Test fun resizeHonorsOwlMinimumAndroidFixedAxisAndNeighborBounds() {
        assertNull(canvas.edit(0, Cell(0, 0, 1, 2)))
        assertNull(canvas.edit(0, Cell(0, 0, 5, 2)))
        assertNotNull(canvas.edit(0, Cell(0, 0, 5, 1)))
        assertNotNull(canvas.edit(0, Cell(0, 0, 2, 1)))
        assertNull(canvas.edit(1, Cell(0, 3, 2, 1)))
        assertNull(canvas.edit(1, Cell(0, 2, 2, 3)))
        assertNull(canvas.edit(1, Cell(0, 3, 4, 2)))
        assertNotNull(canvas.edit(1, Cell(0, 3, 3, 2)))
    }

    @Test fun missingWidgetLimitsAllowOnlyMovementAndIconsStayOneCell() {
        val unknown = CanvasPlacement(page, 5, 5, emptyMap())
        assertNull(unknown.edit(0, Cell(0, 0, 2, 2)))
        assertNull(unknown.edit(1, Cell(0, 3, 3, 2)))
        assertNotNull(unknown.edit(0, Cell(0, 1, 3, 2)))
        assertNotNull(unknown.edit(1, Cell(1, 3, 2, 2)))
        for (index in 2..3) {
            assertNotNull(unknown.edit(index, Cell(4, 4, 1, 1)))
            assertNull(unknown.edit(index, Cell(3, 4, 2, 1)))
            assertNull(unknown.edit(index, Cell(4, 3, 1, 2)))
        }
    }

    @Test fun controlsReachAnIsolatedSpotEvenIfNeitherAxisAloneIsFree() {
        val source = TilePage(listOf(mail.copy(cell = Cell(0, 0, 1, 1)),
            AppTile("left", Cell(0, 1, 1, 1)), AppTile("top", Cell(1, 0, 1, 1))))
        val choices = CanvasPlacement(source, 2, 2, emptyMap()).choices(0)
        val available = listOf(Cell(0, 0, 1, 1), Cell(1, 1, 1, 1))
        assertEquals(available, choices.columns)
        assertEquals(available, choices.rows)
    }

    @Test fun controlsExcludeOverlapsAndInvalidWidgetSizes() {
        val choices = canvas.choices(0)
        assertEquals(listOf(2, 3, 4), choices.widths.map { it.w })
        assertEquals(listOf(1, 2, 3), choices.heights.map { it.h })
        assertEquals(Cell(1, 0, 3, 2), choices.columns[1])
        assertEquals(listOf(2, 3), canvas.choices(1).widths.map { it.w })
        assertEquals(listOf(2), canvas.choices(1).heights.map { it.h })
    }

    @Test fun incompleteOrOverlappingInputCannotCommitAPartialLayout() {
        assertTrue(CanvasPlacement(TilePage(emptyList()), 5, 5, emptyMap()).valid)
        for (invalid in listOf(null, Cell(0, 0, 1, 1), Cell(4, 5, 1, 1), Cell(4, 3, 0, 1))) {
            val broken = CanvasPlacement(TilePage(listOf(clock, weather, mail, work.copy(cell = invalid))), 5, 5, limits)
            assertFalse(broken.valid)
            assertNull(broken.edit(2, Cell(4, 4, 1, 1)))
        }
    }
}
