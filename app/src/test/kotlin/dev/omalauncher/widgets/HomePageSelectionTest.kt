package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Test

class HomePageSelectionTest {
    @Test fun followsOwlFacesAndBothKindsOfDesktopWhenRenumbered() {
        val reordered = listOf(0, -1, 2, 1)
        assertEquals(-1, arrangedHome(reordered, 2, 0))
        assertEquals(0, arrangedHome(reordered, 2, -1))
        assertEquals(1, arrangedHome(reordered, 2, 2))
        assertEquals(2, arrangedHome(reordered, 2, 1))
    }

    @Test fun deletionFollowsTheSurvivingPageOrPicksTheNearest() {
        assertEquals(1, arrangedHome(listOf(0, 2), 1, 2))
        assertEquals(2, arrangedHome(listOf(0, 1, 3), 1, 2))
        assertEquals(1, arrangedHome(listOf(0, 1), 1, 2))
        assertEquals(0, arrangedHome(listOf(-1), 1, 1))
    }
}
