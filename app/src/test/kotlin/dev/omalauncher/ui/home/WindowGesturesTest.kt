package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileMode
import org.junit.Assert.*
import org.junit.Test

class WindowGesturesTest {
    @Test fun eachHeaderExchangeHitsTheNeighborAtItsLatestPosition() {
        val first = HyprLayout("desk", mode = TileMode.Master)
        var scene = first
        fun layout(page: HyprLayout) = windowPlan(page, 688, 1048, 2f, 1f)
        val slot = HyprWindow.Files
        repeat(4) {
            val plan = layout(scene)
            val workspace = TileLayout(scene, plan, 688, 1048, 2f, null, null, ::layout)
            val source = plan.tiles.getValue(slot).rect()
            val target = plan.tiles.getValue(HyprWindow.Music).rect()
            val drag = WindowDrag(slot, source, Offset(source.center.x, source.top + 50f), null)
            drag.position = target.center
            workspace.move(drag)
            val exchange = checkNotNull(drag.proposal)
            assertTrue(exchange.swap)
            workspace.move(drag)
            assertSame(exchange, drag.proposal)
            scene = exchange.scene
            assertEquals(layout(scene), exchange.plan)
            assertEquals(target, exchange.plan.tiles.getValue(slot).rect())
            assertEquals(source, exchange.plan.tiles.getValue(HyprWindow.Music).rect())
        }
        assertEquals(first.order, scene.order)
        assertEquals(layout(first), layout(scene))
    }

    @Test fun grabUsesDrawnGripAndSameScreenAxisEvenWithNoGap() {
        for (gap in listOf(0, 10)) for ((w, h) in listOf(390 to 830, 840 to 410)) {
            val scene = HyprLayout(style = HyprStyle(gap = gap), order = HyprWindow.entries.take(2))
            fun plan(page: HyprLayout) = windowPlan(page, w, h, 1f, 1f)
            val layout = plan(scene)
            val handle = layout.handles.single()
            val track = handle.track
            val drawn = if (handle.horizontal) track.copy(y = track.y - 60) else track.copy(x = track.x - 60)
            val x = drawn.x + drawn.width / 2f
            val y = drawn.y + drawn.height / 2f
            assertEquals(0, layout.dividerAt(x, y, 1f) { drawn })
            assertNull(layout.dividerAt(track.x + track.width / 2f, track.y + track.height / 2f, 1f) { drawn })
            val grab = if (handle.horizontal) y else x
            val axis = if (handle.horizontal) drawn.y else drawn.x
            val drag = DividerDrag(scene, layout, 0, grab, axis.toFloat(), ::plan)
            val moved = drag.move(grab + 18f).handles.single().track
            assertEquals(axis + 18, if (handle.horizontal) moved.y else moved.x)
            assertSame(layout, drag.move(grab + .2f, true))
            assertSame(scene, drag.scene)
        }
    }

    @Test fun repeatingALimitReusesThePlanAndReversingLeavesItImmediately() {
        val scene = HyprLayout(order = HyprWindow.entries, mode = TileMode.Grid)
        fun plan(page: HyprLayout) = windowPlan(page, 1080, 2160, 3f, 1f)
        val actual = plan(scene)
        val grip = actual.handles.first().track.y.toFloat()
        var layouts = 0
        val drag = DividerDrag(scene, actual, 0, grip, grip) { layouts++; plan(it) }
        val low = drag.move(-1f)
        repeat(240) { assertSame(low, drag.move(-it.toFloat())) }
        assertEquals(1, layouts)
        val high = drag.move(2500f)
        assertSame(high, drag.move(2400f))
        assertEquals(2, layouts)
        assertSame(actual, drag.move(grip))
        assertEquals(2, layouts)
        assertTrue(drag.move(grip + 27f, true).handles.first().track.y == grip.toInt() + 27)
        assertEquals(plan(drag.scene), drag.plan)
    }

    @Test fun aTrackTakesOnlyItsOwnGripOrGutter() {
        val scene = HyprLayout(order = HyprWindow.entries, mode = TileMode.Grid)
        val plan = windowPlan(scene, 1080, 2160, 3f, 1f)
        fun at(x: Float, y: Float) = plan.dividerAt(x, y, 3f) { plan.handles[it].track }
        for ((i, handle) in plan.handles.withIndex()) {
            val t = handle.track
            assertEquals(i, at(t.x + t.width / 2f, t.y + t.height / 2f))
        }
        for (t in plan.tiles.values) assertNull(at(t.x + t.width / 2f, t.y + t.height / 2f))
        val first = plan.handles.first().track
        assertEquals(0, at(1f, first.y + first.height / 2f))
        assertNull(at(1f, first.y - 2f))
    }
}
