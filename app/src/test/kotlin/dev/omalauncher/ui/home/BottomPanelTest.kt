package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class BottomPanelTest {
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
    fun partialOrCancelledDrawerDragKeepsTheInputOffHome() {
        for (panel in listOf(BottomPanel.Hidden, BottomPanel.Custom)) {
            assertEquals(BottomPanel.Input.None, panel.input(drawerShown = false, drawerCommitted = false))
            assertEquals(BottomPanel.Input.None, panel.input(drawerShown = true, drawerCommitted = false))
        }
    }

    @Test
    fun committedDrawerShowsOnlyAppSearchInHiddenAndCustomModes() {
        for (panel in listOf(BottomPanel.Hidden, BottomPanel.Custom)) {
            assertEquals(BottomPanel.Input.None, panel.input(drawerShown = false, drawerCommitted = true))
            assertEquals(BottomPanel.Input.AppSearch, panel.input(drawerShown = true, drawerCommitted = true))
        }
    }

    @Test
    fun standardModeKeepsTheAgentInput() {
        assertEquals(BottomPanel.Input.Agent, BottomPanel.Standard.input(drawerShown = false, drawerCommitted = false))
        assertEquals(BottomPanel.Input.Agent, BottomPanel.Standard.input(drawerShown = true, drawerCommitted = true))
    }
}
