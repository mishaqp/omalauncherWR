package dev.omalauncher.ui.home

import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePromptTest {
    @Test fun oldStylesKeepThePromptAndItsMeasuredHeight() {
        val style = StyleFile.decode(Toml.parse("[prompt]\nradius = 6")).style
        assertTrue(style[Style.SHOW_HOME_PROMPT])
        assertEquals(60, homePromptSpace(true, true, 6, 6, 48, 0))
        assertEquals(86, homePromptSpace(true, true, 6, 6, 48, 86))
        assertEquals(54, homePromptSpace(true, false, 6, 0, 48, 0))
    }

    @Test fun hiddenPromptLeavesOnlyTheEdgeForTheDockEvenAfterMeasuringATallBar() {
        val style = Style().with(Style.SHOW_HOME_PROMPT, false)
        val restored = StyleFile.decode(Toml.parse(Toml.write(StyleFile.encode(emptyMap(), style)))).style
        assertFalse(restored[Style.SHOW_HOME_PROMPT])
        assertEquals(6, homePromptSpace(false, true, 6, 8, 48, 160))
        assertEquals(0, homePromptSpace(false, false, 6, 8, 48, 160))
        assertEquals(10, homePromptSpace(false, true, 10, 4, 48, 0))
    }

    @Test fun drawerRetainsSearchWithHiddenBarAndKeyboardShortcutCanOpenIt() {
        assertTrue(showPromptBar(true, false))
        assertTrue(showPromptBar(false, true))
        assertFalse(showPromptBar(false, false))
        assertTrue(needsPromptDrawer(false, false, PromptRequest.Type))
        assertFalse(needsPromptDrawer(true, false, PromptRequest.Type))
        assertFalse(needsPromptDrawer(false, true, PromptRequest.Type))
        assertFalse(needsPromptDrawer(false, false, PromptRequest.Release))
        assertFalse(needsPromptDrawer(false, false, null))
    }
}
