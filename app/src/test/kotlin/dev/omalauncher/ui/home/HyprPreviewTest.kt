package dev.omalauncher.ui.home

import dev.omalauncher.widgets.HyprBar
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.HyprWindow.Files
import dev.omalauncher.widgets.HyprWindow.Music
import dev.omalauncher.widgets.HyprWindow.Terminal
import dev.omalauncher.widgets.ratioAt
import org.junit.Assert.*
import org.junit.Test

class HyprPreviewTest {
    @Test fun panelDockAndPaddingReduceTheAvailableViewport() {
        val style = HyprStyle(outerGap = 9, bar = HyprBar(height = 44, margin = 3, floating = true))
        val scene = HyprLayout("desk", style = style, dock = true)
        val preview = previewLayout(scene, 640, 1136, 2f, 1f)
        assertEquals(604, preview.width)
        assertEquals(875, preview.height)
        assertEquals(windowPlan(scene, 604, 875, 2f, 1f), preview.plan)
        val bare = previewLayout(scene.copy(barVisible = false, dock = false), 640, 1136, 2f, 1f)
        assertEquals(1100, bare.height)
        assertEquals(1100 - 124, previewLayout(scene.copy(barVisible = false), 1200, 1136, 2f, 1f).height)
    }

    @Test fun hiddenAncestorLeavesOneVisibleSliderForTheNestedSplit() {
        val scene = HyprLayout("desk", order = listOf(Music, Terminal, Files), docking = "hv201").hide(Files)
        val preview = previewLayout(scene, 376, 788, 1f, 1f)
        val handle = preview.plan.handles.single()
        assertEquals(1, handle.index)
        val resized = handle.storeRatio(scene, .4f)
        assertEquals(.4f, resized.ratioAt(handle.index))
        assertEquals(scene.primary, resized.primary)
        val updated = previewLayout(resized, 376, 788, 1f, 1f)
        assertTrue(updated.plan.tiles.getValue(Music).width < preview.plan.tiles.getValue(Music).width)
        val free = previewLayout(resized.toggleFloating(Music), 376, 788, 1f, 1f)
        assertTrue(free.plan.handles.isEmpty())
    }

    @Test fun smallDisplayUsesTheSameSwitcherAsTheDesktop() {
        val desk = HyprLayout("desk", dock = true)
        val preview = previewLayout(desk, 310, 460, 1f, 1f)
        assertTrue(preview.plan.switcher)
        assertFalse(previewLayout(desk.copy(dock = false), 310, 460, 1f, 1f).plan.switcher)
    }
}
