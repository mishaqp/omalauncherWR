package dev.omalauncher.ui.home

import dev.omalauncher.theme.PageDesign
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FacePage
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.GridUndoStore
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.editGridPageCommand
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PagePlanTest {
    @get:Rule val folder = TemporaryFolder()
    private val bounds = GridBounds(850, 1500, 12, 32, false, null)
    private val other = TilePage(listOf(AppTile("other", Cell(2, 1, 1, 1))))
    private val original = TilePage(listOf(WidgetTile("one.owl", Cell(0, 0, 3, 3)), AppTile("phone", Cell(3, 7, 1, 1))))
    private val before = GridSnapshot(mapOf(Screen.MAIN to HomeLayout(4, listOf(FacePage("face.owl"), other, original))), 8)
    private val custom = PageDesign("Мой экран", "a".repeat(64), 9, 6, prompt = false, dock = true)
    private val minima = mapOf("one.owl" to (2 to 2))
    private fun plan(page: TilePage, design: PageDesign = custom) =
        planPage(before, 2, design, page, bounds, minima, emptyMap())

    @Test fun changingOneScreenLeavesTheOtherAndTheFaceAloneAndCanBeUndoneAfterRestart() {
        val placed = TilePage(listOf(AppTile("phone", Cell(8, 2, 1, 1)), WidgetTile("one.owl", Cell(1, 0, 7, 4))))
        val result = plan(placed)!!
        assertEquals(6, result.rows)
        val after = before.editPage(2, custom, result.tiles, 2)!!
        assertEquals(4, after.columns)
        assertEquals(2, after.homePage)
        assertEquals(other, after.tilesOn(1))
        assertEquals(custom, after.design(2))
        assertEquals(placed.tiles.reversed(), after.tilesOn(2)!!.tiles)
        assertTrue(after.onlyPageChanged(before, 2))
        assertFalse(after.onlyPageChanged(before, 1))
        val file = folder.newFile()
        GridUndoStore(file).save(before, after)
        assertEquals(before, GridUndoStore(file).load(after))
        GridUndoStore(file).save(after, before)
        assertEquals(after, GridUndoStore(file).load(before))
        assertNull(GridUndoStore(file).load(before.copy(homePage = 0)))
    }

    @Test fun changingPanelModeOnAnotherPagePreservesGridAndCanBeUndone() {
        val draft = before.design(2).copy(panels = "native")
        val edited = before.editPage(2, draft, original, before.homePage)!!
        assertEquals(before.screens, edited.screens)
        assertEquals(before.design(1), edited.design(1))
        assertEquals(draft, edited.design(2))
        assertTrue(edited.onlyPageChanged(before, 2))
        val store = GridUndoStore(folder.newFile())
        store.save(before, edited)
        assertEquals(before, store.load(edited))
        assertNull(before.editPage(2, draft.copy(panels = "unknown"), original, before.homePage))
    }

    @Test fun sparseNumberingKeepsTheAgentOnTheSelectedPage() {
        val sparse = before.copy(pageIds = mapOf(Screen.MAIN to listOf(0, 3, 5)))
        val command = editGridPageCommand("codex", 3, true, sparse)
        assertTrue(command.contains("target is entry 2"))
        assertTrue(command.contains("Do not edit layout.toml"))
        assertTrue(command.contains("page: 3"))
    }

    @Test fun emptyDesktopKeepsItsImplicitPageWhenApplyingAndUndoingStyles() {
        val empty = GridSnapshot(mapOf(Screen.MAIN to HomeLayout(6, emptyList())), 0)
        val tiles = empty.tilesOn(1)!!
        val next = empty.editPage(1, custom, tiles, 1)!!
        assertTrue(next.screens.getValue(Screen.MAIN).pages.isEmpty())
        assertEquals(custom, next.design(1))
        val store = GridUndoStore(folder.newFile())
        store.save(empty, next)
        assertEquals(empty, store.load(next))
    }

    @Test fun globalResizeSkipsLocalPagesWithMoreColumnsAndPreservesWidgetAndHomePage() {
        val placed = TilePage(listOf(WidgetTile("one.owl", Cell(3, 0, 6, 3)), AppTile("phone", Cell(8, 5, 1, 1))))
        val current = before.editPage(2, custom, placed, 2)!!
        val next = planGrid(current, 5, 4, mapOf(Screen.MAIN to bounds), emptyMap(), emptyMap())!!.after
        assertEquals(placed, next.tilesOn(2))
        assertEquals(2, next.homePage)
        assertEquals(custom, next.design(2))
        assertEquals(5, next.columns)
        assertFalse(current.onlyPageChanged(next, 2))
    }

    @Test fun refusesOverflowReplacementAndUnknownOrFaceTargets() {
        val full = TilePage(List(17) { AppTile("x$it", null) })
        assertNull(plan(full, custom.copy(columns = 4, rows = 4)))
        assertNull(before.editPage(2, custom, other, 2))
        assertNull(before.editPage(0, custom, original, 2))
        assertNull(before.editPage(8, custom, original, 2))
        assertNull(before.editPage(2, custom, original, 100))
    }

    @Test fun localGridCanReturnToGlobalWithoutLosingApps() {
        val result = plan(original)!!
        assertTrue(result.tiles.tiles.all { it.cell!!.bottom <= 6 })
        val current = before.editPage(2, custom, result.tiles, 2)!!
        val reset = planPage(current, 2, PageDesign(), result.tiles, bounds, minima, emptyMap())!!
        assertEquals(4, reset.columns)
        assertEquals(2, reset.tiles.tiles.size)
        assertTrue(current.editPage(2, PageDesign(), reset.tiles, 2)!!.designs.isEmpty())
    }
}
