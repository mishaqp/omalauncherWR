package dev.omalauncher.theme

import org.junit.Assert.*
import org.junit.Test

class DockAppearanceTest {
    private val neo = DockAppearance.preset("neon").copy(after = setOf(2, 4), scales = listOf(70, 90, 110, 150, 100, 100, 100, 100))
    private fun reload(style: Style): Style {
        val text = Toml.write(StyleFile.encode(emptyMap(), style))
        val decoded = StyleFile.decode(Toml.parse(text))
        assertEquals(emptyList<String>(), decoded.problems)
        return decoded.style
    }

    @Test fun noDockKeysLeaveTheOldLauncherUnchanged() {
        val style = reload(Style())
        val appearance = DockAppearance.from(style, 1)
        assertEquals("classic", appearance.preset)
        assertEquals(-1, appearance.gap)
        assertTrue(appearance.dots)
        assertFalse(appearance.center)
        assertTrue(StyleFile.encode(emptyMap(), style).keys.none { it.startsWith("dock.") })
    }

    @Test fun pageDesignsKeepTheirOwnValuesWhileOtherPagesInherit() {
        val custom = neo.copy(extra = 45, glow = 50, background = "#101520", align = "end", gap = 48)
        val changed = Style().with(Style.ROWS, 6).withDock(13, custom).withDock(null, neo)
        val read = reload(changed)
        assertEquals(changed, read)
        assertEquals(neo, DockAppearance.from(read, 2))
        assertEquals(custom, DockAppearance.from(read, 13))
        assertEquals(6, read[Style.ROWS])
        val inherited = reload(read.withDock(13, null))
        assertEquals(neo, DockAppearance.from(inherited, 13))
        assertFalse(inherited.hasDockOverride(13))
    }

    @Test fun oneStyleCanBeLoadedWithoutChangingAnyAppOrSetting() {
        for (preset in DockAppearance.presets) {
            val value = DockAppearance.preset(preset)
            assertEquals(value, DockAppearance.importPreset(value.export()))
        }
        assertEquals(neo, DockAppearance.importPreset(neo.export()))
        assertNull(DockAppearance.importPreset(neo.export() + "\n[home]\ncolumns = 12\n"))
        assertNull(DockAppearance.importPreset("[".repeat(4000)))
        assertNull(DockAppearance.importPreset("version=1\n[dock]\nappearance={ gap=3.1 }"))
        assertNull(DockAppearance.importPreset("version=1\n[dock]\nappearance={ scales=[-1] }"))
    }

    @Test fun invalidSettingsCannotReplaceCurrentDock() {
        val previous = Style().withDock(null, neo)
        for (bad in listOf("false", "{ gap=49 }", "{ tint='white?' }", "{ glow=-1 }", "{ after=[2,2] }", "{ after=[8] }",
            "{ scales=[400] }", "{ align='missing' }", "{ center=1 }", "{ preset='night' }", "{ wrong=true }")) {
            val decoded = StyleFile.decode(Toml.parse("[dock]\nappearance=$bad"), previous)
            assertEquals(bad, 1, decoded.problems.size)
            assertEquals(neo, DockAppearance.from(decoded.style))
        }
        val invalid = StyleFile.decode(Toml.parse("[dock]\npages={ abc={ gap=6 } }"))
        assertTrue(invalid.problems.isNotEmpty())
    }

    @Test fun iconSizeAndGridSpacingSurviveEditingADock() {
        val settings = Style().with(Style.GRID_GAP_X, 0).with(Style.GRID_GAP_Y, 24)
            .with(Style.HOME_ICON_DP, 55).with(Style.HOME_ICON_PAD, 0)
        assertEquals(settings, reload(settings.withDock(null, neo).withDock(null, DockAppearance())))
        val invalid = StyleFile.decode(Toml.parse("[home]\ngap-x=-2\ngap-y=81\n[icons]\nhome-dp=97\nhome-padding=18"))
        assertEquals(4, invalid.problems.size)
    }
}
