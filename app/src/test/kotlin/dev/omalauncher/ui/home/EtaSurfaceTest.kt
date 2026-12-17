package dev.omalauncher.ui.home

import androidx.compose.ui.unit.dp
import dev.omalauncher.eta.etaDeskReviewField
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TileSpec
import org.junit.Assert.*
import org.junit.Test

class EtaSurfaceTest {
    @Test fun noImplicitAskOnUnmatchedOrStaleSearch() {
        assertFalse(matchingDrawerSelection("private phrase", "private phrase", -1.0))
        assertFalse(matchingDrawerSelection("private phrase", "previous", 0.0))
        assertFalse(matchingDrawerSelection("private phrase", null, 0.0))
        assertFalse(matchingDrawerSelection("private phrase", "private phrase", null))
        assertFalse(matchingDrawerSelection("draft", "draft", Double.NaN))
        assertFalse(matchingDrawerSelection("", "", 0.0))
        assertTrue(matchingDrawerSelection("  Телефон  ", "Телефон", 0.0))
        assertTrue(matchingDrawerSelection("mail", "mail", 2.0))
    }

    @Test fun openTakesForegroundAndCloseClearsOnlyTransientState() {
        val state = LauncherState()
        state.query = "private query"
        state.homeMenuOpen = true
        state.windowMenuId = "desktop"
        state.editing = "shortcut"
        state.openEta()
        assertTrue(state.etaPanelOpen)
        assertTrue(state.homeCovered)
        assertTrue(state.etaSeed.isEmpty())
        assertFalse(state.homeMenuOpen)
        assertNull(state.windowMenuId)
        assertNull(state.editing)
        state.closeEta()
        assertEquals("private query", state.query)
        state.openEta(state.query)
        state.etaQuick = true
        assertEquals("private query", state.etaSeed)
        state.closeScreens()
        assertFalse(state.etaPanelOpen)
        assertFalse(state.etaQuick)
        assertFalse(state.homeCovered)
        assertTrue(state.etaSeed.isEmpty())
    }

    @Test fun entryPointsAreIndependentAndOverlaysAreOptIn() {
        assertEquals(EtaEntry.entries.size, EtaEntry.entries.map { it.key }.distinct().size)
        assertFalse(EtaEntry.Side.default)
        assertFalse(EtaEntry.Quick.default)
        assertFalse(EtaEntry.Floating.default)
        assertFalse(EtaEntry.Edge.default)
    }

    @Test fun suppressRedundantControlsOnlyOnTheDeskShowingChat() {
        val plain = HyprLayout()
        val terminal = HyprWindow.Terminal
        val withChat = plain.edit(terminal, TileSpec(TileContent.Agent))
        assertFalse(plain.hasEtaPanel(false) { false })
        assertTrue(plain.hasEtaPanel(true) { false })
        assertFalse(plain.copy(zoom = terminal).hasEtaPanel(true) { false })
        assertTrue(withChat.hasEtaPanel(false) { false })
        assertFalse(withChat.hasEtaPanel(false) { it == terminal })
        assertFalse(withChat.hide(terminal).hasEtaPanel(false) { false })
        assertFalse(withChat.copy(zoom = HyprWindow.Files).hasEtaPanel(false) { false })
        assertFalse(withChat.copy(enabled = false).hasEtaPanel(true) { false })
    }

    @Test fun compactHeaderPrefersTaskAndWindowControlsToAnOverlappingNewChatAction() {
        assertFalse(etaHeaderFitsNewChat(140.dp, 1f, dismiss = true))
        assertTrue(etaHeaderFitsNewChat(240.dp, 1f, dismiss = false))
        assertFalse(etaHeaderFitsNewChat(240.dp, 1f, dismiss = true))
        assertFalse(etaHeaderFitsNewChat(270.dp, 2f, dismiss = true))
        assertTrue(etaHeaderFitsNewChat(325.dp, 2f, dismiss = true))
    }

    @Test fun actionFieldsCannotInsertSpoofedLinesOrReorderFollowingLabels() {
        assertEquals("Работа / 项目", etaDeskReviewField("Работа / 项目"))
        assertEquals("file\\u000a\\u202eOK\\u2069", etaDeskReviewField("file\n\u202eOK\u2069"))
    }
}
