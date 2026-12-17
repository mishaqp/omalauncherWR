package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.HyprWindow.Files
import dev.omalauncher.widgets.HyprWindow.Music
import dev.omalauncher.widgets.HyprWindow.Terminal
import dev.omalauncher.widgets.TileMode
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.roundToInt

class WindowSnapGeometryTest {
    private val screens = listOf(360 to 720, 344 to 620, 384 to 710, 720 to 360, 820 to 1160, 344 to 450)
    private val WindowBox.centerX get() = x + width / 2
    private val WindowBox.centerY get() = y + height / 2

    private fun assertAdjacent(source: WindowBox, neighbor: WindowBox, side: SnapSide, gap: Int) {
        val first = if (side.before) source else neighbor
        val second = if (side.before) neighbor else source
        if (side.horizontal) {
            assertEquals(first.y + first.height + gap, second.y)
            assertTrue(first.x < second.x + second.width && second.x < first.x + first.width)
        } else {
            assertEquals(first.x + first.width + gap, second.x)
            assertTrue(first.y < second.y + second.height && second.y < first.y + first.height)
        }
    }

    @Test fun everyAcceptedLocalTargetTouchesTheChosenNeighborOnTheRequestedSide() {
        var targets = 0
        var accepted = 0
        for ((width, height) in screens) {
            fun layout(scene: HyprLayout) = windowPlan(scene, width, height, 1f, 1f)
            for (count in 2..6) for (mode in TileMode.entries) {
                val original = HyprLayout("desk", mode = mode, order = HyprWindow.entries.take(count))
                for (id in original.order) for (floating in listOf(false, true)) {
                    val scene = if (floating) original.toggleFloating(id) else original
                    val plan = layout(scene)
                    val hits = mutableSetOf<SnapTarget>()
                    fun probe(x: Int, y: Int) {
                        val target = plan.snapTarget(id, x.toFloat(), y.toFloat(), width, height, 1f) ?: return
                        if (target.neighbor != null && target.side != null) hits += target
                    }
                    for ((other, rect) in plan.tiles) {
                        if (other == id) continue
                        for (offset in listOf(2, 25)) {
                            probe(rect.centerX, rect.y + offset)
                            probe(rect.centerX, rect.y + rect.height - offset)
                            probe(rect.x + offset, rect.centerY)
                            probe(rect.x + rect.width - offset, rect.centerY)
                        }
                    }
                    plan.handles.forEach { probe(it.track.centerX, it.track.centerY) }
                    targets += hits.size
                    for (target in hits) {
                        val result = plan.proposal(scene, id, target, ::layout) ?: continue
                        accepted++
                        assertEquals(plan.tiles.keys, result.plan.tiles.keys)
                        assertEquals(layout(result.scene), result.plan)
                        assertEquals(scene.order - id, result.scene.order - id)
                        assertEquals(scene.spec(id).uid, result.scene.spec(id).uid)
                        assertNull(result.scene.spec(id).floating)
                        val placed = result.plan.tiles
                        assertAdjacent(placed.getValue(id), placed.getValue(target.neighbor!!), target.side!!, 8)
                    }
                }
            }
        }
        assertEquals(7_915, targets)
        assertTrue("Accepted $accepted of $targets targets", accepted >= 6_764)
    }

    @Test fun theGutterUsesTheActualPixelGapAtEachDensity() {
        val initial = HyprLayout("desk").toggleFloating(Music)
        for (dp in listOf(0, 3, 8, 15)) for (density in listOf(1f, 1.65f, 2.625f, 3f)) {
            fun layout(s: HyprLayout) = windowPlan(s, (360 * density).roundToInt(), (800 * density).roundToInt(), density, 1f)
            val scene = initial.copy(style = initial.style.copy(gap = dp))
            val plan = layout(scene)
            val inserted = plan.proposal(scene, Music, SnapTarget(Terminal, SnapSide.Bottom), ::layout)!!
            val tiles = inserted.plan.tiles
            val gap = (dp * density).roundToInt()
            assertAdjacent(tiles.getValue(Music), tiles.getValue(Terminal), SnapSide.Bottom, gap)
            assertAdjacent(tiles.getValue(Music), tiles.getValue(Files), SnapSide.Top, gap)
        }
    }

    @Test fun noPreviewOnTheWrongAxisOrAcrossAFloatingObstacle() {
        val scene = HyprLayout("desk").hide(Music).toggleFloating(Files)
        fun narrow(s: HyprLayout) = windowPlan(s, 260, 640, 1f, 1f)
        val plan = narrow(scene)
        for (edge in listOf(SnapSide.Left, SnapSide.Right)) {
            assertNull(plan.proposal(scene, Files, SnapTarget(null, edge), ::narrow))
        }
        assertNull(plan.proposal(scene, Terminal, SnapTarget(Files, SnapSide.Left), ::narrow))
        assertNull(plan.proposal(scene, Files, SnapTarget(Music, SnapSide.Top), ::narrow))
        assertNull(plan.proposal(scene, Files, SnapTarget(Terminal, null), ::narrow))
    }

    @Test fun insertingNextToASubtreeKeepsHiddenSlotsAndUnclampedRatios() {
        val scene = HyprLayout("desk", order = HyprWindow.entries.take(4), docking = "h0h1v23", primary = .15f)
            .hide(HyprWindow.Extra1).toggleFloating(Music)
        fun layout(s: HyprLayout) = windowPlan(s, 360, 720, 1f, 1f)
        val placed = layout(scene).proposal(scene, Music, SnapTarget(Files, SnapSide.Left), ::layout)!!
        assertTrue('3' in placed.scene.docking)
        assertEquals(scene.primary, placed.scene.primary)
        assertEquals(scene.hidden, placed.scene.hidden)
        assertEquals(scene.order - Music, placed.scene.order - Music)
        assertTrue(layout(placed.scene.show(HyprWindow.Extra1)).docked)
        assertEquals(placed.plan, layout(HyprLayout.decode(placed.scene.encode())))
    }

    @Test fun returningToTheSameSideOrEdgeKeepsTheUsersSplitRatio() {
        fun layout(s: HyprLayout) = windowPlan(s, 360, 720, 1f, 1f)
        for (tree in listOf("", "h01")) {
            val page = HyprLayout("desk", order = listOf(Terminal, Files), docking = tree, primary = .68f)
            val plan = layout(page)
            for (target in listOf(SnapTarget(Files, SnapSide.Top), SnapTarget(null, SnapSide.Top))) {
                val held = plan.proposal(page, Terminal, target, ::layout)!!
                assertEquals(page.show(Terminal), held.scene)
                assertEquals(plan, held.plan)
                assertEquals(held.plan, layout(held.scene))
            }
        }
    }

    @Test fun aFullEdgeFitsWhenTheRemainingRowsTurnIntoColumnsOrViceVersa() {
        for (side in SnapSide.entries) {
            val w = if (side.horizontal) 688 else 819
            val h = if (side.horizontal) 1048 else 644
            fun layout(page: HyprLayout) = windowPlan(page, w, h, 2f, 1f, landscape = !side.horizontal)
            val scene = HyprLayout("desk", mode = TileMode.Master).toggleFloating(Terminal)
            val result = checkNotNull(layout(scene).proposal(scene, Terminal, SnapTarget(null, side), ::layout))
            val moved = result.plan.tiles.getValue(Terminal)
            if (side.horizontal) {
                assertEquals(w, moved.width)
                assertEquals(if (side.before) 0 else h - moved.height, moved.y)
            } else {
                assertEquals(h, moved.height)
                assertEquals(if (side.before) 0 else w - moved.width, moved.x)
            }
            assertEquals(scene.order - Terminal, result.scene.order - Terminal)
            assertEquals(layout(result.scene), result.plan)
        }
    }
}
