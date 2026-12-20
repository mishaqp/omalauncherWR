package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.PersistedValues
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaWorkshopCore73Test {
    @get:Rule val folder = TemporaryFolder()

    private val widget = """widget "Score" { size: 3x2; minSize: 2x1; state points = 0 persist; Button { text: points; onTap: points = points + 1 } }"""

    private fun app(state: String, title: String = "Score") =
        """app "$title" { meta { owl: 8 }; $state; Text { text: "Ready" } }"""

    @Test fun widgetUsesNativeSizesAndTheLocalVisualPolicy() {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val project = files.fresh(EtaWorkshopKind.Widget)
        val checked = files.check(project, widget)
        assertEquals(OwlKind.Widget, checked.program.kind)
        assertEquals(3 to 2, checked.program.size)
        assertEquals(2 to 1, checked.program.minSize)
        assertThrows(IllegalArgumentException::class.java) { etaCheckWorkshopSource(widget) }
        for (invalid in listOf(
            app("state points = 0 persist"),
            widget.replace("2x1", "4x3"),
            widget.replace("state points", "source external = cmd(\"uname\"); state points"),
            widget.replace("points = points + 1", "url(\"https://example.com\")"),
            widget.replace("state points", "source alerts = android.notifications; state points"),
        )) {
            assertThrows(IllegalArgumentException::class.java) { files.check(project, invalid) }
        }
        val eof = assertThrows(IllegalArgumentException::class.java) { files.check(project, widget.dropLast(1)) }
        assertTrue(eof.message.orEmpty().startsWith("1:"))
    }

    @Test fun widgetGuideUsesTheBundledTileReferenceAndSkipsDrawerAppRules() {
        val docs = EtaWorkshopDocs { path -> File("src/main/assets", path).readText() }
        val context = docs.context(EtaWorkshopKind.Widget, "battery", "")
        assertTrue("minSize:" in context)
        assertTrue("nodes.md ---" in context)
        assertFalse("apps.md ---" in context)
    }

    @Test fun widgetInstallsOnlyReviewedAssetsAndRollsBackOnPlacementFailure() {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val resource = EtaWorkshopImage.imported("sprite.png", byteArrayOf(1, 2, 3))
        val draft = files.fresh(EtaWorkshopKind.Widget)
        files.writeImage(draft.id, resource)
        val code = """widget "Image" { size: 2x2; Image { src: ${resource.ref.symbol} } }"""
        val saved = files.save(draft.copy(assets = listOf(resource.ref), source = code))
        assertEquals(saved, EtaWorkshopProject.decode(saved.id, saved.encode()))
        val checked = files.check(saved)
        val installed = files.publishReversible(saved, checked.sha)
        val target = File(menu, saved.fileName)
        assertEquals(target.lastModified(), installed.stamp)
        assertArrayEquals(resource.bytes, Compiler.compile(target.readText()).asset(resource.ref.symbol))
        installed.requireCurrent()
        installed.rollback()
        assertFalse(target.exists())
        assertEquals(saved, files.open(saved.id))
    }

    @Test fun unsafeUpdateIsRejectedEvenWhenDraftHistoryHasBeenReplaced() {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val original = app("state points = 0 persist")
        val draft = files.save(files.fresh(EtaWorkshopKind.Game).copy(source = original))
        val installed = files.publish(draft, files.check(draft).sha)
        val target = File(menu, draft.fileName)
        for (replacement in listOf("state score = 0 persist", "state points = 0", "state points = \"\" persist",
            "let points = history(1, 10) persist")) {
            val revised = files.save(installed.copy(source = app(replacement)))
            val preview = files.check(revised)
            val failure = assertThrows(IllegalArgumentException::class.java) {
                files.publish(revised, preview.sha) { fail("Commit point reached") }
            }
            assertTrue(failure.message.orEmpty().contains("points"))
            assertEquals(original, target.readText())
            assertEquals(revised, files.open(draft.id))
        }
        val values = PersistedValues.encode(Compiler.compile(original), listOf(Num(82.0)), 1L)
        val next = files.save(installed.copy(source = app("state extra = false persist; state points = 10 persist")))
        val update = files.publishReversible(next, files.check(next).sha)
        val active = Compiler.compile(target.readText())
        val persisted = PersistedValues.decode(active, values, 2.0)
        assertEquals(Num(82.0), persisted[active.globals.indexOfFirst { it.name == "points" }])
        update.rollback()
        assertEquals(original, target.readText())
        assertEquals(next, files.open(draft.id))
    }

    @Test fun changingHistoryKindOrShorteningRetentionCannotDiscardSamples() {
        val history = Compiler.compile(app("let samples = history(1, 10) persist"))
        for (replacement in listOf("state samples = [] persist", "let samples = history(1, 5) persist", "let samples = history(true, 10) persist")) {
            assertThrows(IllegalArgumentException::class.java) { etaCheckWorkshopPersist(history, Compiler.compile(app(replacement))) }
        }
        etaCheckWorkshopPersist(history, Compiler.compile(app("let samples = history(1, 12) persist")))
    }

    @Test fun rollbackAndCommitCheckForConcurrentChanges() {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val saved = files.save(files.fresh(EtaWorkshopKind.Widget).copy(source = widget))
        val installed = files.publishReversible(saved, files.check(saved).sha)
        val target = File(menu, saved.fileName)
        val draft = files.save(installed.project.copy(source = widget.replace("Score", "Other")))
        assertThrows(IllegalStateException::class.java) { installed.rollback() }
        assertEquals(widget, target.readText())
        assertThrows(IllegalStateException::class.java) {
            files.publish(draft, files.check(draft).sha) { target.writeText("external edit") }
        }
        assertEquals("external edit", target.readText())
        assertEquals(listOf(saved.fileName), menu.list()!!.toList())
        assertEquals(draft, files.open(saved.id))
    }

    @Test fun latePlacementFailureCannotRemoveAnExternalEditOrFollowItsSymlink() {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        val saved = files.save(files.fresh(EtaWorkshopKind.Widget).copy(source = widget))
        val checked = files.check(saved)
        val installed = files.publishReversible(saved, checked.sha)
        val target = File(menu, saved.fileName)
        target.writeText("external edit")
        assertThrows(IllegalStateException::class.java) { installed.rollback() }
        assertEquals("external edit", target.readText())
        val other = folder.newFile().apply { writeText(widget) }
        Files.delete(target.toPath())
        Files.createSymbolicLink(target.toPath(), other.toPath())
        assertThrows(IllegalStateException::class.java) { files.checkUpdate(installed.project, checked) }
        assertThrows(IllegalStateException::class.java) { installed.rollback() }
        assertTrue(Files.isSymbolicLink(target.toPath()))
        assertEquals(widget, other.readText())
        assertEquals(installed.project, files.open(saved.id))
    }

    @Test fun aMissingResourceLeavesBothDraftAndHistoryIntact() {
        val files = EtaWorkshopFiles(folder.newFolder(), folder.newFolder())
        val image = EtaWorkshopImage.imported("lost.png", byteArrayOf(1, 2, 3)).ref
        val missing = """widget "Lost" { size: 2x2; Image { src: ${image.symbol} } }"""
        val draft = files.save(files.fresh(EtaWorkshopKind.Widget).copy(source = widget, assets = listOf(image),
            revisions = listOf(EtaWorkshopRevision(missing, "Lost"))))
        assertThrows(IllegalArgumentException::class.java) { files.restoreRevision(draft, 0) }
        assertEquals(draft, files.open(draft.id))
    }

    @Test fun anyRetainedVersionCanBeRestoredWithoutLosingTheCurrentDraftOrReinstalling() {
        val menu = folder.newFolder()
        val files = EtaWorkshopFiles(folder.newFolder(), menu)
        var draft = files.fresh(EtaWorkshopKind.Program)
        repeat(30) { n -> draft = draft.revised(files.check(draft, app("state points = 0 persist", "Score $n"))) }
        files.save(draft)
        val installed = files.publish(draft, files.check(draft).sha)
        val stored = files.open(installed.id)!!
        assertEquals(24, stored.revisions.size)
        assertEquals("Score 5", stored.revisions.first().title)
        val restored = files.restoreRevision(stored, 2)
        assertEquals("Score 7", restored.title)
        assertEquals("Score 29", restored.revisions.last().title)
        assertEquals(installed.publishedSha, restored.publishedSha)
        assertEquals(installed.source, File(menu, restored.fileName).readText())
        assertEquals(restored, files.open(stored.id))
        assertThrows(IllegalArgumentException::class.java) { files.restoreRevision(stored, 1) }
        assertEquals(stored.source, files.restorePrevious(restored).source)
    }
}
