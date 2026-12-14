package dev.omalauncher.widgets

import dev.omalauncher.theme.PageDesign
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.sha256Hex
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PanelWidgetCopyTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root
    private val source = """widget "Clock" { meta { owl: 24 }; size: 4x1; Text { text: "09:42" } }"""
    private fun original(text: String = source): WidgetSpec {
        val file = folder.newFile("clock.owl").apply { writeText(text) }
        return WidgetSpec(file, "Clock", 1, 0, Compiler.compile(text), stamp = file.lastModified(), sourceHash = sha256Hex(file.readBytes()))
    }

    @Test fun panelHasAnIndependentSourceAndTheGridKeepsTheOriginal() = runBlocking {
        val spec = original()
        for (slot in PanelKind.entries) {
            val file = dir.resolve(slot.file(1))
            assertTrue(installPanelWidget(dir, 1, slot, spec, spec.sourceHash!!, { assertEquals(source, it) }) { true })
            val text = file.readText()
            assertEquals(PANEL_WIDGET_HEADER + source, text)
            assertEquals(OwlKind.Strip, Compiler.compile(text).launcherKind(file.name, text))
            assertFalse(Files.isSameFile(file.toPath(), spec.file.toPath()))
            file.writeText("a later edit")
            val retry = runCatching { installPanelWidget(dir, 1, slot, spec, spec.sourceHash) { true } }
            assertTrue(retry.exceptionOrNull() is FileAlreadyExistsException)
            assertEquals("a later edit", file.readText())
        }
        assertEquals(source, spec.file.readText())
        assertEquals(4, dir.listFiles()!!.size)
    }

    @Test fun staleEditsFailedValidationAndSymlinksLeaveNoFilesBehind() = runBlocking {
        val spec = original()
        val hash = requireNotNull(spec.sourceHash)
        suspend fun install() = installPanelWidget(dir, 1, PanelKind.NOW, spec, hash) { true }
        assertFalse(installPanelWidget(dir, 1, PanelKind.NOW, spec, hash) { false })
        assertTrue(runCatching { installPanelWidget(dir, 1, PanelKind.NOW, spec, hash, { error("Denied") }) { true } }.isFailure)
        spec.file.writeText(source.replace("09:42", "10:30"))
        assertTrue(runCatching { install() }.isFailure)
        val moved = folder.newFile("other").apply { writeText(source) }
        spec.file.delete()
        Files.createSymbolicLink(spec.file.toPath(), moved.toPath())
        assertTrue(runCatching { install() }.isFailure)
        assertEquals(setOf("clock.owl", "other"), dir.list()!!.toSet())
    }

    @Test fun repeatedImportKeepsASingleHeader() = runBlocking {
        val spec = original(PANEL_WIDGET_HEADER + source)
        assertTrue(installPanelWidget(dir, 2, PanelKind.DOCK, spec, spec.sourceHash!!) { true })
        assertEquals(PANEL_WIDGET_HEADER + source, dir.resolve("oml-dock-p2.owl").readText())
    }

    @Test fun showingAWidgetOnlyEnablesItsOwnSlot() {
        val old = PageDesign("My grid", columns = 7, rows = 7, prompt = false, dock = false, now = false, panels = "native")
        assertEquals(old.copy(panels = "separate", now = true), old.showPanelWidget(PanelKind.NOW))
        assertEquals(old.copy(panels = "separate", dock = true), old.showPanelWidget(PanelKind.DOCK))
        assertEquals(old.copy(panels = "combined", dock = true, now = true), old.showPanelWidget(PanelKind.COMBINED))
    }
}
