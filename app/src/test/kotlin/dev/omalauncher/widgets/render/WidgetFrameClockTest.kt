package dev.omalauncher.widgets.render

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetFrameClockTest {
    @Test fun anEarlyTickDoesNotResetTheNextDeadline() {
        for (hz in listOf(60, 90, 120, 144)) {
            for (fps in listOf(1, 5, 8, 10, 15, 20, 24, 30, 60)) {
                val clock = WidgetFrameClock(0)
                val period = 1_000_000_000L / fps
                val timestamps = (1..hz * 10).map { it * 1_000_000_000L / hz }.filter { clock.advance(it, period) }
                assertTrue("$hz Hz, $fps fps, ${timestamps.size} ticks", timestamps.size in (fps * 10 - 1)..(fps * 10 + 1))
                if (fps <= hz / 3) {
                    assertTrue("$hz Hz, $fps fps", timestamps.zipWithNext().all { (a, b) -> b - a > 1_000_000_000L / hz + 1 })
                }
            }
        }
    }

    @Test fun fasterRateAndReturnFromBackgroundResyncWithoutCatchUpBurst() {
        val clock = WidgetFrameClock(0)
        assertTrue(clock.advance(0, 1000))
        assertTrue(clock.advance(10, 100))
        assertFalse(clock.advance(20, 100))
        assertTrue(clock.advance(1500, 100))
        assertFalse(clock.advance(1510, 100))
        assertTrue(clock.advance(1575, 100))
        assertFalse(clock.advance(1580, 100))
    }
}
