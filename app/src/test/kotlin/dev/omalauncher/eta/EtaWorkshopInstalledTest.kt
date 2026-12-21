package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaWorkshopInstalledTest {
    @get:Rule val folder = TemporaryFolder()
    private val source = """widget "Score" { state points = 0 persist; Text { text: points } }""" + "\r\n"
    private val menu by lazy { folder.newFolder() }
    private val privateDir by lazy { folder.newFolder() }
    private val files by lazy { EtaWorkshopFiles(privateDir, menu) }
    private val target by lazy { File(menu, "score.owl").apply { writeText(source) } }

    private fun spec(file: File = target): WidgetSpec {
        val code = file.readText()
        val program = Compiler.compile(code)
        return WidgetSpec(file, program.name, 1, 0, program, kind = program.kind, stamp = file.lastModified(),
            sourceSha = sha256Hex(file.readBytes())).onPage(2)
    }

    private fun selection(file: File = target) = requireNotNull(EtaWorkshopInstalled.from(spec(file)) { true })

    @Test fun importingKeepsTheInstalledFileIntactAndPinsTheOriginalThroughHistoryRotation() {
        val selected = selection()
        assertEquals(2, selected.page)
        val initial = files.importInstalled(selected)
        assertEquals(initial, files.open(initial.id))
        assertEquals(target.name, initial.fileName)
        assertEquals(selected.sha, initial.publishedSha)
        assertEquals(source, files.check(initial).installSource)
        assertNull(initial.model)
        assertTrue(initial.messages.isEmpty())
        var draft = initial
        repeat(30) { n -> draft = draft.revised(files.check(draft, source.replace("Score", "Score $n"))) }
        files.save(draft)
        assertEquals(source, target.readText())
        assertEquals(ETA_WORKSHOP_REVISIONS, draft.revisions.size)
        assertEquals(source.trim(), draft.revisions.first().source)
        val updated = files.publish(draft, files.check(draft).sha)
        assertEquals(draft.source, target.readText())
        val restored = files.restoreRevision(files.open(updated.id)!!, 0)
        assertEquals(draft.source, target.readText())
        assertEquals(draft.source, restored.revisions.last().source)
        assertEquals(source.trim(), restored.source)
        files.publish(restored, files.check(restored).sha)
        assertEquals(source, target.readText())
        assertEquals(listOf(target.name), menu.list()!!.toList())
    }

    @Test fun failedPlacementRestoresTheExactBytesAndPreservesConcurrentEdits() {
        val initial = files.importInstalled(selection())
        val draft = files.save(initial.revised(files.check(initial, source.replace("Score", "Other"))))
        val sha = files.check(draft).sha
        val change = files.publishReversible(draft, sha)
        change.rollback()
        assertEquals(source, target.readText())
        assertEquals(draft, files.open(draft.id))
        assertThrows(IllegalStateException::class.java) {
            files.publish(draft, sha) { target.writeText("external") }
        }
        assertEquals("external", target.readText())
        assertThrows(IllegalStateException::class.java) { files.checkUpdate(draft, files.check(draft)) }
        target.writeText(source)
        val next = files.publishReversible(draft, sha)
        target.writeText("external")
        assertThrows(IllegalStateException::class.java) { next.rollback() }
        assertEquals("external", target.readText())
    }

    @Test fun selectionsRequireTheOriginalDirectoryAndCompiledHashEvenWhenTheTimestampMatches() {
        val selected = selection()
        val time = target.lastModified()
        target.writeText(source.replace("Score", "Other"))
        assertTrue(target.setLastModified(time))
        assertThrows(IllegalStateException::class.java) { files.importInstalled(selected) }
        val other = File(folder.newFolder(), target.name).apply { writeText(source) }
        assertThrows(IllegalArgumentException::class.java) { files.importInstalled(selection(other)) }
        Files.delete(target.toPath())
        Files.createSymbolicLink(target.toPath(), other.toPath())
        assertThrows(IllegalArgumentException::class.java) { files.importInstalled(selected) }
        assertEquals(source, other.readText())
        assertTrue(files.projects().isEmpty())
    }

    @Test fun userWidgetsMustPassTheSameChecksAsWorkshopDraftsAndPreservePersistedData() {
        assertNull(EtaWorkshopInstalled.from(spec()) { false })
        val app = File(menu, "app.owl").apply { writeText("""app "A" { meta { owl: 8 }; Text { text: "A" } }""") }
        assertNull(EtaWorkshopInstalled.from(spec(app)) { true })
        for (unsupported in listOf(
            """widget "External" { Text { text: "Link"; onTap: url("https://example.com") } }""",
            """widget "Secret" { meta { owl: 12 }; state token = null secret; Text { text: "Private" } }""",
            source + " ".repeat(ETA_WORKSHOP_SOURCE_LIMIT),
        )) {
            target.writeText(unsupported)
            val selected = selection()
            assertThrows(IllegalArgumentException::class.java) { files.importInstalled(selected) }
        }
        assertTrue(files.projects().isEmpty())
        target.writeText(source)
        val imported = files.importInstalled(selection())
        val unsafe = files.save(imported.revised(files.check(imported, source.replace("points", "other"))))
        assertThrows(IllegalArgumentException::class.java) { files.publish(unsafe, files.check(unsafe).sha) }
        assertEquals(source, target.readText())
    }

    @Test fun invalidTargetsAndLegacyFieldsCannotRedirectWrites() {
        val draft = files.fresh(EtaWorkshopKind.Widget).copy(source = source.trim())
        for (name in listOf("../score.owl", "dir/score.owl", "x\\score.owl", ".hidden.owl", "drawer.owl",
            "strip.owl", "keybar.owl", "score.OWL", "ab\u202Ecd.owl", "ab\ncd.owl")) {
            assertThrows(IllegalArgumentException::class.java) { EtaWorkshopOrigin(name, source) }
        }
        val origin = EtaWorkshopOrigin(target.name, source)
        assertThrows(IllegalArgumentException::class.java) { draft.copy(installed = origin) }
        assertThrows(IllegalArgumentException::class.java) {
            draft.copy(installed = origin, publishedSha = selection().sha, kind = EtaWorkshopKind.Program)
        }
        val metadata = File(privateDir, "${draft.id}.json")
        metadata.writeText(Versioned.write(2, draft.encode().put("installed", "invalid")))
        assertNull(files.open(draft.id))
        metadata.writeText(Versioned.write(1, draft.encode().put("installed", origin.encode())))
        assertEquals(draft, files.open(draft.id))
        val restored = files.open(draft.id)!!
        assertNotEquals(target.name, restored.fileName)
        files.publish(restored, files.check(restored).sha)
        assertEquals(source, target.readText())
    }
}
