package dev.omalauncher.ui.home

import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.DesktopStyle
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IconAppearanceTest {
    @get:Rule val temp = TemporaryFolder()

    private val home = Style.HOME_ICONS
    private val dock = Style.DOCK_ICONS
    private val studio = Style.STUDIO_ICONS

    @Test fun oldStylesKeepExistingSizesLabelsAndIconPacks() {
        val old = Toml.parse("[icons]\nmonochrome = true\npack = 'com.example.pack'\nshortcut-gradient = true\n")
        val style = StyleFile.decode(old).style
        assertEquals(old, StyleFile.encode(emptyMap(), style) - StyleFile.VERSION_KEY)
        for (area in listOf(home, dock, studio)) {
            assertEquals(100, style[area.scale])
            assertEquals("auto", style[area.labels])
            assertEquals("original", style[area.shape])
        }
        assertEquals(IconLayout(34.dp, false), home.fit(style, 40.dp, 64.dp, 18.dp))
        assertEquals(IconLayout(38.dp, true), home.fit(style, 40.dp, 65.dp, 18.dp, bare = true))
        assertEquals(IconLayout(40.dp, false), dock.fit(style, 48.dp, 56.dp, 17.dp, 40.dp))
        assertEquals(IconLayout(56.dp, false), studio.fit(style, 56.dp, 56.dp, 17.dp, 56.dp))
    }

    @Test fun eachSurfaceSurvivesTomlAndDesktopBackupAndCanBeResetSeparately() {
        val style = Style().with(home.scale, 75).with(home.labels, "on").with(home.shape, "rounded")
            .with(dock.scale, 130).with(dock.labels, "off").with(dock.shape, "circle")
            .with(studio.scale, 91).with(studio.labels, "on")
        val decoded = StyleFile.decode(Toml.parse(Toml.write(StyleFile.encode(emptyMap(), style))))
        assertTrue(decoded.problems.isEmpty())
        assertEquals(style, decoded.style)
        val stage = temp.newFolder()
        DesktopStyle.export(temp.newFolder(), stage, style)
        val restored = DesktopStyle.validate(stage)
        assertEquals(style, restored)
        val reset = dock.reset(restored)
        assertEquals(setOf("icons.dock-scale", "icons.dock-shape", "icons.dock-labels"), style.changed(reset))
    }

    @Test fun invalidSettingsKeepLastGoodValuesForThatSurface() {
        val previous = Style().with(home.scale, 70).with(studio.labels, "on").with(dock.shape, "circle")
        for (bad in listOf(49.0, 100.5, 151.0)) {
            val parsed = StyleFile.decode(
                mapOf("icons.home-scale" to bad, "icons.studio-labels" to true, "icons.dock-shape" to "star"), previous,
            )
            assertEquals(3, parsed.problems.size)
            assertEquals(previous, parsed.style)
        }
    }

    @Test fun scalingFitsTheSlotAndDoesNotRewriteStudioPins() {
        val style = Style().with(studio.scale, 150).with(studio.labels, "on").with(dock.scale, 50)
        val pin = StudioPin("a:app/.Main", .5f, .4f, size = 56)
        assertEquals(IconLayout(39.dp, true), studio.fit(style, 56.dp, 56.dp, 17.dp, pin.size.dp))
        assertEquals(56, pin.size)
        assertEquals(IconLayout(20.dp, false), dock.fit(style, 56.dp, 56.dp, 17.dp, 40.dp))
        assertEquals(IconLayout(48.dp, false), dock.fit(style.with(dock.scale, 150), 48.dp, 56.dp, 17.dp, 40.dp))
        assertEquals(IconLayout(48.dp, false), dock.fit(style.with(dock.scale, 150), 56.dp, 48.dp, 17.dp, 40.dp))
    }

    @Test fun labelsReserveTheirLineOrGiveWayInVerySmallCells() {
        val on = Style().with(home.labels, "on").with(home.scale, 150)
        assertEquals(IconLayout(27.dp, true), home.fit(on, 60.dp, 52.dp, 25.dp))
        assertEquals(IconLayout(28.dp, false), home.fit(on, 60.dp, 28.dp, 25.dp))
        assertFalse(home.fit(on.with(home.labels, "off"), 80.dp, 100.dp, 18.dp).label)
        assertEquals(IconLayout(0.dp, false), home.fit(on, 0.dp, 0.dp, 18.dp))
    }
}
