package dev.omalauncher.eta

import dev.omalauncher.theme.ThemePalette
import org.junit.Assert.*
import org.junit.Test

class EtaStartTest {
    @Test fun actionsReflectFocusedContentAndAvailableContext() {
        assertEquals(listOf(EtaStartAction.Review), etaStartActions(widget = true, project = true, linux = true, workspace = false))
        assertEquals(listOf(EtaStartAction.Development, EtaStartAction.Widget, EtaStartAction.Browser, EtaStartAction.Workspace),
            etaStartActions(widget = false, project = false, linux = false, workspace = true))
        assertEquals(EtaStartAction.entries.toSet() - EtaStartAction.Review - EtaStartAction.Browser,
            etaStartActions(widget = false, project = true, linux = true, workspace = true).toSet())
    }

    @Test fun composerStaysSeparateOnBlackAndGraphite() {
        val pureBlack = ThemePalette(mapOf("background" to "#000000", "surface" to "#000000", "foreground" to "#FFFFFF"))
        for (choice in listOf(EtaChatTheme.Amoled, EtaChatTheme.Graphite, EtaChatTheme.Launcher)) {
            val tones = etaThemePalette(EtaChatAppearance(choice), true, pureBlack)
            assertTrue(etaContrast(tones.input, tones.background) > 1.15)
            assertTrue(etaContrast(tones.input, tones.text) >= 7)
        }
    }
}
