package dev.omalauncher.ui.home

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
