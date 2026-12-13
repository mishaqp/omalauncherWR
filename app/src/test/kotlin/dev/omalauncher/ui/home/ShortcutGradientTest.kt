package dev.omalauncher.ui.home

import dev.omalauncher.theme.ColorSpec
import dev.omalauncher.theme.DesktopStyle
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.Toml
import dev.omalauncher.ui.settings.shortcutHex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ShortcutGradientTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun oldStylesKeepTheirSilhouettesAndPack() {
        val old = Toml.parse("[icons]\nmonochrome = true\npack = \"org.example.icons\"\n")
        val decoded = StyleFile.decode(old)
        assertTrue(decoded.problems.isEmpty())
        assertFalse(decoded.style[Style.SHORTCUT_GRADIENT])
        assertEquals(ColorSpec.THEME, decoded.style[Style.GRADIENT_TOP])
        assertEquals(ColorSpec.THEME, decoded.style[Style.GRADIENT_BOTTOM])
        assertEquals(old, StyleFile.encode(emptyMap(), decoded.style) - StyleFile.VERSION_KEY)
    }

    @Test fun disablingTheEffectKeepsBothColorsAndThePackAcrossBackups() {
        val style = Style().with(Style.ICON_PACK, "org.example.icons")
            .with(Style.MONOCHROME_ICONS, true)
            .with(Style.GRADIENT_TOP, "#ffffff").with(Style.GRADIENT_BOTTOM, "bright_cyan")
        for (enabled in listOf(true, false)) {
            val current = style.with(Style.SHORTCUT_GRADIENT, enabled)
            val backup = temp.newFolder()
            DesktopStyle.export(temp.newFolder(), backup, current)
            val restored = DesktopStyle.validate(backup)
            assertEquals(enabled, restored[Style.SHORTCUT_GRADIENT])
            assertEquals("#ffffff", restored[Style.GRADIENT_TOP])
            assertEquals("bright_cyan", restored[Style.GRADIENT_BOTTOM])
            assertEquals("org.example.icons", restored[Style.ICON_PACK])
            assertTrue(restored[Style.MONOCHROME_ICONS])
        }
    }

    @Test fun acceptsSixDigitColorsOnlyAndKeepsLastGoodToneOnBadFileEdits() {
        assertEquals("#92ceff", shortcutHex("  #92CEFF "))
        assertEquals("#00ff00", shortcutHex("00Ff00"))
        for (bad in listOf("", "##ffffff", "red", "theme", "none", "#eee", "##", "00000000", "#gfffff", "00\n000")) {
            assertNull(bad, shortcutHex(bad))
        }
        val prev = Style().with(Style.GRADIENT_BOTTOM, "#92ceff")
        val decoded = StyleFile.decode(mapOf("icons.gradient-bottom" to "none", "icons.gradient-top" to "#AAAAAA"), prev)
        assertEquals(1, decoded.problems.size)
        assertEquals("#92ceff", decoded.style[Style.GRADIENT_BOTTOM])
        assertEquals("#aaaaaa", decoded.style[Style.GRADIENT_TOP])
    }

    @Test fun shadingRetainsLightAndAlphaBeforeTheGradientIsApplied() {
        val matrix = shortcutShading().values
        fun apply(r: Int, g: Int, b: Int, a: Int) = FloatArray(4) { row ->
            val start = row * 5
            matrix[start] * r + matrix[start + 1] * g + matrix[start + 2] * b + matrix[start + 3] * a + matrix[start + 4]
        }
        assertArrayEquals(floatArrayOf(255f, 255f, 255f, 128f), apply(255, 255, 255, 128), .001f)
        assertEquals(0f, apply(255, 0, 0, 0)[3], 0f)
        val dark = apply(0, 0, 0, 255)[0]
        val red = apply(255, 0, 0, 255)
        assertTrue(dark > 0 && dark < red[0] && red[0] < apply(0, 255, 0, 255)[0])
        assertEquals(red[0], red[1], 0f)
        assertEquals(red[1], red[2], 0f)
    }
}
