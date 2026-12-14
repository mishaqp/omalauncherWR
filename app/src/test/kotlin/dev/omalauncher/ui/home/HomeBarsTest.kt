package dev.omalauncher.ui.home

import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.withPageDesign
import dev.omalauncher.widgets.HomePanels
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.runtime.WidgetInstance
import org.junit.Assert.*
import org.junit.Test

class HomeBarsTest {
    private val hidden = Style().withPageDesign(3, PageDesign(prompt = false, dock = false, now = false))
    private val combined = HomePanels(dock = "oml-combined.owl", combined = true)
    private val split = HomePanels("oml-now-p3.owl", "oml-dock.owl")

    private fun Style.bars(
        page: Int? = 3, screen: Screen = Screen.MAIN, face: Boolean = false,
        panels: HomePanels<String> = HomePanels(), favorites: Boolean? = true, nativeNow: Boolean? = true,
        hasFavorites: Boolean? = favorites,
    ) = homeBars(screen, page, face, panels, favorites, nativeNow, hasFavorites)

    @Test fun onlyMainGridsOfferTheEditorAndTheirOwnName() {
        val style = hidden.withPageDesign(3, PageDesign(name = "Work"))
        assertEquals("Work", style.editablePageDesign(Screen.MAIN, 3, false)?.name)
        assertEquals(PageDesign(), style.editablePageDesign(Screen.MAIN, 1, false))
        assertNull(style.editablePageDesign(Screen.MAIN, 3, true))
        assertNull(style.editablePageDesign(Screen.MAIN, 0, false))
        assertNull(style.editablePageDesign(Screen.COVER, 3, false))
        assertNull(style.editablePageDesign(Screen.UNFOLDED, 3, false))
    }

    @Test fun onlyTheTargetGridUsesTheOverrides() {
        val expected = HomeBars<String>(true, favorites = true, nativeNow = true)
        assertEquals(HomeBars<String>(false), hidden.bars())
        assertEquals(expected, hidden.bars(1))
        assertEquals(expected, hidden.bars(0))
        assertEquals(expected, hidden.bars(null))
        assertEquals(expected, hidden.bars(face = true))
        assertEquals(expected, hidden.bars(screen = Screen.COVER))
        assertEquals(expected, hidden.bars(screen = Screen.UNFOLDED))
        assertTrue(needsPromptDrawer(hidden.bars().prompt, false, PromptRequest.Type))
        assertTrue(showPromptBar(hidden.bars().prompt, true))
    }

    @Test fun hidingEitherHalfHidesTheCombinedWidgetWithoutExposingNativeFallbacks() {
        assertEquals(HomeBars(true, combined), Style().bars(panels = combined))
        for (design in listOf(PageDesign(dock = false), PageDesign(now = false))) {
            val style = Style().withPageDesign(3, design)
            assertEquals(HomeBars<String>(true), style.bars(panels = combined))
            val visible = style.bars(panels = split)
            assertEquals(if (design.now == false) null else split.now, visible.custom.now)
            assertEquals(if (design.dock == false) null else split.dock, visible.custom.dock)
            assertFalse(visible.recent)
            assertFalse(visible.favorites == true)
            assertFalse(visible.nativeNow == true)
        }
    }

    @Test fun perPageModesLeaveOtherPagesAndTheInstalledBarsAlone() {
        val native = HomeBars<String>(true, favorites = true, nativeNow = true)
        val style = Style().withPageDesign(1, PageDesign(panels = "native"))
            .withPageDesign(2, PageDesign(panels = "separate"))
            .withPageDesign(3, PageDesign(panels = "combined"))
        for (installed in listOf(split, combined)) {
            assertEquals(native, style.bars(1, panels = installed))
            assertEquals(HomeBars(true, installed), style.bars(4, panels = installed))
            assertEquals(HomeBars(true, installed), style.bars(1, Screen.COVER, panels = installed))
            for (page in 1..4) {
                assertEquals(native, style.bars(page))
                assertEquals(native, style.with(Style.CUSTOM_BARS, false).bars(page, panels = installed))
            }
        }
        assertEquals(HomeBars(true, split), style.bars(2, panels = split))
        assertEquals(native, style.bars(2, panels = combined))
        assertEquals(HomeBars(true, combined), style.bars(3, panels = combined))
        assertEquals(native, style.bars(3, panels = split))
        val dockOnly = HomePanels(dock = split.dock)
        assertEquals(HomeBars(true, dockOnly, nativeNow = true), style.bars(2, panels = dockOnly))
    }

    @Test fun draftModeChangesThePreviewWithoutChangingTheLiveModeOrVisibilityFlags() {
        val style = Style().withPageDesign(3, PageDesign(panels = "native"))
        fun preview(mode: String, dock: Boolean? = null, now: Boolean? = null) =
            style.homeBars(Screen.MAIN, 3, false, combined, true, true, draft = PageDesign(dock = dock, now = now, panels = mode))
        assertEquals(HomeBars(true, combined), preview("combined"))
        assertEquals(HomeBars(true, combined), preview("auto"))
        assertEquals(HomeBars<String>(true), preview("combined", now = false))
        assertEquals(HomeBars<String>(true, nativeNow = true), preview("native", dock = false))
        assertEquals(HomeBars<String>(true, favorites = true, nativeNow = true), style.bars(panels = combined))
        val noSummary = style.bars(panels = combined, nativeNow = null)
        assertNull(noSummary.nativeNow)
        assertTrue(noSummary.favorites == true)
    }

    @Test fun showingNativePanelsPreservesSourceAndPermissionSettings() {
        val style = Style().with(Style.SHOW_HOME_PROMPT, false).with(Style.CUSTOM_BARS, false)
            .with(Style.RECENT_APPS, false).withPageDesign(3, PageDesign(prompt = true, dock = true, now = true))
        val shown = style.bars(panels = split, favorites = false, nativeNow = false, hasFavorites = true)
        assertEquals(HomeBars<String>(true, favorites = true, nativeNow = true), shown)
        assertEquals(HomeBars<String>(false), style.bars(4, favorites = false, nativeNow = false, hasFavorites = true))
        val empty = style.bars(panels = combined, favorites = false, nativeNow = null)
        assertFalse(empty.dock || empty.now)
        assertTrue(Style().bars(favorites = false).recent)
        assertFalse(hidden.bars(favorites = false).recent)
    }

    @Test fun previewUsesTheDraftInsetsWithoutChangingTheLivePage() {
        val metrics = HomeBarMetrics(false, 8, 4, 48, 60, 44, 56, 40, 200, 100)
        val frame = PageViewport(GridArea(600, 1200, 1, false, null, 0, 0, null, null, 16), GridPad(0, 0, 0, 0), metrics)
        val none = HomePanels<WidgetInstance>()
        val draft = hidden.homeBars(Screen.MAIN, 3, false, none, true, true, draft = PageDesign())
        val live = hidden.homeBars(Screen.MAIN, 3, false, none, true, true)
        val preview = frame.bounds(draft, 48, null)
        assertTrue(preview.height < frame.bounds(live, 48, null).height)
        assertTrue(preview.grid(6, 0, 0).rows < frame.bounds(live, 48, null).grid(6, 0, 0).rows)
        assertFalse(live.prompt || live.dock || live.now)
    }

    @Test fun hiddenPanelsReleaseMeasuredSpaceAtTheBottomAndOnEitherSide() {
        val metrics = HomeBarMetrics(false, edge = 8, gap = 4, prompt = 48, favorites = 60,
            recent = 44, fallback = 56, summary = 40, dockLimit = 200, nowLimit = 100)
        val system = GridPad(3, 5, 6, 9)
        val none = HomeBars<WidgetInstance>(false)
        val dock = none.copy(favorites = true)
        val now = none.copy(nativeNow = true)
        val all = dock.copy(prompt = true, nativeNow = true)
        assertEquals(system, metrics.keepClear(system, none, null, 99))
        assertEquals(GridPad(3, 5, 6, 77), metrics.keepClear(system, dock, null, 99))
        assertEquals(GridPad(3, 5, 6, 57), metrics.keepClear(system, now, null, 99))
        assertEquals(GridPad(3, 5, 6, 208), metrics.keepClear(system, all, null, 99))
        val rail = metrics.copy(vertical = true)
        assertEquals(system, rail.keepClear(system, none, HomeSide.Left, 99))
        assertEquals(GridPad(123, 5, 6, 49), rail.keepClear(system, all, HomeSide.Left, 99))
        assertEquals(GridPad(3, 5, 74, 9), rail.keepClear(system, dock, HomeSide.Right, 99))
        assertEquals(GridPad(3, 5, 6, 49), rail.keepClear(system, now, HomeSide.Right, 99))
        assertEquals(GridPad(3, 5, 62, 9), rail.keepClear(system, none.copy(prompt = true), HomeSide.Right, 99))
    }
}
