package dev.omalauncher.ui.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.compositeOver
import dev.omalauncher.ui.ThemePalette
import dev.omalauncher.ui.contrast
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.WidgetInstance
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerSearchStyleTest {
    private val light = ThemePalette(mapOf("background" to "#ffffff", "foreground" to "#141414", "mode" to "light"))

    private fun panel(body: String): WidgetInstance {
        val services = Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services
        return WidgetInstance(Compiler.compile("panel \"apps\" { meta { owl: 29 } $body }"), services, { error(it) })
    }

    @Test fun existingNightDrawerGetsReadableSearchEvenOnALightLauncher() {
        val style = drawerSearchStyle(panel("Column { fill: true; background: #07182b }"), light)
        assertEquals(Color(0xff07182b), style.backdrop)
        assertTrue(style.fill.blue > style.fill.red)
        assertTrue(style.accent.blue > style.accent.red)
        assertTrue(contrast(style.foreground, style.fill) >= 4.5f)
        assertTrue(contrast(style.hint, style.fill) >= 4.5f)
    }

    @Test fun legacyMetadataCanOverrideTheFieldWithoutRaisingTheLanguageLevel() {
        val style = drawerSearchStyle(
            panel("meta { drawerSearch: { backdrop: #112233, fill: transparent, border: transparent, accent: #43caff } } Box { }"),
            light,
        )
        assertEquals(Color(0xff112233), style.backdrop)
        assertEquals(0f, style.fill.alpha, 0f)
        assertEquals(0f, style.border.alpha, 0f)
        assertEquals(Color(0xff43caff), style.accent)
    }

    @Test fun searchFollowsTheRootWhenTheDrawerChangesItsOwnPalette() {
        val drawer = panel("""
            state night = true
            let paper = night ? #07182b : #edf2f5
            onSubmit: night = false
            Column { fill: true; background: paper }
        """.trimIndent())
        assertEquals(Color(0xff07182b), drawerSearchStyle(drawer, light).backdrop)
        drawer.submit("day")
        assertEquals(Color(0xffedf2f5), drawerSearchStyle(drawer, light).backdrop)
    }

    @Test fun missingOrUnusableHintsFallBackToTheLauncherTheme() {
        val theme = ThemePalette(emptyMap())
        val plain = drawerSearchStyle(null, theme)
        assertEquals(0f, plain.backdrop.alpha, 0f)
        assertEquals(theme.surface, plain.fill)
        assertEquals(plain, drawerSearchStyle(panel("meta { drawerSearch: { fill: 42 } } Box { }"), theme))
    }

    @Test fun translucentFieldUsesItsVisibleColorForLegibility() {
        val style = drawerSearchStyle(panel("meta { drawerSearch: { fill: #0000000a } } Column { fill: true; background: #fafafa }"), ThemePalette(emptyMap()))
        assertTrue(contrast(style.foreground, style.fill.compositeOver(style.backdrop)) >= 4.5f)
        assertTrue(contrast(style.hint, style.fill.compositeOver(style.backdrop)) >= 4.5f)
    }

    @Test fun layeredDrawerTintsTheFieldWithTheActualLowerEdge() {
        val purple = Color(0xff1a1921)
        val grayTheme = ThemePalette(mapOf("accent" to "#bbbbbb", "background" to "#262626"))
        val layered = panel("Box { fill: true; Box { fill: true; background: #1a1921 } }")
        val style = drawerSearchStyle(layered, grayTheme, purple)
        assertEquals(purple, style.backdrop)
        assertTrue(style.fill.blue > style.fill.green)
        assertTrue(style.accent.blue > style.accent.green)
        val manual = panel("meta { drawerSearch: { backdrop: transparent } } Box { }")
        assertEquals(0f, drawerSearchStyle(manual, grayTheme, purple).backdrop.alpha, 0f)
    }

    @Test fun aSavedSearchBarOverridesOnlyItsOwnFieldsAcrossDifferentDrawers() {
        val custom = panel("""meta { drawerSearch: { fill: transparent, accent: #cbb8ff, radius: 32, height: 56,
            borderWidth: 0, sideMargin: 8, leadingInset: 28, textSize: 17, showIcon: false, placeholder: "Find anything" } } Box { }""")
        for (color in listOf("#07182b", "#1a1921")) {
            val drawer = panel("meta { drawerSearch: { backdrop: $color, fill: #ff0000 } } Box { }")
            val inherited = drawerSearchStyle(drawer, light)
            val actual = drawerSearchStyle(drawer, light, skin = custom)
            assertEquals(inherited.backdrop, actual.backdrop)
            assertEquals(0f, actual.fill.alpha, 0f)
            assertEquals(Color(0xffcbb8ff), actual.accent)
            assertEquals(32.dp, actual.radius)
            assertEquals(56.dp, actual.height)
            assertEquals(0.dp, actual.borderWidth)
            assertEquals(8.dp, actual.sideMargin)
            assertEquals(28.dp, actual.leadingInset)
            assertEquals(17.sp, actual.textSize)
            assertEquals(false, actual.showIcon)
            assertEquals("Find anything", actual.placeholder)
        }
    }

    @Test fun badSearchBarValuesPreserveTheDrawerFallbackAndUsableInputSize() {
        val drawer = panel("meta { drawerSearch: { fill: #123456 } } Box { }")
        val invalid = panel("""meta { drawerSearch: { fill: 42, height: 1, sideMargin: 999, placeholder: " ", showIcon: 1 } } Box { }""")
        val style = drawerSearchStyle(drawer, light, skin = invalid)
        assertEquals(Color(0xff123456), style.fill)
        assertEquals(48.dp, style.height)
        assertEquals(48.dp, style.sideMargin)
        assertEquals(null, style.placeholder)
        assertTrue(style.showIcon)
    }

    @Test fun verticalGradientHasItsBottomColorBeforeTheFirstRenderedFrame() {
        val drawer = panel("Box { fill: true; background: linear(0, 0, 0, 1, [#34334a, #1a1921]) }")
        assertEquals(Color(0xff1a1921), drawerSearchStyle(drawer, light).backdrop)
    }
}
