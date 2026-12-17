package dev.omalauncher.ui.home

import dev.omalauncher.widgets.FloatRect
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TileMode
import dev.omalauncher.widgets.TileSpec
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class WindowFitTest {
    @Test fun removingFourthWindowAtLargeFontSizeKeepsTheThreeRemainingTilesVisible() {
        for (mode in TileMode.entries) {
            val four = HyprLayout(mode = mode, order = HyprWindow.entries.take(4))
            assertEquals(4, windowPlan(four, 344, 720, 1f, 1.6f).tiles.size)
            val scene = four.remove(HyprWindow.Extra1)
            val plan = windowPlan(scene, 344, 720, 1f, 1.6f)
            assertFalse(plan.switcher)
            assertEquals(scene.visible, plan.tiles.keys.toList())
            assertTrue(plan.tiles.values.all { it.width == 344 && it.height >= 224 })
        }
    }

    @Test fun fallbackUsesOnlyTheAvailableWorkspaceAndLeavesStoredSplitsIntact() {
        for (mode in TileMode.entries) {
            val scene = HyprLayout(mode = mode, order = HyprWindow.entries, docking = "hhv01v23v45",
                primary = .36f, secondary = .62f, splits = listOf(.28f, .64f, .73f))
            val original = windowPlan(scene, 650, 1140, 1f, 1f)
            assertTrue(original.docked)
            for ((width, height) in listOf(220 to 772, 808 to 180, 408 to 265)) {
                val compact = windowPlan(scene, width, height, 1f, 1f, landscape = false)
                assertFalse(compact.docked)
                assertEquals(6, compact.tiles.size)
                assertTrue(compact.tiles.values.all { it.width >= 128 && it.height >= 122 })
                assertTrue(compact.handles.all { it.resize(scene, it.ratio(0f)) === scene })
            }
            assertTrue(windowPlan(scene, 220, 771, 1f, 1f).switcher)
            assertEquals(original, windowPlan(HyprLayout.decode(scene.encode()), 650, 1140, 1f, 1f))
        }
    }

    @Test fun noTwoWindowSplitProvidesAOnePixelContentArea() {
        for (mode in TileMode.entries) for (density in listOf(.75f, 1f, 2.625f, 4f)) {
            val scene = HyprLayout(mode = mode, order = HyprWindow.entries.take(2))
            val length = (720 * density).roundToInt()
            for ((w, h) in listOf(1 to length, length to 1)) {
                assertTrue(windowPlan(scene, w, h, density, 1f).switcher)
            }
        }
    }

    @Test fun decorationAndLargeTextUseTheSameMinimumForResizePreviewAndCommit() {
        val float = TileSpec(TileContent.Files, floating = FloatRect(.9f, .9f, .1f, .1f))
        val style = HyprStyle(border = 2, inactiveBorder = 6, padding = 16)
        val scene = HyprLayout.empty().copy(style = style).add(float)!!
        val id = scene.focus!!
        for (density in listOf(.75f, 1f, 2.625f, 4f)) for (scale in listOf(1f, 1.6f, 2f)) {
            val width = (410 * density).roundToInt()
            val height = (700 * density).roundToInt()
            val plan = windowPlan(scene, width, height, density, scale)
            val box = plan.tiles.getValue(id)
            val frame = 2 * ((6 * density).roundToInt() + (16 * density).roundToInt())
            val header = (windowHeaderHeightDp(style.title, scale) * density).roundToInt()
            assertTrue(box.width - frame >= (96 * density).roundToInt())
            assertTrue(box.height - frame - header >= (64 * density).roundToInt())
            assertEquals(width, box.x + box.width)
            assertEquals(height, box.y + box.height)
            val min = plan.floatMinimum
            assertEquals(box, box.resized(-9000f, -9000f, width, height, density, min))
            assertEquals(box, box.resized(9000f, 9000f, width, height, density, min))
            val saved = scene.edit(id, float.copy(floating = box.normalized(width, height)))
            val restored = HyprLayout.decode(saved.encode())
            assertEquals(box, windowPlan(restored, width, height, density, scale).tiles[id])
            assertEquals(WindowBox(0, 0, 1, 1), windowPlan(scene, 1, 1, density, scale).tiles[id])
            assertEquals(plan, windowPlan(scene, width, height, density, scale))
        }
    }
}
