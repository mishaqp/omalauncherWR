package dev.omalauncher.widgets

import android.content.ComponentName
import androidx.compose.ui.unit.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceFrameTest {
    @Test fun centersPercentWidthAndKeepsDpMarginOnTwoScreens() {
        val frame = requireNotNull(FaceFrame.parse(listOf("80%", "88dp", "center", "bottom-16dp")))
        assertEquals(IntRect(92, 592, 732, 768), frame.resolve(FaceViewport(12, 20, 800, 780, 2f)))
        assertEquals(IntRect(56, 416, 456, 548), frame.resolve(FaceViewport(6, 12, 500, 560, 1.5f)))
    }

    @Test fun invalidInputAndOutOfBoundsAreRejectedWithoutDestroyingSavedLayout() {
        fun frame(width: String) = FaceFrame.parse(listOf(width, "88dp", "8dp", "32dp"))
        for (width in listOf("0%", "101%", "NaNdp", "Infinitydp", "1e9dp", "8")) assertNull(frame(width))
        val saved = requireNotNull(frame("300dp"))
        val small = FaceViewport(0, 0, 200, 300, 1f)
        assertNull(saved.resolve(small))
        assertEquals(IntRect(0, 32, 200, 120), saved.resolve(small, fit = true))
        assertEquals(IntRect(8, 32, 308, 120), saved.resolve(small.copy(width = 360)))
    }

    @Test fun aGridCellAndAFreeFrameUseTheSamePixelSpaceEvenWhenTurned() {
        val grid = HomeGridMetrics(Screen.MAIN, 4, 8, Triple(100f, 60f, 10), true, FaceViewport(12, 20, 790, 230, 2f))
        val cell = grid.gridRect(Cell(1, 2, 1, 1))!!
        assertEquals(IntRect(212, 80, 302, 130), cell)
        assertTrue(cell.intersectsFrame(IntRect(300, 100, 350, 150)))
        assertFalse(cell.intersectsFrame(IntRect(302, 100, 350, 150)))
        assertEquals(grid.gridRect(Cell(3, 7, 1, 1)), grid.gridRect(Cell(14, 30, 1, 1)))
    }

    @Test fun shrinkingKeepsOverlappingFramesAndTheHigherIdPaintsLast() {
        val provider = ComponentName("org.kustom.widget", "org.kustom.widget.Widget")
        val low = AndroidWidget(42, 0, provider, "Left", 1 to 1, 1 to 1, faceLayer = true)
        val high = low.copy(id = 43, label = "Right")
        val left = requireNotNull(FaceFrame.parse(listOf("160dp", "40dp", "0dp", "0dp")))
        val right = requireNotNull(FaceFrame.parse(listOf("160dp", "40dp", "right", "0dp")))
        val small = FaceViewport(12, 20, 200, 400, 1f)
        val wide = small.copy(width = 400)
        assertTrue(left.resolve(small, fit = true)!!.intersectsFrame(right.resolve(small, fit = true)!!))
        assertEquals(listOf(42, 43), faceLayersForDrawing(listOf(high, low)).map(AndroidWidget::id))
        assertFalse(left.resolve(wide)!!.intersectsFrame(right.resolve(wide)!!))
    }

    @Test fun a300dpViewportSeparatesTwoFramesThatFitSideBySideAt500dp() {
        val frames = mapOf(43 to frame("220dp", "80dp", "right", "0dp"), 42 to frame("220dp", "80dp", "0dp", "0dp"))
        val wide = FaceViewport(12, 20, 500, 300, 1f)
        val narrow = wide.copy(width = 300)
        val original = mapOf(42 to IntRect(12, 20, 232, 100), 43 to IntRect(292, 20, 512, 100))
        assertEquals(original, resolveFaceFrames(wide, emptyList(), frames))
        assertEquals(mapOf(42 to IntRect(12, 20, 232, 100), 43 to IntRect(92, 100, 312, 180)), resolveFaceFrames(narrow, emptyList(), frames))
        assertEquals(original, resolveFaceFrames(wide, emptyList(), frames))
    }

    @Test fun transientPlacementAvoidsGridCellsAndDoesNotMoveAnUncontestedFrame() {
        val viewport = FaceViewport(12, 20, 300, 400, 1f)
        val grid = HomeGridMetrics(Screen.MAIN, 3, 5, Triple(100f, 80f, 0), false, viewport)
        val gridCell = requireNotNull(grid.gridRect(Cell(0, 2, 3, 1)))
        val frames = mapOf(
            42 to frame("220dp", "80dp", "0dp", "0dp"),
            43 to frame("220dp", "80dp", "right", "0dp"),
            44 to frame("220dp", "80dp", "0dp", "80dp"),
        )
        val shown = resolveFaceFrames(viewport, listOf(gridCell), frames)
        assertEquals(IntRect(92, 260, 312, 340), shown[43])
        assertEquals(IntRect(12, 100, 232, 180), shown[44])
    }

    @Test fun anImpossibleFitKeepsBothFramesAtTheirFittedSizeAndAnchor() {
        val viewport = FaceViewport(12, 20, 300, 80, 1f)
        val frames = mapOf(42 to frame("220dp", "80dp", "0dp", "0dp"), 43 to frame("220dp", "80dp", "right", "0dp"))
        assertEquals(mapOf(42 to IntRect(12, 20, 232, 100), 43 to IntRect(92, 20, 312, 100)), resolveFaceFrames(viewport, emptyList(), frames))
    }

    @Test fun twoCenteredFramesCanBothShiftWhenNeitherFitsAroundTheOtherAnchor() {
        val viewport = FaceViewport(12, 20, 300, 150, 1f)
        val frames = mapOf(42 to frame("220dp", "70dp", "0dp", "center"), 43 to frame("220dp", "70dp", "right", "center"))
        assertEquals(mapOf(42 to IntRect(12, 20, 232, 90), 43 to IntRect(92, 90, 312, 160)), resolveFaceFrames(viewport, emptyList(), frames))
    }

    private fun frame(vararg words: String) = requireNotNull(FaceFrame.parse(words.toList()))
}
