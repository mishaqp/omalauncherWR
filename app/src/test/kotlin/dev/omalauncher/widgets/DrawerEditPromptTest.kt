package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.OwlKind
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerEditPromptTest {
    private val bar = WidgetEngine.DRAWER_SEARCH_BAR
    private val drawer = "Night panel.owl"

    private fun spec(file: String, kind: OwlKind = OwlKind.Panel) = WidgetSpec(File(file), "Night", 1, 0, null, kind = kind)

    @Test fun anUpwardPanelReadsBothFilesAndAsksBeforeRestyling() {
        val cmd = editWidgetCommand("codex", spec(drawer), drawerFile = drawer)
        val question = cmd.indexOf("Ask me what to change")
        for (reference in listOf("README.md", "docs/panels.md", drawer, bar)) {
            assertTrue(reference, cmd.indexOf(reference) in 0 until question)
        }
        assertTrue(cmd, "wait for my answer" in cmd)
        assertTrue(cmd, "restyle the drawer" in cmd && "bottom search" in cmd)
        assertTrue(cmd, "owl-check" in cmd && "style.toml" in cmd && "home.drawer-search-bar" in cmd)
        assertFalse(cmd, WidgetEngine.BOTTOM_PANEL in cmd)
    }

    @Test fun theSearchEditorUsesTheOpenDrawerAsContextAndCanStayBarOnly() {
        val cmd = editDrawerCommand("qwen", drawer, fromSearchBar = true)
        assertTrue(cmd, "&& qwen " in cmd)
        assertTrue(cmd, drawer in cmd && bar in cmd)
        assertTrue(cmd, "only the search bar" in cmd)
        assertTrue(cmd, "Ask me what to change" in cmd)
    }

    @Test fun theStockFallbackIsAReferenceAndAnUnknownDrawerIsResolvedFromSettings() {
        val stock = editDrawerCommand("codex", WidgetEngine.STOCK_DRAWER)
        assertTrue(stock, "read-only" in stock && "edits in drawer.owl" in stock)
        val unknown = editDrawerCommand("codex", null, fromSearchBar = true)
        assertTrue(unknown, "gestures.swipe-up" in unknown && bar in unknown)
    }

    @Test fun theSameFileOnSwipeDownAndUnrelatedEditsKeepTheirOriginalPrompt() {
        assertFalse(bar in editWidgetCommand("codex", spec(drawer)))
        assertFalse(bar in editWidgetCommand("codex", spec("controls.owl"), drawerFile = drawer))
        assertFalse(bar in editWidgetCommand("codex", spec(WidgetEngine.BOTTOM_PANEL, OwlKind.Strip), drawerFile = drawer))
        assertFalse(bar in editWidgetCommand("codex", spec(drawer), problem = "cannot load", drawerFile = drawer))
    }
}
