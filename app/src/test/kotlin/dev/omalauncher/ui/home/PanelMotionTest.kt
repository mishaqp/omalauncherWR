package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelMotionTest {
    @Test fun clampsSpringOvershootAndStopsAtRest() {
        for (start in listOf(-.1f, 0f)) {
            assertEquals(0f, panelOpacity(start), 0f)
            assertEquals(.34f, panelTravel(start), .00001f)
            assertEquals(0f, stripExit(start), 0f)
        }
        for (end in listOf(1f, 1.1f)) {
            assertEquals(1f, panelOpacity(end), 0f)
            assertEquals(0f, panelTravel(end), 0f)
            assertEquals(1f, stripExit(end), 0f)
        }
    }

    @Test fun keepsTouchMotionReversibleAndEasesIntoTheOpenPosition() {
        for (frames in listOf(60, 90, 120)) {
            for (i in 1..frames) {
                val previous = (i - 1f) / frames
                val current = i.toFloat() / frames
                assertTrue(panelOpacity(previous) <= panelOpacity(current))
                assertTrue(panelTravel(previous) >= panelTravel(current))
                assertTrue(stripExit(previous) <= stripExit(current))
                if (current >= .5f) assertEquals(1f, stripExit(current), 0f)
            }
        }
        assertTrue(panelTravel(.9f) < .02f)
    }
}
