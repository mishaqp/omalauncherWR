package dev.omalauncher.eta

import dev.omalauncher.R
import dev.omalauncher.theme.ThemePalette
import org.junit.Assert.*
import org.junit.Test

class EtaMobileChatTest {
    @Test fun typical431DpControlsKeepTheirLabelsAndAllowLargerTextToUseIcons() {
        assertFalse(etaCompactChatControls(431f, 1f))
        assertTrue(etaCompactChatControls(320f, 1f))
        assertTrue(etaCompactChatControls(431f, 1.3f))
        assertEquals("qwen4-max", etaCompactModelName("qwen4-max(qwen-subscription)"))
        assertEquals("gpt-6.1-terra", etaCompactModelName("gpt-6.1-terra"))
    }

    @Test fun composerGrowsWithTheAvailableHeightAboveTheKeyboard() {
        assertEquals(5, etaComposerLineLimit(540f, 1f, expanded = false))
        assertEquals(10, etaComposerLineLimit(540f, 1f, expanded = true))
        assertEquals(7, etaComposerLineLimit(540f, 1.4f, expanded = true))
        assertEquals(2, etaComposerLineLimit(240f, 1.8f, expanded = false))
        assertEquals(1, etaComposerLineLimit(1f, 2f, expanded = true))
        assertEquals(12, etaComposerLineLimit(900f, 1f, expanded = true))
    }

    @Test fun attachmentTraysLeaveSomeOfTheTimelineVisibleWhenDraftIsExpanded() {
        assertEquals(7, etaComposerLineLimit(540f, 1f, expanded = true, draftExtrasDp = 66f))
        assertEquals(4, etaComposerLineLimit(540f, 1f, expanded = true, draftExtrasDp = 134f))
        assertEquals(1, etaComposerLineLimit(240f, 1.4f, expanded = true, draftExtrasDp = 93f))
    }

    @Test fun capturesHaveShortDisplayTitlesWithoutTouchingOtherHistory() {
        assertEquals("172", etaCaptureConversationTarget("Выполни omalauncher kwgt capture 172 --series"))
        assertEquals("sukuna-face.owl", etaCaptureConversationTarget("Запусти /usr/local/bin/omalauncher kwgt capture sukuna-face.owl"))
        assertEquals("current", etaCaptureConversationTarget("Сними `omalauncher kwgt capture current`"))
        assertNull(etaCaptureConversationTarget("Настрой музыку"))
        assertNull(etaCaptureConversationTarget("omalauncher kwgt capture-next"))
    }

    @Test fun darkAndMonochromeAreIndependentAndHaveReadableText() {
        assertEquals(EtaChatTheme.Launcher, EtaChatAppearance().theme)
        assertFalse(EtaChatAppearance().dark(systemDark = true, launcherLight = true))
        assertTrue(EtaChatAppearance().dark(systemDark = false, launcherLight = false))
        assertFalse(EtaChatAppearance(EtaChatTheme.Light).dark(systemDark = true))
        assertTrue(EtaChatAppearance(EtaChatTheme.Dark).dark(systemDark = false))
        assertTrue(EtaChatAppearance(EtaChatTheme.System).dark(systemDark = true))
        assertFalse(EtaChatAppearance(EtaChatTheme.System, monochrome = true).dark(systemDark = false))
        assertEquals(etaLightColors, etaChatPalette(dark = false, monochrome = false))
        for (dark in listOf(false, true)) {
            val palette = etaChatPalette(dark, monochrome = true)
            for (shade in listOf(palette.background, palette.surface, palette.input, palette.bubble, palette.accent, palette.danger)) {
                assertEquals(shade and 255, shade ushr 8 and 255)
                assertEquals(shade and 255, shade ushr 16 and 255)
            }
            assertTrue(etaContrast(palette.text, palette.background) > 7)
            assertTrue(etaContrast(palette.secondary, palette.raised) > 4.5)
            assertTrue(etaContrast(palette.onAccent, palette.accent) > 4.5)
        }
    }

    @Test fun theLauncherPaletteKeepsSolitudesInkAndMakesMutedLinesReadable() {
        val launcher = ThemePalette(mapOf("background" to "#101315", "lighter_background" to "#101315",
            "foreground" to "#cacccc", "dark_foreground" to "#4b4e55", "accent" to "#798186"))
        val colors = etaChatPalette(dark = true, monochrome = false, launcher = launcher)
        assertEquals(0xff101315.toInt(), colors.background)
        assertEquals(0xffcacccc.toInt(), colors.text)
        assertTrue(etaContrast(colors.secondary, colors.background) > 4.5)
        assertNotEquals(colors.background, colors.bubble)
        assertTrue(etaContrast(colors.text, colors.bubble) > 4.5)
    }

    @Test fun owlPaletteHasTheChatSurfacesAndReadableTextRegardlessOfSystemTheme() {
        assertTrue(EtaChatAppearance(EtaChatTheme.Owl).dark(systemDark = false, launcherLight = true))
        val palette = etaChatPalette(dark = false, monochrome = false, owl = true)
        assertEquals(0xff101011.toInt(), palette.background)
        assertEquals(0xff3d3d40.toInt(), palette.bubble)
        assertTrue(etaContrast(palette.text, palette.bubble) > 4.5)
        assertTrue(etaContrast(palette.secondary, palette.input) > 4.5)
        assertNotEquals(palette, etaChatPalette(dark = true, monochrome = false))
    }

    @Test fun completedDetailsFollowTheLastAnswerButRunningDetailsStayWithTheRequest() {
        val activity = EtaMessage("activity", "", journal = listOf(EtaToolCard("read", EtaToolStatus.Done)))
        val messages = listOf(
            EtaMessage("user", "First"),
            EtaMessage("assistant", "Checking"),
            EtaMessage("user", "Use the same file", liveClarification = true),
            activity,
            EtaMessage("assistant", "Done"),
            EtaMessage("user", "Second"),
            activity,
            EtaMessage("assistant", "Draft response"),
        )
        val rows = etaTimelineRows(messages)
        val reports = etaAnswerReportRows(rows, messages, pendingRequest = 5)
        assertEquals(setOf(4), reports.keys)
        assertEquals(0, reports.getValue(4).messageIndex)
        assertTrue(reports.getValue(4).owns(3))
        assertEquals(setOf(4, 7), etaAnswerReportRows(rows, messages, pendingRequest = null).keys)
    }

    @Test fun progressVanishesOnSuccessButTerminalFailuresAndStopsStayDistinct() {
        assertNull(etaTurnStatusResource(EtaRunOutcome.Completed))
        assertEquals(R.string.eta_chat_progress_failed, etaTurnStatusResource(EtaRunOutcome.Failed))
        assertEquals(R.string.eta_chat_progress_stopped, etaTurnStatusResource(EtaRunOutcome.Stopped))
        assertEquals(R.string.eta_chat_progress_paused, etaTurnStatusResource(EtaRunOutcome.Paused))
    }

    @Test fun denseJournalPreservesOrderAcrossClarificationsAndRequestBoundaries() {
        val activity = EtaMessage("activity", "", journal = listOf(EtaToolCard("read", EtaToolStatus.Done)))
        val messages = buildList {
            add(activity)
            add(EtaMessage("user", "First"))
            repeat(2048) { add(activity) }
            add(EtaMessage("user", "Clarification", liveClarification = true))
            repeat(2048) { add(activity) }
            add(EtaMessage("assistant", "Done"))
            add(EtaMessage("user", "Second"))
            add(activity)
        }
        val rows = etaTimelineRows(messages)
        assertEquals(listOf(0, 1, 2050, 4099, 4100), rows.map(EtaTimelineRow::messageIndex))
        assertEquals((2..2049) + (2051..4098), rows[1].journalIndices)
        assertEquals(listOf(4101), rows.last().journalIndices)
        assertTrue(rows.first().journalIndices.isEmpty())
        assertEquals(rows[1], etaAnswerReportRows(rows, messages, pendingRequest = 4100)[4099])
    }

    @Test fun journalsStayAttachedToTheirRequestAndCanStillBeFoundBySearch() {
        val activity = EtaMessage("activity", "", journal = listOf(EtaToolCard("read", EtaToolStatus.Done)))
        val rows = etaTimelineRows(etaDisplayHistory(listOf(
            EtaMessage("user", "First"), EtaMessage("user", "Clarification", liveClarification = true),
            EtaMessage("assistant", "Reply"), activity, EtaMessage("user", "Second"), activity,
        )))
        assertEquals(listOf(0, 1, 2, 4), rows.map(EtaTimelineRow::messageIndex))
        assertTrue(rows.first().owns(3))
        assertTrue(rows.last().owns(5))
        assertFalse(rows.last().owns(3))
    }
}
