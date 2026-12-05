package dev.omalauncher.eta

import java.io.File
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals

class EtaAppearanceTest {
    @Test
    fun conversationTextAndControlsStayReadableAcrossLightDarkAndFlatThemes() {
        val examples = listOf(
            intArrayOf(0x252525, 0x252525, 0xffffff, 0x4d4d4d, 0x393939, 0xe7e7e7),
            intArrayOf(0x141820, 0x192132, 0xbadcf1, 0x435877, 0x273446, 0x689ee6),
            intArrayOf(0xfff8ef, 0xf2ebe4, 0x2d2823, 0x91857d, 0xe0d5c9, 0xbd818b),
            intArrayOf(0x999999, 0x999999, 0x999999, 0x999999, 0x999999, 0x999999),
            intArrayOf(0x767676, 0x999999, 0x888888, 0x888888, 0x888888, 0x706878),
        )
        for ((i, row) in examples.withIndex()) {
            val c = etaColorPalette(row[0], row[1], row[2], row[3], row[4], row[5], 0x9f9492, 0x828e86)
            for (canvas in listOf(c.background, c.surface, c.raised, c.bubble, c.input, c.accentSoft)) {
                assertTrue("message $i", etaContrast(c.text, canvas) >= 4.5)
                assertTrue("model, hint and history preview $i", etaContrast(c.secondary, canvas) >= 4.5)
                assertTrue("interactive outline $i", etaContrast(c.outline, canvas) >= 3)
                assertTrue("status or actionable text $i", etaContrast(c.accent, canvas) >= 4.5)
            }
            assertTrue("primary button label $i", etaContrast(c.onAccent, c.accent) >= 4.5)
            assertNotEquals("user bubble distinct from chat background $i", c.background, c.bubble)
            assertNotEquals("composer distinct from chat background $i", c.background, c.input)
        }
    }

    @Test
    fun allBundledThemesKeepAssistantTextAndSearchHintsReadable() {
        val directory = sequenceOf(File("src/main/assets/themes"), File("app/src/main/assets/themes")).first(File::isDirectory)
        val files = requireNotNull(directory.listFiles { file -> file.extension == "toml" })
        assertTrue("bundled theme fixtures", files.size >= 20)
        val hexColor = Regex("""(?m)^([a-z_]+)\s*=\s*\"#([0-9a-fA-F]{6})\"""")
        for (file in files) {
            val colors = hexColor.findAll(file.readText()).associate { it.groupValues[1] to it.groupValues[2].toInt(16) }
            val background = colors.getValue("background")
            val surface = colors["lighter_background"] ?: background
            val foreground = colors.getValue("foreground")
            val muted = colors["dark_foreground"] ?: foreground
            val outline = colors["muted"] ?: muted
            val c = etaColorPalette(background, surface, foreground, muted, outline, colors["accent"] ?: foreground,
                colors["red"] ?: foreground, colors["green"] ?: foreground)
            for (canvas in listOf(c.background, c.surface, c.raised, c.bubble, c.input, c.accentSoft)) {
                for (ink in listOf(c.text, c.secondary, c.accent, c.danger, c.success)) {
                    assertTrue("${file.nameWithoutExtension}: readable foreground", etaContrast(ink, canvas) >= 4.5)
                }
                assertTrue("${file.nameWithoutExtension}: field and button outlines", etaContrast(c.outline, canvas) >= 3)
            }
            assertTrue("${file.nameWithoutExtension}: send button", etaContrast(c.onAccent, c.accent) >= 4.5)
        }
    }
}
