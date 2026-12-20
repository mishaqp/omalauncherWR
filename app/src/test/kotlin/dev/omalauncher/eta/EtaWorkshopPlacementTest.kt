package dev.omalauncher.eta

import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FolderEntry
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.lang.OwlKind
import org.junit.Assert.*
import org.junit.Test

class EtaWorkshopPlacementTest {
    private val name = "oml-widget-example.owl"
    private val draft = DeskWidget(1, null, 81, OwlKind.Widget, 3 to 2, 2 to 1, true)
    private val home = DeskState(Screen.MAIN, mapOf(1 to "original", 4 to "empty"), emptyList(), emptyList(),
        emptyMap(), emptyMap(), 4 to 3, 4)

    private fun DeskState.slots() = etaWorkshopCells(name, draft.size, draft.minSize)

    @Test fun onlyActualGridPagesCanReceiveTheWidget() {
        val pages = home.copy(widgets = mapOf(
            "face.owl" to draft.copy(page = 2, kind = OwlKind.Face),
            "watch.owl" to draft.copy(page = -1),
            "app.owl" to draft.copy(page = 5, kind = OwlKind.App),
        ))
        assertEquals(mapOf(1 to Cell(0, 0, 3, 2), 4 to Cell(0, 0, 3, 2)), pages.slots())
        assertTrue(pages.copy(grid = null).slots().isEmpty())
    }

    @Test fun iconsFoldersAndWidgetsConsumeSpaceOnlyOnTheirOwnPage() {
        val state = home.copy(
            apps = listOf(Shortcut("icon", 1, "Clock"), Shortcut("member", 1, "Mail", folder = "folder")),
            folders = listOf(FolderEntry("folder", 1)),
            widgets = mapOf("clock.owl" to draft),
            cells = mapOf("icon" to Cell(0, 0, 2, 2), "folder" to Cell(1, 0, 1, 1), "clock.owl" to Cell(0, 1, 4, 2)),
        )
        assertEquals(Cell(2, 0, 2, 1), state.slots()[1])
        assertEquals(Cell(0, 0, 3, 2), state.slots()[4])
        assertNull(state.copy(cells = state.cells - "icon").slots()[1])
        assertNull(state.copy(cells = state.cells + ("folder" to Cell(2, 0, 1, 1))).slots()[1])
        assertNull(state.copy(cells = state.cells + ("clock.owl" to Cell(0, 1, 4, 3))).slots()[1])
    }

    @Test fun newWidgetUsesReviewedPageEvenIfItsOwlDeclaresAnotherPage() {
        val cell = home.slots().getValue(4)!!
        val loaded = home.copy(widgets = mapOf(name to draft.copy(page = 92)))
        val target = loaded.etaWorkshopTarget(home, name, draft.stamp, 4, cell)
        assertEquals(listOf(1, 4), target.pages)
        assertEquals(home.pageIds, target.pageIds)
        assertEquals(4, target.widgets.getValue(name).override)
        assertEquals(mapOf(name to cell), target.cells)
    }

    @Test fun updateKeepsTheUsersResizedCellAndMovingDoesNotDuplicateOrLoseAPage() {
        val resized = Cell(1, 1, 2, 2)
        val old = draft.copy(stamp = 67, page = 2, override = 2)
        val before = home.copy(widgets = mapOf(name to old), cells = mapOf(name to resized))
        val current = before.copy(widgets = mapOf(name to old.copy(stamp = draft.stamp)))
        assertEquals(resized, before.slots()[2])
        assertEquals(current, current.etaWorkshopTarget(before, name, draft.stamp, 2, resized))
        val moved = current.etaWorkshopTarget(before, name, draft.stamp, 4, before.slots().getValue(4)!!)
        assertEquals(4, moved.widgets.values.single().page)
        assertEquals(1, moved.cells.size)
        assertEquals(before.pages, moved.pages)
        assertEquals("empty", moved.pageIds[4])
        assertNotNull(moved.pageIds[2])
    }

    @Test fun largerMinimumCannotOverwriteNeighborsOrSilentlyMoveAnUpdate() {
        val before = home.copy(
            widgets = mapOf(name to draft.copy(override = 1), "other.owl" to draft),
            cells = mapOf(name to Cell(0, 0, 2, 2), "other.owl" to Cell(2, 0, 2, 3)),
        )
        val larger = draft.copy(stamp = 82, override = 1, minSize = 3 to 2)
        val slots = before.etaWorkshopCells(name, larger.size, larger.minSize)
        assertNull(slots[1])
        assertEquals(Cell(0, 0, 3, 2), slots[4])
        val loaded = before.copy(widgets = before.widgets + (name to larger))
        assertThrows(IllegalStateException::class.java) {
            loaded.etaWorkshopTarget(before, name, 82, 1, before.cells.getValue(name))
        }
        assertThrows(IllegalStateException::class.java) {
            loaded.copy(widgets = loaded.widgets + (name to larger.copy(page = 4)))
                .etaWorkshopTarget(before, name, 82, 4, slots.getValue(4)!!)
        }
    }

    @Test fun onlyTheReviewedFileMayChangeWhileTheLauncherCompilesIt() {
        val cell = home.slots().getValue(1)!!
        val loaded = home.copy(widgets = mapOf(name to draft))
        val changed = listOf(
            home, loaded.copy(screen = Screen.COVER), loaded.copy(grid = 5 to 3),
            loaded.copy(pageIds = home.pageIds + (1 to "different")),
            loaded.copy(cells = mapOf("other" to cell)),
            loaded.copy(apps = listOf(Shortcut("added", 4, "Other"))),
            loaded.copy(widgets = mapOf(name to draft.copy(stamp = 82))),
            loaded.copy(widgets = mapOf(name to draft.copy(available = false))),
            loaded.copy(widgets = mapOf(name to draft.copy(override = 4))),
            loaded.copy(widgets = mapOf(name to draft.copy(kind = OwlKind.App))),
            loaded.copy(widgets = mapOf(name to draft.copy(minSize = 4 to 3))),
        )
        for (state in changed) assertThrows(IllegalStateException::class.java) {
            state.etaWorkshopTarget(home, name, draft.stamp, 1, cell)
        }
    }
}
