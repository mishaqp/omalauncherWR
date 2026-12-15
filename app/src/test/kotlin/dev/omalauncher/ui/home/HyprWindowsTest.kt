package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.HyprWindow.Files
import dev.omalauncher.widgets.HyprWindow.Music
import dev.omalauncher.widgets.HyprWindow.Terminal
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprStyle
import org.junit.Assert.*
import org.junit.Test

class HyprWindowsTest {
    @Test fun droppingOnAnotherWindowSwapsOnlyThatPair() {
        val scene = HyprLayout("desk")
        val plan = windowPlan(scene, 377, 790, 1f, 1f)
        assertNull(plan.dropTarget(Terminal, 90f, 56f))
        assertNull(plan.dropTarget(Terminal, 90f, 388f))
        assertNull(plan.dropTarget(Terminal, 377f, 791f))
        assertEquals(Files, plan.dropTarget(Terminal, 15f, 450f))
        val to = plan.dropTarget(Terminal, 320f, 600f)!!
        assertEquals(Music, to)
        val moved = windowPlan(scene.swap(Terminal, to), 377, 790, 1f, 1f)
        assertEquals(plan.tiles[Music], moved.tiles[Terminal])
        assertEquals(plan.tiles[Terminal], moved.tiles[Music])
        assertEquals(plan.tiles[Files], moved.tiles[Files])
    }

    @Test fun gapAndDividerTrackScaleTogether() {
        val scene = HyprLayout("desk", style = HyprStyle(gap = 16))
        val plan = windowPlan(scene, 754, 1580, 2f, 1f)
        val top = plan.tiles.getValue(Terminal)
        val left = plan.tiles.getValue(Files)
        val right = plan.tiles.getValue(Music)
        assertEquals(32, left.y - top.height)
        assertEquals(32, right.x - left.width)
        assertEquals(32, plan.handles[0].track.height)
        assertEquals(32, plan.handles[1].track.width)
        assertEquals(0, windowPlan(scene.toggle(Files), 754, 1580, 2f, 1f).handles.size)
    }

    @Test fun defaultGeometryRotatesAndFillsEmptyTiles() {
        val scene = HyprLayout("desk")
        val p = windowPlan(scene, 377, 790, 1f, 1f)
        assertEquals(WindowBox(0,0,377,383), p.tiles[Terminal])
        assertEquals(WindowBox(0,391,188,399), p.tiles[Files])
        assertEquals(WindowBox(196,391,181,399), p.tiles[Music])
        assertEquals(2, p.handles.size)
        val l = windowPlan(scene,790,377,1f,1f)
        assertEquals(WindowBox(0,0,383,377), l.tiles[Terminal])
        assertEquals(WindowBox(391,0,399,188),l.tiles[Files])
        assertEquals(WindowBox(391,196,399,181),l.tiles[Music])
        val pair = windowPlan(scene.hide(Music),377,790,1f,1f)
        assertEquals(WindowBox(0,391,377,399),pair.tiles[Files])
        val one = windowPlan(scene.hide(Music).hide(Terminal),377,790,1f,1f)
        assertEquals(WindowBox(0,0,377,790),one.tiles[Files])
        assertTrue(windowPlan(scene.copy(hidden=HyprWindow.entries.toSet()),377,790,1f,1f).tiles.isEmpty())
    }

    @Test fun smallDisplayUsesSwitcherAndClampsDrag() {
        val scene = HyprLayout("desk", primary = .1f, secondary = .9f).show(Music)
        val plan = windowPlan(scene,304,578,1f,1.6f)
        assertTrue(plan.switcher)
        assertEquals(listOf(Music), plan.tiles.keys.toList())
        val wide = windowPlan(scene,377,790,1f,1f)
        assertTrue(wide.tiles.getValue(Terminal).height >= 160)
        assertTrue(wide.tiles.getValue(Music).width >= 132)
        assertTrue(wide.handles[0].range.contains(wide.handles[0].ratio(-500f)))
        assertTrue(wide.handles[1].range.contains(wide.handles[1].ratio(500f)))
        val ime = windowPlan(HyprLayout("desk"),377,310,1f,1f,typing = true)
        assertEquals(setOf(Terminal), ime.tiles.keys)
        assertFalse(ime.switcher)
    }

    @Test fun landscapeUsesAllThreeWindowsUntilTheKeyboardOpens() {
        val scene = HyprLayout("desk")
        val landscape = windowPlan(scene, 836, 331, 1f, 1f)
        assertEquals(3, landscape.tiles.size)
        assertEquals(landscape.tiles[Music]?.x, landscape.tiles[Files]?.x)
        val ime = windowPlan(scene, 836, 80, 1f, 1f, typing = true)
        assertEquals(WindowBox(0, 0, 836, 80), ime.tiles[Terminal])
        assertEquals(landscape, windowPlan(scene, 836, 331, 1f, 1f))
    }

    @Test fun noIntersectingCellsAtAnySize() {
        for (width in listOf(1,63,152,304,377,621,900,1650)) for (height in listOf(1,79,148,220,415,702,1430)) {
            for (fs in listOf(1f,1.6f)) for (fraction in listOf(.11f,.49f,.85f)) {
                val plan = windowPlan(HyprLayout("desk", primary = fraction, secondary = fraction),width,height,1f,fs)
                val rects = plan.tiles.values
                for (a in rects) {
                    assertTrue(a.width > 0 && a.height > 0 && a.x >= 0 && a.y >= 0)
                    assertTrue(a.x + a.width <= width && a.y + a.height <= height)
                    for (b in rects) if (a !== b) {
                        assertTrue(a.x + a.width <= b.x || b.x + b.width <= a.x || a.y + a.height <= b.y || b.y + b.height <= a.y)
                    }
                }
            }
        }
    }
}
