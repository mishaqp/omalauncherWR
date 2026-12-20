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

    private fun editWidget(name: String, text: String, request: String = "r"): File {
        val widget = File(widgetDir, name)
        val log = history
        val before = log.capture()
        widget.writeText(text)
        log.recordWidget("chat", request, before, name, null)
        return widget
    }

    @Test fun groupedUndoTouchesOnlySelectedFilesAndKeepsRedo() {
        target.writeText("one")
        change("two")
        val created = editWidget("clock.owl", "clock")
        val kept = editWidget("keep.owl", "keep")
        val selected = history.entries("chat").filterNot { it.name == kept.name }
        assertEquals(EtaGroupRestore.Applied, history.restoreGroup("chat", selected))
        assertEquals("one", target.readText())
        assertFalse(created.exists())
        assertEquals("keep", kept.readText())
        assertEquals(EtaGroupRestore.Conflict, history.restoreGroup("chat", selected))
        val redo = history.entries("chat").single { it.name == created.name }
        assertTrue(history.restore("chat", redo))
        assertEquals("clock", created.readText())
    }

    @Test fun preflightRejectsAnEntireSelectionAfterAnOutsideEdit() {
        target.writeText("one")
        change("two")
        val widget = editWidget("clock.owl", "v2")
        val selected = history.entries("chat").sortedByDescending { it.projectFile }
        var records = 0
        beforeWrite = { records++ }
        widget.writeText("manual")
        assertEquals(EtaGroupRestore.Conflict, history.restoreGroup("chat", selected))
        assertEquals(0, records)
        assertEquals("two", target.readText())
        assertEquals("manual", widget.readText())
    }

    @Test fun groupCannotIncludeTwoTasksOrMoveAnOlderVersionOverANewerOne() {
        target.writeText("one")
        change("two")
        editWidget("clock.owl", "v2", "other")
        val edits = history.entries("chat")
        for (invalid in listOf(emptyList(), edits, edits + edits, listOf(edits.first(), edits.first()))) {
            assertEquals(EtaGroupRestore.Conflict, history.restoreGroup("chat", invalid))
        }
        change("three", "later")
        val old = history.entries("chat").single { it.requestId == "r" }
        assertFalse(old.canUndoInGroup)
        assertEquals(EtaGroupRestore.Conflict, history.restoreGroup("chat", listOf(old)))
        assertEquals("three", target.readText())
    }

    @Test fun interveningEditDuringPublicationReversesOnlyTheUncontestedRestores() {
        target.writeText("one")
        change("two")
        val widget = editWidget("clock.owl", "v2")
        val selected = history.entries("chat").sortedByDescending { it.projectFile }
        var writes = 0
        beforeWrite = { if (++writes == 2) widget.writeText("manual") }
        assertEquals(EtaGroupRestore.Conflict, history.restoreGroup("chat", selected))
        assertEquals("two", target.readText())
        assertEquals("manual", widget.readText())
        assertTrue(history.entries("chat").single { it.projectFile }.canUndoInGroup)
    }

    @Test fun aSecondOutsideWriterIsNeverOverwrittenByCompensation() {
        target.writeText("one")
        change("two")
        val widget = editWidget("clock.owl", "v2")
        val selected = history.entries("chat").sortedByDescending { it.projectFile }
        var writes = 0
        beforeWrite = {
            if (++writes == 2) {
                target.writeText("outside")
                widget.writeText("manual")
            }
        }
        assertEquals(EtaGroupRestore.Partial, history.restoreGroup("chat", selected))
        assertEquals("outside", target.readText())
        assertEquals("manual", widget.readText())
    }

    @Test fun projectInputChecksSurviveRestartAndNeverCountAsOutputs() {
        target.writeText("a private body")
        val digest = etaRecoverySha256(target.readBytes())
        val proof = requireNotNull(etaProjectRead(workspace, target.name, digest))
        assertEquals(path, proof.path)
        val journal = EtaRecoveryJournal(vault)
        val step = EtaRecoveryStep("r:1:1", "arch_read_file", EtaToolStatus.Done, inputs = listOf(proof))
        journal.save("chat", listOf(step))
        val recovered = EtaRecoveryJournal(vault).load("chat")
        assertEquals(listOf(step), recovered)
        assertFalse(data.values.single().decodeToString().contains("a private body"))
        val checks = etaVerifyRecovery(recovered, workspace, storage)
        assertTrue(etaRecoveryLatestFiles(checks).isEmpty())
        assertEquals(etaRecoveryReport(checks), etaProjectRecoveryReport(checks, workspace, storage))
        target.writeText("external update")
        val report = etaProjectRecoveryReport(checks, workspace, storage)
        val row = JSONObject(report).getJSONArray("stale_or_unverified_inputs").getJSONObject(0)
        assertEquals("Different", row.getString("status"))
        assertEquals(path, row.getString("path"))
        assertFalse(report.contains(digest))
        assertFalse(report.contains("external update"))
        assertTrue(target.delete())
        assertEquals(EtaRecoveryFileState.Missing, etaChangedProjectInputs(recovered, workspace, storage).single().state)
    }

    @Test fun freshReadsAndVerifiedWritesSupersedeOldInputs() {
        target.writeText("new")
        val current = etaRecoverySha256(target.readBytes())
        val read = EtaRecoveryStep("first", "arch_read_files", EtaToolStatus.Done,
            inputs = listOf(EtaRecoveryFile(path, "1".repeat(64))))
        val second = read.copy(id = "next", inputs = listOf(EtaRecoveryFile(path, current)))
        val write = EtaRecoveryStep("write", "arch_write_file", EtaToolStatus.Done, listOf(EtaRecoveryFile(path, current)))
        fun stale(vararg steps: EtaRecoveryStep) = etaChangedProjectInputs(steps.toList(), workspace, storage)
        assertTrue(stale(read, second).isEmpty())
        assertTrue(stale(read, write).isEmpty())
        assertEquals(1, stale(read, write.copy(status = EtaToolStatus.Failed)).size)
        assertEquals(1, stale(write, read).size)
        for (excluded in listOf(".env", ".ssh/config", "../secrets", "/tmp/file", "auth.json", "server.pem")) {
            assertNull(etaProjectRead(workspace, excluded, current))
        }
        assertNull(etaProjectRead(workspace, "main.kt", "bad"))
        assertTrue(stale(read.copy(name = "arch_run")).isEmpty())
    }

    @Test fun actualSingleBatchAndCachedArchReadsRetainOnlySafeInputs() = kotlinx.coroutines.runBlocking {
        target.writeText("content")
        File(guest, "app/.env").writeText("fixture")
        val arch = EtaArchTools({ true }, { script -> ProcessBuilder("/bin/sh", "-c", script).directory(guest).start() },
            { it.destroyForcibly() })
        val arg = JSONObject().put("path", "app/main.kt")
        val first = arch.execute("arch_read_file", arg)
        val hit = arch.execute("arch_read_file", arg)
        val batch = arch.execute("arch_read_files", JSONObject().put("paths", org.json.JSONArray(listOf("app/main.kt", "app/.env"))))
        val expected = listOf(EtaRecoveryFile(path, etaRecoverySha256(target.readBytes())))
        assertEquals(expected, first.projectReads)
        assertEquals(expected, hit.projectReads)
        assertEquals(expected, batch.projectReads)
    }
}
