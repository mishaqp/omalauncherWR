package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.HyprWindow.Files
import dev.omalauncher.widgets.HyprWindow.Music
import dev.omalauncher.widgets.HyprWindow.Terminal
import dev.omalauncher.widgets.TileMode
import org.junit.Assert.*
import org.junit.Test

class WindowSnapGestureTest {
    private fun layout(s: HyprLayout) = windowPlan(s, 360, 720, 1f, 1f)

    @Test fun draggingAcrossTheTopRowDoesNotAccidentallyDockToTheWholeScreen() {
        val scene = HyprLayout("desk", order = HyprWindow.entries.take(4), mode = TileMode.Grid).toggleFloating(Terminal)
        val plan = layout(scene)
        fun drag(y: Float, dx: Float, dy: Float, previous: SnapTarget? = null) =
            plan.dragSnapTarget(Terminal, 90f, y, 360, 720, 1f, dx, dy, previous)
        val top = SnapTarget(Files, SnapSide.Top)
        assertEquals(top, drag(6f, 72f, .5f))
        assertEquals(top, drag(23f, 72f, .5f))
        assertEquals(top, drag(28f, 72f, .5f, top))
        assertNull(drag(30f, 72f, .5f, top))
        val outer = SnapTarget(null, SnapSide.Top)
        assertEquals(outer, drag(6f, 0f, -40f, top))
        assertEquals(outer, drag(16f, 0f, -30f, outer))
        assertEquals(top, drag(18f, 0f, -28f, outer))
        assertNull(drag(-1f, 0f, -47f, outer))
    }

    @Test fun crossingTheMidpointByLessThanAPixelKeepsThePreviewStable() {
        val scene = HyprLayout("desk").toggleFloating(Music)
        val plan = layout(scene)
        val track = plan.handles.single().track
        val center = track.y + track.height / 2f
        fun drag(offset: Float, previous: SnapTarget? = null) =
            plan.dragSnapTarget(Music, 180f, center + offset, 360, 720, 1f, 0f, 90f + offset, previous)
        val preview = drag(-1f)!!
        assertEquals(SnapTarget(Terminal, SnapSide.Bottom), preview)
        assertEquals(preview, drag(.5f, preview))
        assertEquals(SnapTarget(Files, SnapSide.Top), drag(3f, preview))
        assertEquals(SnapTarget(Files, SnapSide.Top), drag(.5f))
    }

    @Test fun consoleCenterSwapsOnlyWhenTheSourceIsTiled() {
        val scene = HyprLayout("desk")
        for (page in listOf(scene, scene.toggleFloating(Music))) {
            val plan = layout(page)
            val target = plan.dragSnapTarget(Music, 180f, 180f, 360, 720, 1f, 0f, -300f, null)
            if (page == scene) {
                assertEquals(SnapTarget(Terminal, null), target)
                val swapped = plan.proposal(page, Music, target!!, ::layout)!!
                assertTrue(swapped.swap)
                assertEquals(plan.tiles[Terminal], swapped.plan.tiles[Music])
                assertEquals(plan.tiles[Music], swapped.plan.tiles[Terminal])
                assertEquals(plan.tiles[Files], swapped.plan.tiles[Files])
            } else assertNull(target)
        }
    }
}
