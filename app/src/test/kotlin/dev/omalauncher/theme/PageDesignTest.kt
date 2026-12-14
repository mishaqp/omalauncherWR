package dev.omalauncher.theme

import dev.omalauncher.widgets.Screen
import org.junit.Assert.*
import org.junit.Test

class PageDesignTest {
    private val custom = PageDesign("Мой экран", "a".repeat(64), 9, 6, prompt = false, dock = true)
    private fun reload(style: Style) = StyleFile.decode(Toml.parse(Toml.write(StyleFile.encode(emptyMap(), style)))).also {
        assertTrue(it.problems.toString(), it.problems.isEmpty())
    }.style

    @Test fun savesOnlyOverridesAndClearsThemWithoutTouchingOtherPages() {
        val style = Style().withPageDesign(1, custom).withPageDesign(2, PageDesign(now = false))
        val next = reload(style)
        assertEquals(custom, next.pageDesign(1))
        assertEquals(PageDesign(now = false), next.pageDesign(2))
        assertEquals(PageDesign(), next.pageDesign(0))
        assertEquals(PageDesign(), next.pageDesign(1, Screen.COVER))
        assertEquals(Style(), reload(next.withPageDesign(1, PageDesign()).withPageDesign(2, PageDesign())))
    }

    @Test fun panelModesRoundTripAndDefaultIsAbsentFromOlderTables() {
        assertEquals("auto", PageDesign.parse(custom.table()).panels)
        assertFalse(PageDesign.parse(mapOf("panels" to "auto")).table().containsKey("panels"))
        for (mode in listOf("native", "separate", "combined")) {
            val modeDesign = custom.copy(panels = mode)
            val style = reload(Style().withPageDesign(3, modeDesign))
            assertEquals(modeDesign, style.pageDesign(3))
            assertEquals("auto", style.pageDesign(2).panels)
            assertEquals("auto", style.pageDesign(3, Screen.COVER).panels)
            assertEquals(mode, reload(style.copyPageStyle(3, 5)).pageDesign(5).panels)
            assertEquals(mode, reload(style.reorderPageStyles(mapOf(3 to 2))).pageDesign(2).panels)
            assertEquals(custom.table(), reload(style.withPageDesign(3, custom)).pageDesign(3).table())
        }
    }

    @Test fun externalMistakesKeepPreviousDesigns() {
        val original = Style().withPageDesign(1, custom)
        for (invalid in listOf("0={}", "2={ wallpaper='../x' }", "1={ rows=1 }", "1={columns=4}", "2={rows=6,columns=4.5}",
            "3={name='  '}", "4={dock=1}", "1={bogus=true}", "1={panels=''}", "1={panels='both'}", "1={panels=false}")) {
            val result = StyleFile.decode(Toml.parse("home.page-styles = { $invalid }"), original)
            assertTrue(invalid, result.problems.isNotEmpty())
            assertEquals(original, result.style)
        }
    }

    @Test fun copyingPreservesOverridesWithoutMovingTheHomePage() {
        val style = Style().withPageDesign(1, custom).withDock(1, DockAppearance.preset("neon"))
        val next = reload(style.copyPageStyle(1, 2))
        assertEquals(custom, next.pageDesign(2))
        assertEquals("neon", DockAppearance.from(next, 2).preset)
        assertEquals(1, next[Style.HOME_PAGE])
        assertEquals(style, next.copyPageStyle(3, 2))
    }

    @Test fun pageRenumberingMovesPanelSettingsAndHomeAlongWithThePage() {
        val style = Style().withPageDesign(1, custom).withDock(1, DockAppearance.preset("neon"))
            .with(Style.HOME_PAGE, 1)
        val moved = reload(style.reorderPageStyles(mapOf(0 to 0, 1 to 2, 2 to 1)))
        assertEquals(custom, moved.pageDesign(2))
        assertEquals(PageDesign(), moved.pageDesign(1))
        assertEquals("neon", DockAppearance.from(moved, 2).preset)
        assertEquals(2, moved[Style.HOME_PAGE])
        assertEquals(PageDesign(), moved.reorderPageStyles(mapOf(1 to 1), removed = 2).pageDesign(2))
    }
}
