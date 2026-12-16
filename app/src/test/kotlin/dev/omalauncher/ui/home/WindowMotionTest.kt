package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Rect
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.MotionCurve
import dev.omalauncher.widgets.MotionEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowMotionTest {
    @Test fun changingAndRestoringLayoutChooseTheSameControl() {
        val page = HyprLayout()
        val transitions = mapOf(
            MotionEffect.Zoom to page.toggle(HyprWindow.Music),
            MotionEffect.Drag to page.swap(HyprWindow.Music, HyprWindow.Files),
            MotionEffect.Layout to page.hide(HyprWindow.Terminal),
            MotionEffect.Resize to page.copy(primary = .7f),
        )
        for ((effect, next) in transitions) {
            assertEquals(effect, layoutEffect(page, next))
            assertEquals(effect, layoutEffect(next, page))
        }
        assertEquals(MotionEffect.Resize, layoutEffect(page, page.copy(secondary = .6f)))
    }

    @Test fun addingOrRemovingAWindowReflowsItsNeighborsEvenWhenDragIsDisabled() {
        val three = HyprLayout()
        val two = three.remove(HyprWindow.Music)
        assertEquals(MotionEffect.Layout, layoutEffect(three, two))
        assertEquals(MotionEffect.Layout, layoutEffect(two, three))
    }

    @Test fun dockingUsesDragEvenIfOnlyTheSplitAxisChanged() {
        val first = HyprLayout(docking = "h0v12")
        val second = first.copy(docking = "v0v12", primary = .6f)
        assertEquals(MotionEffect.Drag, layoutEffect(first, second))
        assertEquals(MotionEffect.Drag, layoutEffect(second, first))
        assertEquals(MotionEffect.Resize, layoutEffect(second, second.copy(secondary = .4f)))
        assertEquals(MotionEffect.Layout, layoutEffect(second, second.remove(HyprWindow.Music)))
    }

    @Test fun fractionalMotionKeepsBothAxesFlushAtSharedEdges() {
        for (frame in 0..120) {
            val t = frame / 120f
            val x = 349f + 107f * t
            val y = 287f - 43f * t
            val tile = Rect(35f * t, 89f * t, x, y)
            val neighbor = Rect(x + 5f, y + 9f, x + 120f, y + 140f)
            val origin = tile.windowPosition()
            val size = tile.windowSize()
            assertEquals(neighbor.windowPosition().x, origin.x + size.width + 5)
            assertEquals(neighbor.windowPosition().y, origin.y + size.height + 9)
        }
    }

    @Test fun swipeIsSymmetricAndContinuousAtPagerIndexBoundary() {
        for (curve in MotionCurve.entries) {
            assertEquals(0f, workspacePhase(0f, curve), 0f)
            assertEquals(1f, workspacePhase(-1.5f, curve), .00001f)
            for (step in 0..100) {
                val x = step / 100f
                val phase = workspacePhase(x, curve)
                assertTrue(phase in 0f..1.07f)
                assertEquals(phase, workspacePhase(-x, curve), .00001f)
                assertEquals(phase, workspacePhase(1 + (x - 1), curve), .00001f)
            }
        }
    }
}
