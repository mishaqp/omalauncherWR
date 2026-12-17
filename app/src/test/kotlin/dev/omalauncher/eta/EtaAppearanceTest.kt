package dev.omalauncher.eta

import dev.omalauncher.theme.ThemePalette
import org.junit.Assert.*
import org.junit.Test

class EtaAppearanceTest {
    @Test fun explicitThemesSurviveAnUpgradeAndNewSessionsUseAmoled() {
        assertEquals(EtaChatTheme.Amoled, etaStoredAppearance(null, false).theme)
        for (choice in EtaChatTheme.entries) {
            assertEquals(EtaChatAppearance(choice, true), etaStoredAppearance(choice.name, true))
        }
    }

    @Test fun amoledAndGraphiteKeepHighContrastInEitherSystemTheme() {
        for (mono in listOf(true, false)) {
            val black = EtaChatAppearance(EtaChatTheme.Amoled, mono)
            val graphite = EtaChatAppearance(EtaChatTheme.Graphite, mono)
            assertEquals(0xff000000.toInt(), etaThemePalette(black, false, null).background)
            assertNotEquals(etaThemePalette(black, false, null), etaThemePalette(graphite, false, null))
            for (appearance in listOf(black, graphite)) {
                val palette = etaThemePalette(appearance, false, null)
                assertTrue(appearance.dark(systemDark = false, launcherLight = true))
                assertEquals(palette, etaThemePalette(appearance, true, null))
                for (surface in listOf(palette.background, palette.surface, palette.raised, palette.input, palette.bubble)) {
                    assertTrue(etaContrast(palette.text, surface) >= 7)
                    assertTrue(etaContrast(palette.secondary, surface) >= 4.5)
                }
                assertTrue(etaContrast(palette.accent, palette.onAccent) >= 7)
            }
        }
    }

    @Test fun theLauncherOnlyOverridesTheInheritedPalette() {
        val launcher = ThemePalette(mapOf("background" to "#313233", "foreground" to "#EFEFEF"))
        val selected = EtaChatAppearance(EtaChatTheme.Launcher)
        assertEquals(0xff313233.toInt(), etaThemePalette(selected, true, launcher).background)
        for (theme in EtaChatTheme.entries.filterNot { it == EtaChatTheme.Launcher }) {
            val appearance = selected.copy(theme = theme)
            assertEquals(etaThemePalette(appearance, true, null), etaThemePalette(appearance, true, launcher))
        }
    }
}
