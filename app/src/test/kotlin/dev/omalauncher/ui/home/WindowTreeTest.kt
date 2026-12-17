package dev.omalauncher.ui.home

import dev.omalauncher.widgets.FloatRect
import dev.omalauncher.widgets.HyprArrangement
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.HyprWindow.Extra1
import dev.omalauncher.widgets.HyprWindow.Files
import dev.omalauncher.widgets.HyprWindow.Music
import dev.omalauncher.widgets.HyprWindow.Terminal
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TileMode
import dev.omalauncher.widgets.TileSpec
import org.junit.Assert.*
import org.junit.Test

class WindowTreeTest {
    private val rows = HyprLayout("rows", order = listOf(Terminal, Music, Files), docking = "hh021",
        primary = .49016854f, secondary = .5f)
    private val free = FloatRect(.15f, .22f, .61f, .47f)
    private fun HyprLayout.plan() = windowPlan(this, 360, 720, 1f, 1f)
    private fun HyprLayout.reopen() = HyprLayout.restore(HyprLayout.cache(mapOf(1 to this))).getValue(1)

    @Test fun addingAWindowDividesOnePaneAndRemovingItRestoresTheSavedRows() {
        for (mode in TileMode.entries) {
            val original = rows.copy(mode = mode)
            val added = original.add(TileSpec(TileContent.Owl, "clock.owl"))!!.reopen()
            assertTrue(added.plan().docked)
            assertEquals(Extra1, added.focus)
            val before = windowPlan(original, 540, 1080, 1f, 1f).tiles
            val after = windowPlan(added, 540, 1080, 1f, 1f).tiles
            assertEquals(2, original.order.count { before[it] == after[it] })
            assertEquals(original, added.remove(Extra1).reopen())
        }
    }

    @Test fun parkedSlotsAndStoredRatiosSurviveWhenAnotherPaneIsTemporarilyAdded() {
        val pair = rows.remove(Music).copy(secondary = .66f)
        for (page in listOf(pair, pair.hide(Files), pair.toggleFloating(Files), pair.hide(Files).hide(Terminal))) {
            val added = page.add(TileSpec(TileContent.Files))!!.reopen()
            assertEquals(page, added.remove(added.focus!!).reopen())
        }
    }

    @Test fun changingTheTileCountKeepsEverySurvivingSplitAndSession() {
        for (mode in TileMode.entries) for (tree in listOf("hh021", "v0h21", "hv021", "vv021")) {
            val original = rows.copy(mode = mode, docking = tree, primary = .31f, secondary = .69f)
            var page = original
            val added = mutableListOf<HyprWindow>()
            repeat(3) {
                page = page.add(TileSpec(TileContent.Terminal))!!.reopen()
                added += page.focus!!
                assertEquals(page.order.size * 2 - 1, page.docking.length)
                assertEquals(original.order, page.order - added.toSet())
                for (id in original.order) assertEquals(original.spec(id), page.spec(id))
            }
            for (id in added.asReversed()) page = page.remove(id).reopen()
            assertEquals(original, page)
        }
    }

    @Test fun missingLeavesRejoinTheTreeAfterShowAndDockWithoutLosingTheirSessions() {
        val sparse = rows.hide(Files).copy(docking = "v02")
        val shown = sparse.show(Files)
        val floating = sparse.toggleFloating(Files).show(Files)
        assertEquals("v02", floating.docking)
        val attached = floating.toggleFloating(Files)
        for (page in listOf(shown, attached)) {
            assertTrue(page.plan().docked)
            assertEquals("v02", page.remove(Files).docking)
            assertEquals(sparse.sessionKey(Files), page.sessionKey(Files))
            assertEquals(page, page.toggleFloating(Files).reopen().toggleFloating(Files))
            assertEquals(page, page.hide(Files).reopen().show(Files))
        }
    }

    @Test fun transferReclaimsOnlyTheSourceSplitAndKeepsTheDestinationTree() {
        val destination = rows.copy(id = "target", docking = "h0v21", secondary = .37f)
        for (bounds in listOf(null, free)) {
            val tile = TileSpec(TileContent.Android, "test/.Main", floating = bounds)
            val source = rows.add(tile)!!
            val (left, right) = source.transfer(Extra1, destination)!!
            val restored = HyprLayout.restore(HyprLayout.cache(mapOf(1 to left, 2 to right)))
            assertEquals(rows, restored[1])
            val moved = restored.getValue(2)
            assertEquals(tile, moved.spec(moved.focus!!))
            assertTrue(moved.plan().docked)
            assertEquals(destination, moved.remove(moved.focus))
        }
    }

    @Test fun namedLayoutAdaptsToAdditionalAndMissingSlots() {
        val layout = HyprArrangement.from(rows)
        val extra = rows.copy(docking = "").add(TileSpec(TileContent.Web))!!
        val expanded = layout.apply(extra)
        assertTrue(expanded.plan().docked)
        assertEquals(extra.spec(Extra1), expanded.spec(Extra1))
        assertEquals(rows, expanded.remove(Extra1))
        val smaller = layout.apply(HyprLayout("other").remove(Music))
        assertEquals("h01", smaller.docking)
        assertEquals(rows.primary, smaller.primary)
        assertEquals("other", smaller.id)
    }

    @Test fun automaticModesRemainAutomaticAndFloatingBoundsSurviveARoundTrip() {
        for (mode in TileMode.entries) {
            val page = HyprLayout("auto", mode = mode)
            val source = page.add(TileSpec(TileContent.Files, floating = free))!!
            val (left, right) = source.transfer(Extra1, rows)!!
            assertEquals(page, left)
            assertEquals(rows.docking, right.docking)
            assertEquals(free, right.reopen().spec(Extra1).floating)
            assertEquals(page, page.add(TileSpec(TileContent.Agent))!!.remove(Extra1))
        }
    }
}
