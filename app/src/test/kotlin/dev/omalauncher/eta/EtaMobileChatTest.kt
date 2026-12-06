package dev.omalauncher.eta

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
        assertFalse(EtaChatAppearance().dark(systemDark = true))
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
}
