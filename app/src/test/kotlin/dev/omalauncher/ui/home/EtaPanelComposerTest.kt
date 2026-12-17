package dev.omalauncher.ui.home

import dev.omalauncher.eta.EtaConfig
import dev.omalauncher.eta.EtaMessage
import dev.omalauncher.eta.EtaProviderId
import dev.omalauncher.eta.etaComposerModelName
import org.junit.Assert.*
import org.junit.Test

class EtaPanelComposerTest {
    @Test fun panelReservesSpaceForTheDraftAndControlsAtLargeFontSizes() {
        val sheet = etaPanelControls(338f, 308f, 1f, files = true)
        assertTrue(sheet.stacked && sheet.settings && sheet.tray && sheet.model)
        val sidebar = etaPanelControls(141f, 450f, 1f, files = false)
        assertTrue(sidebar.stacked && sidebar.settings && !sidebar.model && sidebar.lines > 1)
        assertTrue(sheet.lines in 2..4)
        val largeText = etaPanelControls(274f, 312f, 1.8f, files = true)
        assertTrue(largeText.stacked && largeText.tray)
        assertFalse(largeText.settings)
        assertTrue(largeText.lines < sheet.lines)
        for ((width, height) in listOf(128f to 512f, 360f to 110f)) {
            val small = etaPanelControls(width, height, 1f, files = true)
            assertFalse(small.stacked || small.settings || small.tray)
            assertEquals(1, small.lines)
        }
    }

    @Test fun attachmentStripNeverRemovesTheLastLineOfInput() {
        for (height in 108..600 step 8) for (scale in listOf(1f, 1.4f, 2f)) {
            val empty = etaPanelControls(320f, height.toFloat(), scale, files = false)
            val attached = etaPanelControls(320f, height.toFloat(), scale, files = true)
            assertFalse(empty.tray)
            assertTrue(attached.lines in 1..empty.lines)
            if (attached.tray) assertTrue(42 + 52 + 6 + 42 + 10 + 22 * scale * attached.lines <= height)
        }
    }

    @Test fun modelCaptionHidesTransportIdentifiersAndDistinguishesRecipients() {
        val one = EtaConfig("one", "local-model", EtaProviderId.CUSTOM, baseUrl = "http://127.0.0.1:8080/v1")
        val two = one.copy(apiKey = "two", baseUrl = "https://example.org/v1")
        val profiles = listOf(one, two)
        assertEquals("local-model", etaComposerModelName(one, listOf(one)))
        assertNotEquals(etaComposerModelName(one, profiles), etaComposerModelName(two, profiles))
        for (profile in profiles) {
            val caption = etaComposerModelName(profile, profiles)
            assertFalse(caption.contains("127.0.") || caption.contains("example.org") || caption.contains('#'))
        }
        val named = EtaConfig("test", "raw:id", displayName = "Friendly")
        assertEquals("Friendly", etaComposerModelName(named, profiles + named))
    }

    @Test fun sharedReadingPositionsCanReferenceOlderMessagesAndFileOnlyTurns() {
        val messages = buildList {
            add(EtaMessage("user", "", attachmentNames = listOf("plan.txt")))
            add(EtaMessage("assistant", ""))
            add(EtaMessage("tool", "hidden"))
            repeat(80) { add(EtaMessage("assistant", "message $it")) }
        }
        val rows = etaPanelIndices(messages)
        assertEquals(81, rows.size)
        assertEquals(messages.lastIndex, rows.first())
        assertEquals(0, rows.last())
        assertFalse(1 in rows || 2 in rows)
    }
}
