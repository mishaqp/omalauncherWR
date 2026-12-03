package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BottomPanelTest {
    @Test
    fun hiddenOrCustomPanelWithSwipeUpOffLeavesAMenuEntryToTheDrawer() {
        assertTrue(BottomPanel.Hidden.drawerMenuFallback(Gestures.NONE))
        assertTrue(BottomPanel.Custom.drawerMenuFallback(Gestures.NONE))
        assertFalse(BottomPanel.Standard.drawerMenuFallback(Gestures.NONE))
        assertFalse(BottomPanel.Hidden.drawerMenuFallback("drawer.owl"))
    }

    @Test
    fun fullscreenFaceWithSwipeUpOffGetsTheDrawerMenuEntryEvenInStandardMode() {
        assertTrue(BottomPanel.Standard.drawerMenuFallback(Gestures.NONE, onFace = true))
        assertFalse(BottomPanel.Standard.drawerMenuFallback(Gestures.NONE, onFace = false))
        assertFalse(BottomPanel.Standard.drawerMenuFallback("drawer.owl", onFace = true))
    }

    @Test
    fun backOpensTheDrawerMenuOnlyOnAnIdleFullscreenFaceWithSwipeUpDisabled() {
        fun fallback(swipeUp: String, onFace: Boolean) = offerFaceDrawerMenuOnBack(
            swipeUp = swipeUp,
            onFace = onFace,
            launcherCovered = false,
            homeBusy = false,
            imeVisible = false,
        )

        assertTrue(fallback(Gestures.NONE, onFace = true))
        assertFalse(fallback("drawer.owl", onFace = true))
        assertFalse(fallback(Gestures.NONE, onFace = false))
    }

    @Test
    fun backLeavesTheDrawerMenuClosedWhenNavigationLockOrImeAlreadyOwnsBack() {
        assertFalse(offerFaceDrawerMenuOnBack(Gestures.NONE, onFace = true, launcherCovered = true, homeBusy = false, imeVisible = false))
        assertFalse(offerFaceDrawerMenuOnBack(Gestures.NONE, onFace = true, launcherCovered = false, homeBusy = true, imeVisible = false))
        assertFalse(offerFaceDrawerMenuOnBack(Gestures.NONE, onFace = true, launcherCovered = false, homeBusy = false, imeVisible = true))
    }

    @Test
    fun onlyCustomModeUsesTheWidget() {
        assertEquals(BottomPanel.Custom, BottomPanel.resolve("custom", customReady = true))
        assertEquals(BottomPanel.Standard, BottomPanel.resolve("standard", customReady = true))
        assertEquals(BottomPanel.Hidden, BottomPanel.resolve("hidden", customReady = true))
    }

    @Test
    fun unavailableCustomWidgetFallsBackToTheStandardBar() {
        assertEquals(BottomPanel.Standard, BottomPanel.resolve("custom", customReady = false))
        assertEquals(BottomPanel.Hidden, BottomPanel.resolve("hidden", customReady = false))
    }

    @Test
    fun customAndHiddenModesKeepTheirHomeContentDuringADrawerDragOnTilePages() {
        assertEquals(BottomPanel.Content.Widget, BottomPanel.Custom.content(drawerShown = false, drawerCommitted = false, faceShowing = false))
        assertEquals(BottomPanel.Content.Widget, BottomPanel.Custom.content(drawerShown = true, drawerCommitted = false, faceShowing = false))
        assertEquals(BottomPanel.Content.None, BottomPanel.Hidden.content(drawerShown = false, drawerCommitted = false, faceShowing = false))
        assertEquals(BottomPanel.Content.None, BottomPanel.Hidden.content(drawerShown = true, drawerCommitted = false, faceShowing = false))
    }

    @Test
    fun committedDrawerOnATilePageShowsOnlyAppSearchInHiddenAndCustomModes() {
        for (panel in listOf(BottomPanel.Hidden, BottomPanel.Custom)) {
            assertEquals(BottomPanel.Content.AppSearch, panel.content(drawerShown = true, drawerCommitted = true, faceShowing = false))
        }
        assertEquals(BottomPanel.Content.Widget, BottomPanel.Custom.content(drawerShown = false, drawerCommitted = true, faceShowing = false))
        assertEquals(BottomPanel.Content.None, BottomPanel.Hidden.content(drawerShown = false, drawerCommitted = true, faceShowing = false))
    }

    @Test
    fun standardModeKeepsTheAgentInputOnTilePages() {
        assertEquals(BottomPanel.Content.Agent, BottomPanel.Standard.content(drawerShown = false, drawerCommitted = false, faceShowing = false))
        assertEquals(BottomPanel.Content.Agent, BottomPanel.Standard.content(drawerShown = true, drawerCommitted = true, faceShowing = false))
    }

    @Test
    fun aPartialOrCancelledDragOverAFaceDoesNotShowLauncherContent() {
        for (panel in listOf(BottomPanel.Custom, BottomPanel.Standard, BottomPanel.Hidden)) {
            assertEquals(panel.name, BottomPanel.Content.None, panel.content(drawerShown = true, drawerCommitted = false, faceShowing = true))
        }
    }

    @Test
    fun anOpenedDrawerOverAFaceShowsSearchInsteadOfTheHomePanel() {
        for (panel in BottomPanel.entries) {
            assertEquals(panel.name, BottomPanel.Content.AppSearch, panel.content(drawerShown = true, drawerCommitted = true, faceShowing = true))
        }
    }
}
