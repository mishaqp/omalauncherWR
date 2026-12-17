package dev.omalauncher.ui.home

import androidx.compose.ui.unit.dp
import dev.omalauncher.eta.etaDeskReviewField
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

    @Test fun explicitAskStillRequiresTheCurrentQueryAndValidDrawerAction() {
        assertTrue(matchingDrawerSelection("  вопрос ", "вопрос", -1.0, explicit = true))
        assertFalse(matchingDrawerSelection("вопрос", "вчера", -1.0, explicit = true))
        assertFalse(matchingDrawerSelection("вопрос", "вчера", 0.0, explicit = true))
        assertFalse(matchingDrawerSelection("вопрос", "вопрос", -2.0, explicit = true))
        assertFalse(matchingDrawerSelection("вопрос", "вопрос", 1.5))
        assertFalse(matchingDrawerSelection("вопрос", "вопрос", Double.POSITIVE_INFINITY))
    }

    @Test fun openTakesForegroundAndCloseClearsOnlyTransientState() {
        val state = LauncherState()
        state.query = "private query"
        state.homeMenuOpen = true
        state.editing = "shortcut"
        state.openEta()
        assertTrue(state.etaPanelOpen)
        assertTrue(state.homeCovered)
        assertTrue(state.etaSeed.isEmpty())
        assertFalse(state.homeMenuOpen)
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
        assertFalse(EtaEntry.Quick.default)
        assertFalse(EtaEntry.Floating.default)
        assertFalse(EtaEntry.Edge.default)
    }

    @Test fun disablingAllSurfacesRestoresThePlainLauncherRegardlessOfTheTheme() {
        assertFalse(emptySet<EtaEntry>().hasEntryPoint())
        assertFalse(setOf(EtaEntry.Mono).hasEntryPoint())
        for (entry in EtaEntry.entries - EtaEntry.Mono) {
            assertTrue(setOf(entry).hasEntryPoint())
            assertTrue(setOf(entry, EtaEntry.Mono).hasEntryPoint())
        }
    }

    @Test fun compactHeaderPrefersTaskAndCloseControlsToAnOverlappingNewChatAction() {
        assertFalse(etaHeaderFitsNewChat(140.dp, 1f))
        assertFalse(etaHeaderFitsNewChat(240.dp, 1f))
        assertTrue(etaHeaderFitsNewChat(264.dp, 1f))
        assertFalse(etaHeaderFitsNewChat(270.dp, 2f))
        assertTrue(etaHeaderFitsNewChat(325.dp, 2f))
    }

    @Test fun actionFieldsCannotInsertSpoofedLinesOrReorderFollowingLabels() {
        assertEquals("Работа / 项目", etaDeskReviewField("Работа / 项目"))
        assertEquals("file\\u000a\\u202eOK\\u2069", etaDeskReviewField("file\n\u202eOK\u2069"))
    }
}
