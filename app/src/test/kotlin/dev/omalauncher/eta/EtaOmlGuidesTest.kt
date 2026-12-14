package dev.omalauncher.eta

import dev.omalauncher.appwidgets.NativeWidgetRequest
import dev.omalauncher.appwidgets.androidWidgetCommand
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.BuildLimits
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.editByVoicePrompt
import dev.omalauncher.widgets.editWidgetCommand
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.newOwlCommand
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaOmlGuidesTest {
    private val widgets = File("src/main/assets/widgets")

    @Test fun widgetDiscoveryExamplesInThePromptAndGuideRunThroughBothParsers() {
        val prompt = etaApiSystemPrompt(BuildLimits(readsTexts = true, readsCallLog = true))
        val reads = Regex("""\{"action":"(?:inspect|list)"[^{}]*}""").findAll(prompt)
            .map { NativeWidgetRequest.parse(JSONObject(it.value)) }.toList()
        val commands = widgets.resolve("docs/home.md").readLines()
            .filter { it.startsWith("omalauncher android-widgets ") }
            .take(2).map { NativeWidgetRequest.parse(androidWidgetCommand(it.split(" ").drop(2))) }
        assertEquals(listOf("inspect", "list"), reads.map { it.action })
        assertEquals(listOf(1, 1), reads.map { it.page })
        assertEquals("", reads.last().query)
        assertEquals(reads, commands)
    }

    @Test fun agentGuidesAreBundledAndListedInTheIndex() {
        val prompt = etaApiSystemPrompt(BuildLimits(readsTexts = false, readsCallLog = false))
        val index = widgets.resolve("README.md").readText()
        for (page in listOf("home", "oml-home", "strip", "oml-panels", "oml-icons", "oml-prompt")) {
            assertTrue(page, widgets.resolve("docs/$page.md").isFile)
            assertTrue(page, "| docs/$page.md |" in index)
            assertTrue(page, "$page.md" in prompt)
        }
    }

    @Test fun stripRequestsUseTheOmlWorkflowForBothNewAndExistingBars() {
        val spec = WidgetSpec(File("oml-dock-p2.owl"), "Dock", 2, 0, null, kind = OwlKind.Strip)
        for (prompt in listOf(newOwlCommand("codex", OwlKind.Strip), editWidgetCommand("codex", spec),
            editWidgetCommand("codex", spec, "bad input"), editByVoicePrompt(spec))) {
            assertTrue("docs/oml-panels.md" in prompt)
            assertTrue("docs/oml-icons.md" in prompt)
            assertTrue("docs/oml-prompt.md" in prompt)
            assertTrue("before preview" in prompt)
            assertFalse("The launcher shows strip.owl" in prompt)
        }
    }

    @Test fun promptsKnowWhenToUseTheLiveHomeAndWhenToKeepChangesOutOfScope() {
        val api = etaApiSystemPrompt(BuildLimits(readsTexts = true, readsCallLog = true))
        for (text in listOf(api, ETA_CLI_BRIDGE, ETA_CODEX_INSTRUCTIONS)) {
            for (term in listOf("homeAppearance", "requestedRows", "oml-home", "Android widgets", "saved notes")) {
                assertTrue(term, term in text)
            }
        }
        assertTrue("arch_run" in api)
        assertTrue("android_widget" in api)
        assertTrue("Android root" in api)
        assertTrue("--page" in api)
        assertTrue("launcher_state" in api)
        assertFalse("you are root already" in api)
        for (kind in EtaWorkshopKind.entries) {
            val workshop = etaWorkshopInstructions(kind)
            assertTrue("Android widgets" in workshop)
            assertFalse("homeAppearance" in workshop)
        }
        assertTrue("Android widgets" in etaScreenGuide(""))
    }

    @Test fun guidesGiveTheNativeWidgetRouteAndRequireLiveVerification() {
        val api = etaApiSystemPrompt(BuildLimits(readsTexts = false, readsCallLog = false))
        for (term in listOf("android_widgets", "provider_id", "widget_id", "awaiting_user", "in_layout", "bound")) {
            assertTrue(term, term in api)
        }
        for (guide in listOf(ETA_CLI_BRIDGE, ETA_CODEX_INSTRUCTIONS, widgets.resolve("docs/home.md").readText())) {
            for (term in listOf("omalauncher android-widgets", "--provider", "--widget", "status", "awaiting_user")) {
                assertTrue(term, term in guide)
            }
        }
    }

    @Test fun wholePageGuidanceUsesMeasuredCellsAndKeepsTheNativeEditorInApiChats() {
        val api = etaApiSystemPrompt(BuildLimits(readsTexts = false, readsCallLog = false))
        for (text in listOf(api, ETA_CLI_BRIDGE, ETA_CODEX_INSTRUCTIONS)) {
            for (term in listOf("homeAppearance.grid", "actualRows", "page overrides", "contrast", "dockDesign", "--widget")) {
                assertTrue(term, term in text)
            }
        }
        for (term in listOf("home_page", "action=inspect", "action=preview", "action=apply",
            "eligibleForAutomaticSelection", "base_sha256", "verify_file")) {
            assertTrue(term, term in api)
        }
        assertFalse("home_page" in ETA_CLI_BRIDGE)
        val guide = widgets.resolve("docs/oml-home.md").readText()
        assertTrue("Fit the full guide in one owl_list response", guide.trimEnd().lines().size <= 60)
        for (term in listOf("areaPx", "cellPx", "gapPx", "occupied", "partial", "turned", "home.page-styles",
            "dock.pages", "home/errors.txt", "style/errors.txt")) {
            assertTrue(term, term in guide)
        }
    }

    @Test fun pageExampleAffectsOnlyTheTwoSpecifiedGrids() {
        val guide = widgets.resolve("docs/oml-icons.md").readText().substringAfter("## Edit one ordinary page")
        val text = guide.substringAfter("```toml\n").substringBefore("```")
        val decoded = StyleFile.decode(Toml.parse(text))
        assertTrue(decoded.problems.toString(), decoded.problems.isEmpty())
        assertEquals(4, decoded.style.pageDesign(1).columns)
        assertEquals(6, decoded.style.pageDesign(1).rows)
        assertEquals(false, decoded.style.pageDesign(1).prompt)
        assertEquals(6, decoded.style.pageDesign(2).columns)
        assertEquals(9, decoded.style.pageDesign(2).rows)
        assertEquals(Style.ROWS.default, decoded.style[Style.ROWS])
        assertEquals(Style.SHOW_HOME_PROMPT.default, decoded.style[Style.SHOW_HOME_PROMPT])
    }

    @Test fun exampleUsesValidGridAndIconSettings() {
        val guide = widgets.resolve("docs/oml-icons.md").readText()
        val text = guide.substringAfter("```toml\n").substringBefore("```")
        val decoded = StyleFile.decode(Toml.parse(text))
        assertTrue(decoded.problems.toString(), decoded.problems.isEmpty())
        assertEquals(10, decoded.style[Style.ROWS])
        assertEquals(115, decoded.style[Style.DOCK_ICONS.scale])
        assertEquals("on", decoded.style[Style.STUDIO_ICONS.labels])
        assertEquals("rounded", decoded.style[Style.HOME_ICONS.shape])
    }
}
