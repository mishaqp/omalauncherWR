package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.HyprWindow.Files
import dev.omalauncher.widgets.HyprWindow.Music
import dev.omalauncher.widgets.HyprWindow.Terminal
import dev.omalauncher.widgets.TileMode
import org.junit.Assert.*
import org.junit.Test

class WindowPlanTest {
    @Test fun smallKeyboardViewportKeepsTheEmbeddedClientInTheMusicSlot() {
        for (mode in TileMode.entries) {
            val scene = HyprLayout("desk", mode = mode).show(Music)
            val layout = windowPlan(scene, 390, 812, 1f, 1f)
            assertEquals(setOf(Music, Terminal, Files), layout.tiles.keys)
            for ((width, height) in listOf(390 to 290, 760 to 200)) {
                val typing = windowPlan(scene, width, height, 1f, 1f, typing = true, typingWindow = Music)
                assertEquals(mapOf(Music to WindowBox(0, 0, width, height)), typing.tiles)
                assertTrue(typing.handles.isEmpty())
                assertEquals(setOf(Terminal), windowPlan(scene, width, height, 1f, 1f, typing = true).tiles.keys)
            }
            assertEquals(layout, windowPlan(scene, 390, 812, 1f, 1f, typingWindow = Music))
        }
    }

    @Test fun gridSpansTheLastCellAndRotatesBothHandles() {
        val scene = HyprLayout("desk", mode = TileMode.Grid)
        val p = windowPlan(scene, 377, 790, 1f, 1f)
        assertEquals(WindowBox(0, 0, 188, 383), p.tiles[Terminal])
        assertEquals(WindowBox(196, 0, 181, 383), p.tiles[Files])
        assertEquals(WindowBox(0, 391, 377, 399), p.tiles[Music])
        assertEquals(WindowBox(188, 0, 8, 383), p.handles.last().track)
        val rotated = windowPlan(scene, 790, 377, 1f, 1f)
        assertEquals(WindowBox(391, 0, 399, 377), rotated.tiles[Music])
        assertEquals(WindowBox(0, 188, 383, 8), rotated.handles.last().track)
    }

    @Test fun dwindleChoosesTheNextSplitByAspectAndKeepsItStableDuringDrags() {
        val scene = HyprLayout("desk", mode = TileMode.Dwindle)
        for ((w, h) in listOf(390 to 710, 377 to 790, 710 to 390, 790 to 377)) {
            val p = windowPlan(scene, w, h, 1f, 1f)
            val directions = p.handles.map { it.horizontal }
            val elongated = w == 790 || h == 790
            assertEquals(elongated, directions.first() == directions.last())
            assertEquals(h > w, directions.last())
            assertEquals(3, TileMode.entries.map { windowPlan(scene.copy(mode = it), w, h, 1f, 1f).tiles }.distinct().size)
            for (ratio in listOf(.1f, .9f)) {
                val resized = windowPlan(scene.copy(primary = ratio, secondary = ratio), w, h, 1f, 1f)
                assertEquals(directions, resized.handles.map { it.horizontal })
            }
        }
        val exact = windowPlan(scene, 220, 538, 1f, 1f)
        assertEquals(listOf(174, 174, 174), exact.tiles.values.map { it.height })
        assertTrue(windowPlan(scene, 220, 537, 1f, 1f).switcher)
    }

    @Test fun bothHandlesFollowPointerDeltasAndKeepTheOtherAxisInBounds() {
        for (mode in TileMode.entries) for ((w, h) in listOf(390 to 710, 377 to 790, 710 to 390, 790 to 377)) {
            val scene = HyprLayout("desk", mode = mode)
            val p = windowPlan(scene, w, h, 1f, 1f)
            fun WindowHandle.position() = if (horizontal) track.y else track.x
            for ((index, handle) in p.handles.withIndex()) {
                assertEquals(index == 0, handle.primary)
                for (delta in listOf(-5000f, -10f, 10f, 5000f)) {
                    val ratio = handle.ratio(delta)
                    val moved = if (handle.primary) scene.copy(primary = ratio) else scene.copy(secondary = ratio)
                    val updated = windowPlan(moved, w, h, 1f, 1f)
                    val after = updated.handles[index]
                    if (delta in -10f..10f) assertEquals(delta.toInt(), after.position() - handle.position())
                    assertEquals(ratio, after.ratio(0f), 1f / handle.length)
                    val minHeight = if (w > h) 146 else 174
                    assertTrue(updated.tiles.values.all { it.width >= 138 && it.height >= minHeight })
                }
            }
        }
    }

    @Test fun swappingHidingZoomingAndTypingWorkInEachMode() {
        for (mode in TileMode.entries) {
            val scene = HyprLayout("desk", mode = mode)
            val plan = windowPlan(scene, 390, 710, 1f, 1f)
            val target = plan.tiles.getValue(Music)
            assertEquals(Music, plan.dropTarget(Files, target.x + 1f, target.y + 1f))
            val swapped = scene.swap(Music, Files)
            assertEquals(target, windowPlan(swapped, 390, 710, 1f, 1f).tiles[Files])
            val pair = windowPlan(swapped.hide(Files), 390, 710, 1f, 1f)
            assertEquals(setOf(Terminal, Music), pair.tiles.keys)
            assertEquals(1, pair.handles.size)
            val zoom = windowPlan(scene.toggle(Music), 390, 710, 1f, 1f)
            assertEquals(mapOf(Music to WindowBox(0, 0, 390, 710)), zoom.tiles)
            val compact = windowPlan(scene.show(Files), 274, 347, 1f, 1.6f)
            assertEquals(setOf(Files), compact.tiles.keys)
            assertTrue(compact.switcher)
            val ime = windowPlan(scene, 390, 300, 1f, 1f, typing = true)
            assertEquals(setOf(Terminal), ime.tiles.keys)
            assertFalse(ime.switcher)
        }
    }

    @Test fun everyPixelBelongsToOneTileOrGapAcrossDensitiesAndFontScales() {
        for (mode in TileMode.entries) for (gap in listOf(0, 8, 24)) for (ratio in listOf(.1f, .49f, .9f)) {
            val scene = HyprLayout("desk", mode = mode, style = HyprStyle(gap = gap), primary = ratio, secondary = 1f - ratio)
            for (w in listOf(1, 240, 304, 390, 722, 1024, 1440)) for (h in listOf(1, 250, 356, 700, 975, 2220)) {
                for (density in listOf(.75f, 1f, 2.625f)) for (scale in listOf(1f, 1.6f)) {
                    val plan = windowPlan(scene, w, h, density, scale)
                    val boxes = plan.tiles.values + plan.handles.map { it.track }
                    assertEquals(w * h, boxes.sumOf { it.width * it.height })
                    assertTrue(plan.tiles.values.all { it.width > 0 && it.height > 0 })
                    assertEquals(plan.tiles.size - 1, plan.handles.size)
                    for (a in boxes) {
                        assertTrue(a.x >= 0 && a.y >= 0 && a.x + a.width <= w && a.y + a.height <= h)
                        for (b in boxes) if (a !== b) {
                            assertTrue(a.x + a.width <= b.x || b.x + b.width <= a.x || a.y + a.height <= b.y || b.y + b.height <= a.y)
                        }
                    }
                }
            }
            if (gap == 0) {
                val p = windowPlan(scene, 377, 790, 1f, 1f)
                assertEquals(2, p.handles.size)
                assertTrue(p.handles.all { it.track.width * it.track.height == 0 })
            }
        }
    }
}
