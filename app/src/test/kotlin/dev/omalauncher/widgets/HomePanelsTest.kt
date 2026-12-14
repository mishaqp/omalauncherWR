package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.runtime.Services
import dev.omalauncher.widgets.runtime.WidgetInstance
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class HomePanelsTest {
    private fun pick(page: Int, vararg files: String, face: Boolean = false) =
        homePanels(page, face) { name -> name.takeIf { it in files } }

    @Test fun noOverridesRetainTheOriginalAndFacesNeverUseGridBars() {
        assertEquals(HomePanels<String>(), pick(1))
        for (page in -2..0) assertEquals(HomePanels<String>(), pick(page, "oml-combined.owl"))
        assertEquals(HomePanels<String>(), pick(4, "oml-now-p4.owl", "oml-dock.owl", face = true))
    }

    @Test fun sharedInsetsIgnorePerPagePanels() {
        val files = setOf("oml-dock.owl", "oml-now.owl", "oml-combined-p3.owl")
        assertEquals(HomePanels("oml-now.owl", "oml-dock.owl"), globalHomePanels { it.takeIf(files::contains) })
    }

    @Test fun overridesDoNotLeakAcrossPages() {
        val files = arrayOf("oml-dock.owl", "oml-now.owl", "oml-dock-p2.owl", "oml-preview-now-abc.owl")
        assertEquals(HomePanels("oml-now.owl", "oml-dock-p2.owl"), pick(2, *files))
        assertEquals(HomePanels("oml-now.owl", "oml-dock.owl"), pick(3, *files))
    }

    @Test fun aSharedBarUsesTheFirstVisiblePageWithAnOverride() {
        val files = setOf("oml-now-p1.owl", "oml-combined-p2.owl", "oml-dock.owl")
        fun pickPair(first: Int, next: Int?) = homePanels(first, false, next) { it.takeIf(files::contains) }
        assertEquals(HomePanels("oml-now-p1.owl", "oml-dock.owl"), pickPair(1, 2))
        assertEquals(HomePanels(null, "oml-combined-p2.owl", true), pickPair(3, 2))
        assertEquals(HomePanels(null, "oml-dock.owl"), pickPair(3, null))
    }

    @Test fun matchingCombinedPanelOwnsBothSlotsAndLocalAlwaysBeatsGlobal() {
        val both = arrayOf("oml-combined.owl", "oml-now.owl", "oml-dock-p2.owl", "oml-combined-p3.owl", "oml-now-p3.owl")
        assertEquals(HomePanels(null, "oml-combined.owl", true), pick(1, *both))
        assertEquals(HomePanels("oml-now.owl", "oml-dock-p2.owl"), pick(2, *both))
        assertEquals(HomePanels(null, "oml-combined-p3.owl", true), pick(3, *both))
        assertEquals(HomePanels("oml-now-p4.owl", null), pick(4, "oml-now-p4.owl", "oml-combined.owl"))
    }

    @Test fun explicitPageModesFilterLocalAdjacentAndGlobalPanelsBeforeSelection() {
        val files = setOf("oml-dock.owl", "oml-now-p1.owl", "oml-combined-p1.owl", "oml-combined-p2.owl", "oml-combined.owl")
        fun select(page: Int, mode: String, adjacent: Int? = null, available: Set<String> = files) =
            homePanels(page, false, adjacent, mode) { it.takeIf(available::contains) }
        val empty = HomePanels<String>()
        assertEquals(empty, select(1, "native", 2))
        assertEquals(HomePanels("oml-now-p1.owl", "oml-dock.owl"), select(1, "separate"))
        assertEquals(HomePanels("oml-now-p1.owl", "oml-dock.owl"), select(2, "separate", 1))
        assertEquals(HomePanels(null, "oml-dock.owl"), select(3, "separate"))
        assertEquals(HomePanels(null, "oml-combined-p1.owl", true), select(1, "combined"))
        assertEquals(HomePanels(null, "oml-combined-p2.owl", true), select(3, "combined", 2))
        assertEquals(HomePanels(null, "oml-combined.owl", true), select(3, "combined"))
        assertEquals(empty, select(1, "combined", available = setOf("oml-now-p1.owl", "oml-dock.owl")))
        assertEquals(empty, homePanels<String>(1, true, mode = "separate") { error(it) })
    }

    @Test fun widgetPanelsRequireAnExactHeaderAndAReservedSlotOrPreviewName() {
        val widget = """widget "Clock" { Text { text: "Time" } }"""
        val marked = PANEL_WIDGET_HEADER + widget
        val program = Compiler.compile(marked)
        assertEquals(OwlKind.Widget, program.kind)
        for (slot in PanelKind.entries) {
            for (file in listOf(slot.file(), slot.file(5))) {
                assertEquals(OwlKind.Strip, program.launcherKind(file, marked))
                for (other in listOf(widget, " " + marked, marked.replace("\n", "\r\n"), marked.replace("v1", "v2"))) {
                    assertEquals(OwlKind.Widget, program.launcherKind(file, other))
                }
            }
            val preview = "oml-preview-${slot.id}-omltmp-01234abCDE.owl"
            assertEquals(OwlKind.Strip, program.launcherKind(preview, marked))
            assertThrows(CompileError::class.java) { program.launcherKind(preview, widget) }
        }
        for (name in listOf("clock.owl", "oml-now-p0.owl", "oml-preview-now-abc.owl", "strip.owl")) {
            assertEquals(OwlKind.Widget, program.launcherKind(name, marked))
        }
    }

    @Test fun markedBarsRejectOtherKindsAndEmbeddedTerminalsOrBrowsers() {
        val strip = """strip { meta { owl: 24 }; Text { text: 1 } }"""
        assertEquals(OwlKind.Strip, Compiler.compile(strip).launcherKind("oml-now.owl", strip))
        for (source in listOf(strip, """face { meta { owl: 24 }; Text { text: 1 } }""",
            """widget { meta { owl: 24 }; Terminal { } }""",
            """widget { meta { owl: 24 }; Browser { url: "https://example.test/" } }""")) {
            val marked = PANEL_WIDGET_HEADER + source
            val program = Compiler.compile(marked)
            assertThrows(CompileError::class.java) { program.launcherKind("oml-dock.owl", marked) }
        }
    }

    @Test fun aWidgetPanelRunsItsOwnRootTapAndDetailScreenWithIndependentState() {
        val source = PANEL_WIDGET_HEADER + """
            widget {
              meta { owl: 24 }
              size: 4x2
              state taps = 0
              onTap: { taps = taps + 1; screen() }
              Text { text: taps }
              screen { Text { text: taps; onTap: close() } }
            }
        """.trimIndent()
        val p = Compiler.compile(source)
        assertEquals(OwlKind.Strip, p.launcherKind("oml-now.owl", source))
        assertEquals(4 to 2, p.size)
        val services = Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, method, _ ->
            error(method.name)
        } as Services
        val events = mutableListOf<Boolean>()
        val bar = WidgetInstance(p, services, { error(it) }, onScreen = { events += it })
        val original = WidgetInstance(p, services, { error(it) })
        requireNotNull(p.onTap).run(bar.root, emptyList())
        assertEquals(listOf(true), events)
        val detail = requireNotNull(p.screen).single() as WNode.Element
        detail.handlers.getValue("onTap").run(bar.root, emptyList())
        assertEquals(listOf(true, false), events)
        assertEquals(Num(1.0), bar.read(0))
        assertEquals(Num(0.0), original.read(0))
    }

    @Test fun onlyExactSlotNamesAndStagedFilesAreReserved() {
        for (file in listOf("strip.owl", ".stock-strip.owl", "oml-dock-p0.owl", "oml-now-p01.owl", "oml-dock-p2147483648.owl",
            "personal-oml-dock.owl", "oml-other.owl", "oml-now.owl.bak", "oml-preview-dock-../../x.owl")) {
            assertNull(file, homePanelKind(file))
        }
        assertEquals(PanelKind.DOCK, homePanelKind("oml-dock-p2147483647.owl"))
        for (name in listOf("oml-preview-dock-backup.owl", "oml-preview-now-abcdefghij.owl", "oml-preview-dock-omltmp-title.owl")) {
            assertFalse(isPanelPreview(name))
            assertNull(homePanelKind(name))
        }
        assertEquals(PanelKind.NOW, homePanelKind("oml-preview-now-omltmp-123abC7890.owl"))
        assertEquals(PanelKind.COMBINED, homePanelKind("oml-combined.owl"))
    }

    @Test fun templatesAndStagingAloneNeverTakeOverTheHomeScreen() {
        assertEquals(HomePanels<String>(), pick(1, "examples/oml-dock.owl", "oml-preview-dock-abc.owl", "strip.owl"))
    }
}
