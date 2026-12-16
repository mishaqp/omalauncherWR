package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.FloatRect
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TileSpec
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileMode
import org.junit.Assert.*
import org.junit.Test

class WindowTilingTest {
    @Test fun sixWindowsStayVisibleOnPhonesInEachOrientation() {
        for (mode in TileMode.entries) for ((w, h) in listOf(360 to 710, 710 to 360)) {
            val scene = HyprLayout(mode = mode, order = HyprWindow.entries)
            val plan = windowPlan(scene, w, h, 1f, 1f)
            assertFalse(plan.switcher)
            assertEquals(6, plan.tiles.size)
            assertEquals(5, plan.handles.size)
            assertTrue(plan.tiles.values.all { it.width >= 120 && it.height >= 115 })
        }
    }

    private fun desk(count: Int) = (1..count).fold(HyprLayout.empty()) { scene, _ ->
        scene.add(TileSpec(TileContent.Files))!!
    }

    private fun assertPartition(plan: WindowPlan, w: Int, h: Int) {
        val boxes = plan.tiles.values + plan.handles.map { it.track }
        assertEquals(w * h, boxes.sumOf { it.width * it.height })
        assertTrue(plan.tiles.values.all { it.width > 0 && it.height > 0 })
        assertEquals(plan.tiles.size - 1, plan.handles.size)
        for (box in boxes) {
            assertTrue(box.x >= 0 && box.y >= 0 && box.x + box.width <= w && box.y + box.height <= h)
            for (other in boxes) if (box !== other) {
                assertTrue(box.x + box.width <= other.x || other.x + other.width <= box.x ||
                    box.y + box.height <= other.y || other.y + other.height <= box.y)
            }
        }
    }

    @Test fun tileAndGapCoverageHoldsAtExtremeRatiosAndSmallSizes() {
        for (count in 4..6) {
            val base = desk(count)
            for (mode in TileMode.entries) for (gap in listOf(0, 8, 24)) for (ratio in listOf(.1f, .5f, .9f)) {
                val scene = base.copy(mode = mode, style = HyprStyle(gap = gap), primary = ratio, secondary = 1f - ratio,
                    splits = listOf(ratio, 1f - ratio, ratio))
                for ((w, h) in listOf(1 to 1, 347 to 695, 900 to 450, 900 to 975, 1220 to 2400)) {
                    for (density in listOf(1f, 2.625f)) for (scale in listOf(1f, 1.6f)) {
                        val plan = windowPlan(scene, w, h, density, scale)
                        assertPartition(plan, w, h)
                        assertEquals(if (plan.switcher) setOf(scene.focus) else scene.visible.toSet(), plan.tiles.keys)
                    }
                }
            }
        }
    }

    @Test fun independentSplitsTrackThePointerAndSurviveReload() {
        fun WindowHandle.position() = if (horizontal) track.y else track.x
        for (count in 4..6) for ((w, h) in listOf(520 to 1100, 1100 to 520)) {
            val base = desk(count)
            val geometries = TileMode.entries.map { mode ->
                val scene = base.copy(mode = mode)
                val plan = windowPlan(scene, w, h, 1f, 1f)
                assertEquals(count, plan.tiles.size)
                for ((index, handle) in plan.handles.withIndex()) {
                    assertEquals(index == 0, handle.primary)
                    for (delta in listOf(-5000f, -10f, 10f, 5000f)) {
                        val moved = handle.resize(scene, handle.ratio(delta))
                        val saved = HyprLayout.decode(moved.encode())
                        val result = windowPlan(saved, w, h, 1f, 1f)
                        assertPartition(result, w, h)
                        val after = result.handles[index]
                        assertEquals(plan.handles.map { it.horizontal }, result.handles.map { it.horizontal })
                        assertEquals(handle.ratio(delta), after.ratio(0f), 1f / handle.length)
                        if (delta in -10f..10f) assertEquals(delta.toInt(), after.position() - handle.position())
                    }
                }
                plan.tiles
            }
            assertEquals(3, geometries.distinct().size)
        }
    }

    @Test fun floatingWindowsKeepTheirBoundsAndLeaveTheTilingSpaceToTheirSiblings() {
        val bounds = FloatRect(.25f, .25f, .5f, .5f)
        val floating = TileSpec(TileContent.Terminal, floating = bounds)
        val first = HyprLayout.empty().add(floating)!!
        val id = first.focus!!
        val box = WindowBox(100, 200, 200, 400)
        assertEquals(mapOf(id to box), windowPlan(first, 400, 800, 1f, 1f).tiles)
        val mixed = first.add(TileSpec(TileContent.Music))!!
        val second = mixed.focus!!
        val plan = windowPlan(mixed, 400, 800, 1f, 1f)
        assertEquals(box, plan.tiles[id])
        assertEquals(WindowBox(0, 0, 400, 800), plan.tiles[second])
        assertTrue(plan.handles.isEmpty())
        assertNull(plan.dropTarget(second, 150f, 250f))
        assertNull(plan.dropTarget(id, 150f, 250f))
        assertEquals(mapOf(id to box), windowPlan(mixed.hide(second), 400, 800, 1f, 1f).tiles)
        assertEquals(mapOf(id to WindowBox(0, 0, 400, 800)), windowPlan(mixed.toggle(id), 400, 800, 1f, 1f).tiles)
        val keyboard = windowPlan(mixed.show(id), 400, 300, 1f, 1f, true, typingWindow = id)
        assertEquals(mapOf(id to WindowBox(0, 0, 400, 300)), keyboard.tiles)
        assertEquals(plan, windowPlan(mixed.toggle(id).toggle(id), 400, 800, 1f, 1f))
    }

    @Test fun draggingAndResizingStayInsideTheViewport() {
        val box = WindowBox(111, 54, 233, 345)
        val moved = box.copy(x = -60, y = 900).clamped(390, 720, 1f)
        assertEquals(WindowBox(0, 375, 233, 345), moved)
        assertEquals(WindowBox(111, 54, 279, 666), box.resized(90f, 800f, 390, 720, 1f))
        val small = box.resized(-900f, -900f, 390, 720, 1f)
        assertEquals(box.x, small.x)
        assertEquals(box.y, small.y)
        assertTrue(small.width >= 120 && small.height >= 100)
        assertEquals(box, box.normalized(390, 720).bounds(390, 720, 1f))
        assertEquals(WindowBox(0, 0, 1, 1), box.normalized(390, 720).bounds(1, 1, 3f))
    }

    @Test fun legacySingleColumnStillFitsTwoWindowsInANarrowViewport() {
        for (mode in TileMode.entries) {
            val pair = HyprLayout(mode = mode).hide(HyprWindow.Music)
            val portrait = windowPlan(pair, 110, 510, 1f, 1f)
            assertEquals(2, portrait.tiles.size)
            assertEquals(110, portrait.tiles.getValue(HyprWindow.Terminal).width)
            val landscape = windowPlan(pair, 510, 110, 1f, 1f)
            assertEquals(2, landscape.tiles.size)
            assertEquals(110, landscape.tiles.getValue(HyprWindow.Terminal).height)
        }
    }

    @Test fun smallestFloatingPreviewSurvivesSavingOnLargeScreens() {
        val box = WindowBox(950, 400, 800, 600).resized(-850f, -700f, 1920, 1440, 1f)
        assertEquals(box, box.normalized(1920, 1440).bounds(1920, 1440, 1f))
    }
}
