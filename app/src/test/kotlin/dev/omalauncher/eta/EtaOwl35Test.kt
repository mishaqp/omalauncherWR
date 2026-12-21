package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaOwl35Test {
    @get:Rule val folder = TemporaryFolder()

    private val docs = EtaWorkshopDocs { File("src/main/assets", it).readText() }
    private val panel = """panel "Drawer" { meta { owl: 35 }; bar: {background: surface, color: foreground}; Text { text: query } }"""

    @Test fun workshopAndChatCanReachTheCurrentLanguageReference() {
        val level = Compiler.LEVEL
        val readme = File("src/main/assets/widgets/README.md").readText()
        assertTrue("This launcher has $level." in readme)
        assertTrue(etaOwlGuides.containsAll(listOf("versions", "panels")))
        val pages = docs.requested("DOCS: versions.md, panels.md")
        val reference = docs.supplement(pages)
        assertTrue("This launcher has $level" in reference)
        assertTrue("**$level**" in reference)
        assertTrue("**35**" in reference)
        assertTrue("bar: {background:" in reference)
        assertTrue("borderWidth" in reference)
        assertTrue(reference.length < 11_200)
        val repair = docs.context(EtaWorkshopKind.Widget, "battery", "needs owl 35")
        assertTrue("**$level**" in repair)
        assertTrue("**34**" in repair)
        assertTrue(repair.length < 23_500)
    }

    @Test fun drawerInspectionUsesTheCompilerWithoutGrantingWriteAccess() {
        val dir = folder.newFolder()
        val files = EtaOwlFiles(dir, null)
        val stock = File(dir, ".stock-drawer.owl").apply { writeText("""panel { meta { owl: 11 }; Text { text: "bar:" } }""") }
        fun read() = files.read("drawer.owl").launcherRead("drawer.owl")
        val old = read()
        assertEquals(stock.name, old.getString("sourceFile"))
        assertFalse(old.getJSONObject("compiler").getBoolean("hasPromptBarStyle"))
        val custom = File(dir, "drawer.owl").apply { writeText(panel) }
        val current = read()
        assertTrue(current.getBoolean("readOnly"))
        assertEquals(panel, current.getString("source"))
        val check = current.getJSONObject("compiler")
        assertEquals("passed", check.getString("status"))
        assertEquals(Compiler.LEVEL, check.getInt("level"))
        assertEquals(35, check.getInt("sourceLevel"))
        assertTrue(check.getBoolean("hasPromptBarStyle"))
        assertThrows(IllegalArgumentException::class.java) {
            EtaOwlFiles(dir, custom.name).save(custom.name, panel, current.getString("sha256"))
        }
        custom.writeText(panel.replace("35", "34"))
        val failed = read().getJSONObject("compiler")
        assertEquals("failed", failed.getString("status"))
        assertTrue("needs owl 35" in failed.getString("diagnostic"))
        assertFalse(failed.has("hasPromptBarStyle"))
        custom.writeText("""widget "Other" { Text { text: "bar:" } }""")
        val wrongKind = read().getJSONObject("compiler")
        assertEquals("wrong_kind", wrongKind.getString("status"))
        assertEquals("panel", wrongKind.getString("expectedKind"))
    }

    @Test fun workshopPreservesTheDeclaredLevelAndExplainsPanelOnlyFeatures() {
        for (kind in EtaWorkshopKind.entries) {
            val word = if (kind == EtaWorkshopKind.Widget) "widget" else "app"
            fun check(code: String) = etaCheckWorkshopSource(code, emptyList(), kind)
            for (level in listOf(8, 34, 35)) {
                val checked = check("""$word "Reader" { meta { owl: $level }; Text { text: "bar" } }""")
                assertEquals(level, checked.program.level)
                assertEquals(if (word == "app") OwlKind.App else OwlKind.Widget, checked.program.kind)
            }
            assertTrue("bar" in etaWorkshopInstructions(kind))
            val error = assertThrows(IllegalArgumentException::class.java) { check(panel) }
            assertTrue("panel" in error.message.orEmpty())
            assertTrue(word in error.message.orEmpty())
            val invalid = """$word "Reader" { meta { owl: 35 }; bar: {color: red}; Text { text: "Open" } }"""
            val misuse = assertThrows(IllegalArgumentException::class.java) { check(invalid) }
            assertTrue("panel" in misuse.message.orEmpty())
            assertTrue(misuse.message.orEmpty().startsWith("1:${invalid.indexOf("bar:") + 1}:"))
            val expression = """$word "Reader" { meta { owl: 35 }; Text { text: true ? bar : "Open" } }"""
            val unknown = assertThrows(IllegalArgumentException::class.java) { check(expression) }
            assertTrue("unknown name 'bar'" in unknown.message.orEmpty())
        }
    }
}
