package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprArrangement
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.HyprWindow.Files
import dev.omalauncher.widgets.HyprWindow.Music
import dev.omalauncher.widgets.HyprWindow.Terminal
import dev.omalauncher.widgets.TileMode
import org.junit.Assert.*
import org.junit.Test

class WindowSnapTest {
    private val scene = HyprLayout("desk")
    private fun HyprLayout.plan() = windowPlan(this, 360, 720, 1f, 1f)
    private fun HyprLayout.drop(slot: HyprWindow, x: Int, y: Int): SnapProposal? {
        val plan = plan()
        val target = plan.snapTarget(slot, x.toFloat(), y.toFloat(), 360, 720, 1f) ?: return null
        return plan.proposal(this, slot, target) { it.plan() }
    }

    @Test fun freeMotionIsExplicitAndDockingReusesBothLiveSlots() {
        val free = scene.hide(Music).toggleFloating(Files)
        assertNull(free.drop(Files, 170, 320))
        for ((x,y) in listOf(170 to 12, 180 to 707, 33 to 350, 325 to 340)) {
            val result = free.drop(Files, x, y)!!
            val pane = result.plan.tiles.getValue(Files)
            assertEquals(result.plan, result.scene.plan())
            assertEquals(free.spec(Files).uid, result.scene.spec(Files).uid)
            assertNull(result.scene.spec(Files).floating)
            assertEquals(x < 70 || x > 290, pane.width < 360)
            assertEquals(y < 40 || y > 680, pane.height < 720)
            assertEquals(x < 70, pane.x == 0 && pane.width < 360)
            assertEquals(y < 40, pane.y == 0 && pane.height < 720)
            assertEquals(2, result.plan.tiles.size)
            assertTrue(result.scene.docking.isNotEmpty())
            assertEquals(Files, result.scene.focus)
        }
    }

    @Test fun centerSwapsButGutterInsertsAndRemovingCollapsesOnlyThatSplit() {
        val swapped = scene.drop(Music, 170, 184)!!
        assertEquals(scene.show(Music).swap(Music,Terminal), swapped.scene)
        val free = scene.toggleFloating(Music)
        val gap = free.plan().handles.single().track
        val insertion = free.drop(Music, 180, gap.y + gap.height / 2)!!
        val next = insertion.scene
        assertEquals(listOf(Terminal, Music, Files), next.order)
        val tiles = next.plan().tiles
        assertTrue(tiles.getValue(Terminal).y < tiles.getValue(Music).y)
        assertTrue(tiles.getValue(Music).y < tiles.getValue(Files).y)
        assertEquals(tiles, next.hide(Music).show(Music).plan().tiles)
        assertEquals(free.plan().tiles - Music, next.remove(Music).plan().tiles)
        val swappedAgain = next.swap(Files, Terminal)
        assertEquals(tiles[Files], swappedAgain.plan().tiles[Terminal])
    }

    @Test fun customSplitsPersistAndDividersResizeOnlyTheirChildren() {
        val next = scene.toggleFloating(Music).drop(Music, 28, 180)!!.scene
        assertEquals(listOf(true,false), next.plan().handles.map { it.horizontal })
        val handle = next.plan().handles.last()
        val resized = handle.resize(next, handle.ratio(25f))
        val before = next.plan().tiles
        val after = resized.plan().tiles
        assertEquals(before[Files], after[Files])
        assertEquals(25, after.getValue(Music).width - before.getValue(Music).width)
        assertEquals(-25, after.getValue(Terminal).width - before.getValue(Terminal).width)
        val loaded = HyprLayout.restore(HyprLayout.cache(mapOf(1 to resized))).getValue(1)
        assertEquals(resized, loaded)
        assertEquals(after, loaded.plan().tiles)
        assertEquals(after, HyprArrangement.from(resized).apply(scene).plan().tiles)
        assertEquals("", HyprLayout.decode(resized.encode().apply { put("docking", "h00") }).docking)
        assertEquals("", HyprLayout.decode(resized.encode().apply { put("docking", "v".repeat(9000)) }).docking)
    }

    @Test fun sixWindowsStayInBoundsAndHaveNoOverlapAfterSnappingOrRotating() {
        for (mode in TileMode.entries) {
            val desk = scene.copy(mode = mode, order = HyprWindow.entries).toggleFloating(Music)
            val added = desk.drop(Music, 180, 15)!!
            for ((width,height) in listOf(360 to 720, 720 to 360, 215 to 188)) {
                val plan = windowPlan(added.scene, width, height, 1f, 1f)
                if (width < 300) assertTrue(plan.switcher) else assertEquals(6, plan.tiles.size)
                val rects = plan.tiles.values + plan.handles.map { it.track }
                assertEquals(width * height, rects.sumOf { it.width * it.height })
                for ((i, a) in rects.withIndex()) {
                    assertTrue(a.x >= 0 && a.y >= 0 && a.x + a.width <= width && a.y + a.height <= height)
                    for (b in rects.drop(i + 1)) assertTrue(a.x >= b.x + b.width || b.x >= a.x + a.width ||
                        a.y >= b.y + b.height || b.y >= a.y + a.height)
                }
            }
        }
    }

    @Test fun returningTheDividerToItsPixelAfterRotationPreservesTheSavedRows() {
        val rows = scene.toggleFloating(Music).drop(Music, 180, 352)!!.scene
        assertEquals("hh021", rows.docking)
        val landscape = windowPlan(rows, 720, 360, 1f, 1f)
        assertFalse(landscape.docked)
        for (handle in landscape.handles) {
            for (shift in listOf(0f, .25f, -.25f)) {
                val next = handle.resize(rows, handle.ratio(shift))
                val restored = HyprLayout.restore(HyprLayout.cache(mapOf(1 to next))).getValue(1)
                assertEquals(rows.docking, restored.docking)
                assertEquals(rows, restored)
                assertEquals(rows.plan().tiles, restored.plan().tiles)
            }
        }
    }

    @Test fun resizingTheTemporaryPartitionDoesNotDiscardTheDockingTree() {
        val rows = scene.toggleFloating(Music).drop(Music, 180, 352)!!.scene
        fun wide(layout: HyprLayout) = windowPlan(layout, 720, 360, 1f, 1f)
        val handle = wide(rows).handles.first()
        val resized = handle.resize(rows, handle.ratio(35f))
        assertEquals(handle.cut + 35, wide(resized).handles.first().cut)
        assertEquals(rows.docking, resized.docking)
        assertTrue(resized.plan().docked)
        assertEquals(listOf(true, true), resized.plan().handles.map { it.horizontal })
    }

    @Test fun unchangedPixelLeavesClampedAndWeightedSavedRatiosAlone() {
        for (mode in TileMode.entries) for (value in listOf(.1f, .49f, .9f)) {
            val layout = scene.copy(mode = mode, order = HyprWindow.entries, primary = value, secondary = value)
            val handles = layout.plan().handles
            assertEquals(5, handles.size)
            for (handle in handles) {
                assertEquals(layout, handle.resize(layout, handle.ratio(0f)))
                assertEquals(layout, handle.resize(layout, handle.ratio(.25f)))
            }
        }
    }

    @Test fun releasingAtTheGrabPointDuringAnimationDoesNotCommitTheAnimationOffset() {
        val handle = scene.plan().handles.first()
        val offset = 32f
        val preview = handle.resize(scene, handle.gestureRatio(16f, offset, false))
        assertEquals(handle.cut + 48, preview.plan().handles.first().cut)
        assertEquals(scene, handle.resize(scene, handle.gestureRatio(.2f, offset, true)))
        assertEquals(scene, handle.resize(scene, handle.gestureRatio(0f, offset, true)))
        val resized = handle.resize(scene, handle.gestureRatio(16f, offset, true))
        assertEquals(preview, resized)
    }

    @Test fun reorderKeepsHiddenSlotsOutsideTheCustomSplit() {
        val sparse = scene.hide(Files).toggleFloating(Music).drop(Music, 28, 180)!!.scene
        assertEquals("v20", sparse.docking)
        val moved = sparse.reorder(listOf(Music, Terminal, Files))
        assertEquals(sparse.plan().tiles, moved.plan().tiles)
        assertTrue(moved.plan().docked)
        assertEquals(3, moved.show(Files).plan().tiles.size)
    }

    @Test fun tightPortraitFallsBackToAColumnAtTheRequestedEdge() {
        val free = scene.copy(order = HyprWindow.entries, mode = TileMode.Grid).toggleFloating(Music)
        val next = free.drop(Music, 6, 369)!!
        assertEquals(6, next.plan.tiles.size)
        assertEquals(0, next.plan.tiles.getValue(Music).x)
        assertTrue(next.plan.floating.isEmpty())
        assertEquals(next.plan, next.scene.plan())
    }
}
