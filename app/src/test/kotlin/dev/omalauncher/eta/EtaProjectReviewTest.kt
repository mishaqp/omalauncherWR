package dev.omalauncher.eta

import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaProjectReviewTest {
    @get:Rule val folder = TemporaryFolder()
    private val guest get() = File(folder.root, "guest").apply { mkdirs() }
    private val widgetDir get() = File(folder.root, "owl").apply { mkdirs() }
    private val workspace = "${EtaWorkspace.HOME}/app"
    private val path = "$workspace/main.kt"
    private val target get() = File(guest, "app/main.kt").apply { parentFile!!.mkdirs() }
    private var active: String? = workspace
    private val data = mutableMapOf<String, ByteArray>()
    private var beforeWrite: () -> Unit = {}
    private val vault = object : EtaPrivateFiles {
        override fun read(name: String, maxBytes: Int) = data[name]
        override fun write(name: String, bytes: ByteArray) {
            beforeWrite()
            data[name] = bytes
        }
        override fun delete(name: String) { data.remove(name) }
        override fun names() = data.keys.toList()
        override fun <T> locked(action: () -> T) = synchronized(this, action)
    }
    private val storage = EtaRecoveryStorage({ candidate ->
        File(guest, candidate.removePrefix(EtaWorkspace.HOME).trimStart('/'))
    })
    private val history get() = EtaFileUndo(vault, widgetDir, project = { active?.let { EtaProjectFiles(it, storage) } })

    private fun change(after: String, request: String = "r", written: String = after, write: Boolean = true) {
        val log = history
        val baseline = log.capture()
        val file = EtaRecoveryFile(path, etaRecoverySha256(after.toByteArray()))
        val step = EtaRecoveryStep("step", "arch_write_file", EtaToolStatus.Running, listOf(file))
        val base = if (target.exists()) etaRecoverySha256(target.readBytes()) else null
        log.record("chat", request, baseline, step, base)
        if (write) target.writeText(written)
        log.record("chat", request, baseline, step.copy(status = EtaToolStatus.Done))
    }

    @Test fun coalescesVerifiedWritesAndRestoresWithoutChangingMode() {
        target.writeText("one")
        val mode = Files.getPosixFilePermissions(target.toPath())
        change("two")
        change("three")
        val entry = history.entries("chat").single()
        assertEquals(path, entry.name)
        assertEquals("one", entry.before)
        assertEquals("three", entry.after)
        assertTrue(history.restore("chat", entry))
        assertEquals("one", target.readText())
        assertEquals(mode, Files.getPosixFilePermissions(target.toPath()))
        assertFalse(history.restore("chat", entry))
        assertTrue(history.restore("chat", history.entries("chat").single()))
        assertEquals("three", target.readText())
    }

    @Test fun retainsOldProjectWhenChangingFolderAndNeverAppliesAnotherChatsChanges() {
        target.writeText("v1")
        change("v2")
        val entry = history.entries("chat").single()
        assertTrue(history.entries("other").isEmpty())
        assertFalse(history.restore("other", entry))
        active = "${EtaWorkspace.HOME}/other"
        assertTrue(history.entries("chat").isEmpty())
        assertFalse(history.restore("chat", entry))
        active = null
        assertTrue(history.entries("chat").isEmpty())
        active = workspace
        assertTrue(history.restore("chat", entry))
        history.clear("chat")
        assertTrue(history.entries("chat").isEmpty())
    }

    @Test fun refusesUnverifiedUpdatesAndEditsDuringRollback() {
        target.writeText("v1")
        change("expected", written = "different")
        assertTrue(history.entries("chat").isEmpty())
        change("v2")
        val entry = history.entries("chat").single()
        beforeWrite = { target.writeText("other") }
        assertFalse(history.restore("chat", entry))
        assertEquals("other", target.readText())
        assertEquals(EtaHistoryMismatch.Modified, history.entries("chat").single().mismatch)
    }

    @Test fun skipsLinksSecretsAndFilesWithoutVerifiedBaseline() {
        val outside = folder.newFile("outside").apply { writeText("outside") }
        Files.createSymbolicLink(target.toPath(), outside.toPath())
        change("outside", write = false)
        assertTrue(history.entries("chat").isEmpty())
        Files.delete(target.toPath())
        target.writeText("x".repeat(80_000))
        change("v2")
        assertTrue(history.entries("chat").isEmpty())
        for (candidate in listOf(".env", ".ssh/key", "../b", "id_rsa", "key.pem", "project.keystore")) {
            assertFalse(etaReviewablePath("$workspace/$candidate"))
        }
        assertTrue(etaReviewablePath(path))
    }

    @Test fun newFileCanBeRemovedAndRecreatedUnlessAnotherWriterAppears() {
        target.parentFile!!.mkdirs()
        change("created")
        assertTrue(history.restore("chat", history.entries("chat").single()))
        assertFalse(target.exists())
        val entry = history.entries("chat").single()
        assertTrue(history.restore("chat", entry))
        assertEquals("created", target.readText())
        assertTrue(history.restore("chat", history.entries("chat").single()))
        val stale = history.entries("chat").single()
        target.writeText("external")
        assertFalse(history.restore("chat", stale))
        assertEquals("external", target.readText())
    }

    @Test fun widgetCheckSeparatesActualSaveFromCompilerReceiptAndRejectsStalePreview() {
        val widget = File(widgetDir, "clock.owl")
        val source = """widget "Clock" { Text { text: "Hello" } }"""
        val sha = etaRecoverySha256(source.toByteArray())
        val proof = EtaRecoveryFile("${EtaWorkspace.WIDGETS}/${widget.name}", sha)
        val step = EtaRecoveryStep("step", "owl_write", EtaToolStatus.Done, listOf(proof))
        val row = EtaRecoveryCheck(step, listOf(EtaRecoveryFileCheck(proof, EtaRecoveryFileState.Unverified)))
        fun result() = etaProjectResults(listOf(row), emptyList(), "r", widgetDir).single()
        assertEquals(EtaRecoveryFileState.Missing, result().check.state)
        widget.writeText(source)
        assertEquals(EtaRecoveryFileState.Matches, result().check.state)
        assertFalse(result().compiled)
        val receipt = File(File(widgetDir, ".check").apply { mkdir() }, "${widget.name}.txt")
        receipt.writeText("sha256 ${"0".repeat(64)}\nresult ok\n")
        assertFalse(result().compiled)
        receipt.writeText("sha256 $sha\nresult error\n")
        assertEquals("error", result().observation?.launcher)
        assertFalse(result().compiled)
        receipt.writeText("sha256 $sha\nresult ok\n")
        assertTrue(result().compiled)
        widget.appendText(" ")
        assertFalse(result().compiled)
        assertEquals(EtaRecoveryFileState.Different, result().check.state)
    }

    @Test fun reviewUsesOnlyTheCurrentRequestAndNeverMasksANewerExpectedSha() {
        val widget = File(widgetDir, "sample.owl")
        val log = history
        val baseline = log.capture()
        widget.writeText("""widget "Sample" { Text { text: "Hi" } }""")
        log.recordWidget("chat", "origin", baseline, widget.name, null)
        val edits = log.entries("chat")
        assertEquals(1, edits.size)
        assertTrue(etaProjectResults(emptyList(), edits, "later", widgetDir).isEmpty())
        assertEquals(EtaRecoveryFileState.Matches, etaProjectResults(emptyList(), edits, "origin", widgetDir).single().check.state)
        val expected = EtaRecoveryFile("${EtaWorkspace.WIDGETS}/${widget.name}", "0".repeat(64))
        val step = EtaRecoveryStep("step", "owl_write", EtaToolStatus.Done, listOf(expected))
        val row = EtaRecoveryCheck(step, listOf(EtaRecoveryFileCheck(expected, EtaRecoveryFileState.Matches)))
        assertEquals(EtaRecoveryFileState.Different, etaProjectResults(listOf(row), edits, "origin", widgetDir).single().check.state)
    }

    @Test fun refusesSymlinkSubstitutionEvenIfOutsideContentMatches() {
        target.writeText("before")
        change("after")
        val entry = history.entries("chat").single()
        val outside = folder.newFolder("other").toPath()
        val external = Files.writeString(outside.resolve("main.kt"), "after")
        Files.move(target.parentFile!!.toPath(), guest.toPath().resolve("renamed"))
        Files.createSymbolicLink(guest.toPath().resolve("app"), outside)
        assertFalse(history.restore("chat", entry))
        assertEquals("after", Files.readString(external))
    }

    @Test fun failedFlushCleansOnlyThePartialWriteItOwns() {
        target.parentFile!!.mkdirs()
        val failure = EtaProjectFiles(workspace, storage) { throw java.io.IOException("No space") }
        assertFalse(failure.replace(path, null, "partial"))
        assertFalse(target.exists())
        target.writeText("one")
        assertFalse(failure.replace(path, "one", "two"))
        assertEquals("one", target.readText())
        assertEquals(listOf(target.name), target.parentFile!!.list()!!.toList())
        assertTrue(target.delete())
        val changed = EtaProjectFiles(workspace, storage) {
            target.writeText("updated")
            throw java.io.IOException("No space")
        }
        assertFalse(changed.replace(path, null, "partial"))
        assertEquals("updated", target.readText())
    }

    @Test fun placementRequiresTheSameCompiledRevisionAndAnActualPageItem() {
        val file = File(widgetDir, "power.owl")
        val program = etaCompileWorkspaceOwl(ETA_BATTERY)
        val spec = WidgetSpec(file, "Battery", 3, 0, program, stamp = 123)
        val check = EtaRecoveryFileCheck(EtaRecoveryFile(file.name), EtaRecoveryFileState.Matches)
        val result = EtaProjectResult(check, file.name, EtaOwlObservation(stamp = 123, launcher = "loaded"))
        val pages = listOf(1, 2, 3)
        val specs = listOf(spec)
        assertEquals(emptyList<Int>(), result.pages(specs, pages) { emptyList() })
        assertEquals(listOf(3), result.pages(specs, pages) { if (it == spec.page) listOf(WidgetItem(spec)) else emptyList() })
        val stale = result.copy(observation = EtaOwlObservation(stamp = 124, launcher = "loaded"))
        assertNull(stale.pages(specs, pages) { listOf(WidgetItem(spec)) })
        val app = Shortcut("app", 2, "App", owl = file.name)
        assertEquals(listOf(2), result.pages(specs, pages) { if (it == 2) listOf(Folder("folder", 2, listOf(app))) else emptyList() })
    }

    @Test fun waitingForConfirmationCannotTurnAnExistingFileIntoAnUndoDelete() {
        target.parentFile!!.mkdirs()
        val previous = etaRecoverySha256("original".toByteArray())
        val args = JSONObject().put("path", path).put("text", "updated").put("base_sha256", previous)
        val expected = requireNotNull(etaExpectedWrite(args))
        assertEquals(previous, expected.baseSha256)
        val owl = requireNotNull(etaExpectedOwlWrite(args.put("file", "test.owl").put("source", "updated")))
        assertEquals(previous, owl.baseSha256)
        for ((tool, write) in listOf("arch_write_file" to expected, "owl_write" to owl)) {
            val root = if (tool == "owl_write") EtaWorkspace.HOME else workspace
            val file = requireNotNull(write.recoveryFile(root))
            val log = history
            val baseline = log.capture()
            val step = EtaRecoveryStep("step", tool, EtaToolStatus.Running, listOf(file))
            log.record("chat", "request", baseline, step, write.baseSha256)
            val actual = if (tool == "owl_write") File(widgetDir, "test.owl") else target
            actual.writeText("original")
            actual.writeText("updated")
            log.record("chat", "request", baseline, step.copy(status = EtaToolStatus.Done))
            assertTrue(history.entries("chat").isEmpty())
        }
    }

    @Test fun liveReviewAllowsSafeFacesWithoutWideningWorkspaceWrites() {
        val face = """face "Test" { meta { owl: 30 } Text { text: "Hello" } }"""
        assertTrue(etaCompileProjectPreview(face).isFace)
        assertThrows(IllegalArgumentException::class.java) { etaCompileWorkspaceOwl(face) }
        assertThrows(IllegalArgumentException::class.java) {
            etaCompileProjectPreview("""face "Test" { meta { owl: 30 } Image { src: "/root/file.png" } }""")
        }
        assertThrows(IllegalArgumentException::class.java) {
            etaCompileProjectPreview("""face "Test" { meta { owl: 30 } source x = cmd("true") every 10m optional
                Text { text: "Hello" }
            }""")
        }
    }
}
