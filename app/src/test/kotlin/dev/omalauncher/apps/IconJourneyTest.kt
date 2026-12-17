package dev.omalauncher.apps

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test

class IconJourneyTest {
    @Test fun centersInsideMeasuredIconInsteadOfUsingTheFingerOrIncludingTheLabel() {
        assertEquals(IconFrame(60, 300, 64), iconFrame(40, 300, 104, 64, 500, 1000))
        assertEquals(IconFrame(30, 320, 64), iconFrame(30, 300, 64, 104, 500, 1000))
        assertEquals(IconFrame(436, 936, 64), iconFrame(436, 936, 64, 64, 500, 1000))
    }

    @Test fun neverTargetsTheNextPageOrAnIconClippedAfterRotation() {
        assertNull(iconFrame(-1, 200, 80, 80, 540, 920))
        assertNull(iconFrame(461, 200, 80, 80, 540, 920))
        assertNull(iconFrame(1, 600, 80, 80, 920, 540))
        assertNull(iconFrame(1, 10, 0, 0, 920, 540))
        assertNull(iconFrame(Int.MAX_VALUE, 10, 80, 80, 920, 540))
    }

    @Test fun onlyMostRecentTapCanSupplyOnePosition() {
        val trip = IconJourney<Any>()
        val source = Any()
        trip.start("browser", 100, Any())
        trip.start("notes", 200, source)
        assertSame(source, trip.take("notes", 5_000))
        assertNull(trip.take("notes", 5_010))
        assertNull(trip.take("browser", 5_020))
    }

    @Test fun wrongOrStaleTargetCannotBeProbedOrReused() {
        val trip = IconJourney<String>()
        trip.start("notes", 100, "dock")
        assertNull(trip.take("other", 110))
        assertNull(trip.take("notes", 111))
        trip.start("notes", 100, "dock")
        assertNull(trip.take("notes", 1_800_101))
        trip.start("notes", 100, "dock")
        assertNull(trip.take("notes", 90))
        trip.start("notes", 100, "dock")
        trip.clear()
        assertNull(trip.take("notes", 120))
    }

    @Test fun allowAnOngoingSessionButDiscardAnOldLaunchAfterBackOrUnlock() {
        val trip = IconJourney<String>()
        trip.start("browser", 100, "desktop")
        assertEquals("desktop", trip.take("browser", 600_000))
        trip.start("browser", 100, "desktop")
        trip.regainedFocus(300)
        trip.regainedFocus(770)
        assertNull(trip.take("browser", 801))
    }

    @Test fun acceptQuickstepWhenHomeHasAlreadyGainedFocusInThisTransition() {
        val trip = IconJourney<String>()
        trip.start("browser", 100, "desktop")
        trip.regainedFocus(300)
        assertEquals("desktop", trip.take("browser", 333))
        trip.start("notes", 900, "dock")
        assertEquals("dock", trip.take("notes", 4000))
    }

    @Test fun returningFromQuickstepOrTranslucentAppIsNotASecondHomePress() {
        assertTrue(repeatHome(false, true, Intent.FLAG_ACTIVITY_NEW_TASK, false))
        assertFalse(repeatHome(false, true, Intent.FLAG_ACTIVITY_NEW_TASK, true))
        assertFalse(repeatHome(false, false, 0, false))
        assertFalse(repeatHome(false, true, Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT, false))
        assertFalse(repeatHome(true, true, 0, false))
    }
}
