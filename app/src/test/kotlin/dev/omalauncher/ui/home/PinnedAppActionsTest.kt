package dev.omalauncher.ui.home

import androidx.compose.ui.unit.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinnedAppActionsTest {
    @Test fun onlyAnOptedInLocalUserAppCanBeStopped() {
        assertTrue(canStopPinnedApp(true, true, "launcher", "other", false))
        assertFalse(canStopPinnedApp(false, true, "launcher", "other", false))
        assertFalse(canStopPinnedApp(true, false, "launcher", "other", false))
        assertFalse(canStopPinnedApp(true, true, "launcher", "launcher", false))
        assertFalse(canStopPinnedApp(true, true, "launcher", "other", true))
        assertFalse(canStopPinnedApp(true, true, "launcher", "", false))
    }

    @Test fun freeformWindowsRespectTheVisibleFrameIncludingItsOrigin() {
        assertEquals(IntRect(122, 392, 1098, 2360), freeformBounds(IntRect(0, 64, 1220, 2688)))
        assertEquals(IntRect(208, 126, 1808, 774), freeformBounds(IntRect(8, 18, 2008, 882)))
    }

    @Test fun noLaunchBoundsForAnEmptyOrInvalidFrame() {
        assertNull(freeformBounds(IntRect(0, 0, 0, 2000)))
        assertNull(freeformBounds(IntRect(0, 200, 2000, 0)))
    }
}
