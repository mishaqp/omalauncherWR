package dev.omalauncher.ui.home

import androidx.compose.ui.graphics.Color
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
}
