package dev.omalauncher.widgets

import org.junit.Assert.*
import org.junit.Test

class GridPositionsTest {
    private val group = FolderTile("Work", listOf("app:a", "app:b"), Cell(2, 0, 1, 1))
    private val shortcut = AppTile("shortcut:pkg/##abc ", Cell(0, 1, 1, 1))
    private val widget = WidgetTile("clock.owl", Cell(0, 2, 2, 2))
    private val first = TilePage(listOf(group, shortcut, widget))
    private val page = FacePage("wall.owl")
    private val old = HomeLayout(6, listOf(first, page, TilePage(listOf(AppTile("app:c", Cell(0, 0, 1, 1))))))
    private val before = GridSnapshot(
        mapOf(Screen.MAIN to old), 4, mapOf(Screen.MAIN to listOf(1, 5, 6)),
        mapOf(Screen.MAIN to setOf("wall.owl", widget.file)),
    )
    private val defaults = mapOf(widget.file to 1)

    @Test fun projectedAndRevertedPagesPreserveGapsFolderIdentityAndRawShortcutIds() {
        val folders = mapOf(group.apps to "folder:1")
        val narrow = HomeLayout(4, listOf(TilePage(listOf(group, shortcut)), page, old.pages.last(), TilePage(listOf(widget))))
        val next = before.project(mapOf(Screen.MAIN to narrow), 4)!!
        assertEquals(listOf(1, 5, 6, 7), next.pageIds[Screen.MAIN])
        assertEquals(setOf(page.file), next.implicit[Screen.MAIN])
        val positions = next.positions(folders, defaults).getValue(Screen.MAIN)
        assertEquals(7, positions[widget.file]!!.page)
        assertFalse(positions[widget.file]!!.inherit)
        assertEquals(1, positions.getValue("folder:1").page)
        assertTrue("shortcut:pkg/##abc " in positions)
        assertFalse("shortcut:pkg/##abc" in positions)
        assertFalse(page.file in positions)
        val restored = before.positions(folders, defaults).getValue(Screen.MAIN)
        assertEquals(GridPosition(1, widget.cell, true), restored.getValue(widget.file))
        assertEquals(6, restored.getValue("app:c").page)
    }

    @Test fun undoRestoresTheRecordedPageWhenTheWidgetDefaultChangedWhilePinned() {
        val folders = mapOf(group.apps to "folder:1")
        val positions = before.positions(folders, mapOf(widget.file to 3))
        val restored = positions.getValue(Screen.MAIN).getValue(widget.file)
        assertEquals(GridPosition(1, widget.cell, false), restored)
    }

    @Test fun everyOriginalPageIdMustMatchAndOverflowCannotWrapAround() {
        val stale = before.copy(pageIds = mapOf(Screen.MAIN to listOf(1, 2, 3)))
        assertFalse(before.hasSameGridItems(stale))
        val last = before.copy(pageIds = mapOf(Screen.MAIN to listOf(1, 5, Int.MAX_VALUE)))
        val extra = old.copy(pages = old.pages + TilePage(emptyList()))
        assertNull(last.project(mapOf(Screen.MAIN to extra), 4))
    }
}
