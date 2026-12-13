package dev.omalauncher.eta

import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.BuildLimits
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.editByVoicePrompt
import dev.omalauncher.widgets.editWidgetCommand
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.newOwlCommand
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaOmlGuidesTest {
    private val widgets = File("src/main/assets/widgets")

    @Test fun agentGuidesAreBundledAndListedInTheIndex() {
        val prompt = etaApiSystemPrompt(BuildLimits(readsTexts = false, readsCallLog = false))
        val index = widgets.resolve("README.md").readText()
        for (page in listOf("strip", "oml-panels", "oml-icons", "oml-prompt")) {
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
