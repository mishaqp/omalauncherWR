package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.DesktopStyle
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.Toml
import dev.omalauncher.ui.ThemePalette
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PromptStyleTest {
    @get:Rule val temp = TemporaryFolder()
    private val palette = ThemePalette(mapOf("cyan" to "#00ddee", "foreground" to "#eeeeee"))

    @Test fun existingStylesKeepTheWidgetFrameAndThemeText() {
        val old = Toml.parse(
            """
            [widgets]
            border = "cyan"
            border-focused = "#345678"
            border-width = 0.5
            opacity = 0.6
            frost = true
            [corners]
            scale = 0.5
            """.trimIndent(),
        )
        val style = StyleFile.decode(old).style
        assertEquals(old, StyleFile.encode(emptyMap(), style) - StyleFile.VERSION_KEY)
        val prompt = PromptStyle(style, palette)
        assertEquals(palette.foreground, prompt.foreground)
        assertEquals(palette.muted, prompt.muted)
        assertEquals(palette.accent, prompt.accent)
        assertEquals(palette.background.copy(alpha = 0.6f), prompt.background)
        assertEquals(Color(0xff00ddee), prompt.border)
        assertEquals(Color(0xff345678), prompt.focusBorder)
        assertEquals(0.5.dp, prompt.borderWidth)
        assertEquals(2.dp, prompt.focusWidth)
        assertEquals(8f, prompt.radius, 0f)
        assertEquals(Style.TILE_FROST_DP, prompt.frost, 0.0)
    }

    @Test fun documentedOverridesAreIndependentAndSurviveDesktopBackup() {
        val doc = File("src/main/assets/widgets/docs/oml-prompt.md").readText()
        val example = Toml.parse(doc.substringAfter("```toml\n").substringBefore("```"))
        val decoded = StyleFile.decode(example)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(example.keys, decoded.style.changed(Style()))
        val backup = temp.newFolder()
        DesktopStyle.export(temp.newFolder(), backup, decoded.style)
        val restored = DesktopStyle.validate(backup)
        assertEquals(decoded.style, restored)
        val prompt = PromptStyle(restored, palette)
        assertEquals(Color(0xff080d16).copy(alpha = 0.94f), prompt.background)
        assertEquals(Color(0xfff4f8ff), prompt.foreground)
        assertEquals(Color(0xffa9bad0), prompt.muted)
        assertEquals(Color(0xff9cd6ff), prompt.accent)
        assertEquals(Color(0xff36475d), prompt.border)
        assertEquals(Color(0xff8bcfff), prompt.focusBorder)
        assertEquals(1.dp, prompt.borderWidth)
        assertEquals(2.dp, prompt.focusWidth)
        assertEquals(22f, prompt.radius, 0f)
        assertEquals(Style.GLASS, restored[Style.TILE_OPACITY], 0.0)
        assertEquals(0.0, restored[Style.CORNER_SCALE], 0.0)
    }

    @Test fun zeroAndMissingValuesHaveDifferentMeanings() {
        val settings = mapOf("prompt.radius" to 0.0, "prompt.opacity" to 0.0, "prompt.border-width" to 0.0,
            "prompt.accent" to "cyan", "prompt.foreground" to "color8", "corners.scale" to 1.0)
        val decoded = StyleFile.decode(settings)
        assertTrue(decoded.problems.isEmpty())
        val prompt = PromptStyle(decoded.style, palette)
        assertEquals(RectangleShape, prompt.shape)
        assertEquals(0f, prompt.background.alpha, 0f)
        assertEquals(0.dp, prompt.borderWidth)
        assertEquals(2.dp, prompt.focusWidth)
        assertEquals(Color(0xff00ddee), prompt.accent)
        assertEquals(palette.foreground, prompt.foreground)
        val reset = StyleFile.decode(mapOf("corners.scale" to 1.0), decoded.style)
        val inherited = PromptStyle(reset.style, palette)
        assertEquals(16f, inherited.radius, 0f)
        assertEquals(palette.background.copy(alpha = Style.GLASS.toFloat()), inherited.background)
        assertEquals(2.dp, inherited.borderWidth)
        assertEquals(palette.accent, inherited.accent)
    }

    @Test fun recordingLevelFitsInsideTheRoundedFocusedFrame() {
        val style = Style().with(Style.PROMPT_RADIUS, 24.0).with(Style.PROMPT_BORDER_WIDTH, 8.0)
        val prompt = PromptStyle(style, palette)
        val size = Size(640f, 96f)
        val full = prompt.recordingBounds(size, Density(2f), 1f)
        assertEquals(Rect(48f, 74f, 592f, 80f), full)
        val quiet = prompt.recordingBounds(size, Density(2f), 0f)
        assertEquals(full.left, quiet.left, 0f)
        assertEquals(full.width * .05f, quiet.width, .001f)
        assertEquals(full, prompt.recordingBounds(size, Density(2f), 1.1f))
    }

    @Test fun squarePromptReservesOnlyTheFocusedBorder() {
        val prompt = PromptStyle(Style().with(Style.PROMPT_RADIUS, 0.0).with(Style.PROMPT_BORDER_WIDTH, 0.0), palette)
        assertEquals(Rect(2f, 43f, 318f, 46f), prompt.recordingBounds(Size(320f, 48f), Density(1f), 1f))
    }

    @Test fun rejectedOverridesKeepTheLastGoodValues() {
        val previous = Style().with(Style.PROMPT_RADIUS, 24.0).with(Style.PROMPT_OPACITY, 1.0)
            .with(Style.PROMPT_BORDER_WIDTH, 3.5).with(Style.PROMPT_BACKGROUND, "cyan")
        val bad = mapOf("prompt.radius" to 25.0, "prompt.opacity" to 1.1, "prompt.border-width" to -2.0, "prompt.background" to "#abc")
        val decoded = StyleFile.decode(bad, previous)
        assertEquals(bad.keys, decoded.problems.map { it.substringBefore(':') }.toSet())
        assertEquals(previous, decoded.style)
        assertEquals(3.5.dp, PromptStyle(decoded.style, palette).focusWidth)
    }
}
