package dev.omalauncher.eta

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaFileUndoTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root
    private val vault = Vault()
    private val history get() = EtaFileUndo(vault, dir)
    private val widget get() = File(dir, "Мои часы.owl")
    private val path get() = "${EtaWorkspace.WIDGETS}/${widget.name}"

    private class Vault : EtaPrivateFiles {
        val records = mutableMapOf<String, ByteArray>()
        var beforeWrite: () -> Unit = {}

        override fun read(name: String, maxBytes: Int) = records[name]?.also { check(it.size <= maxBytes) }
        override fun write(name: String, bytes: ByteArray) {
            beforeWrite()
            records[name] = bytes
        }
        override fun delete(name: String) { records.remove(name) }
        override fun names() = records.keys.toList()
        override fun <T> locked(action: () -> T) = synchronized(this, action)
    }

    private fun change(baseline: EtaFileUndoBaseline, text: String, requestId: String = "turn") {
        widget.writeText(text)
        history.recordWidget("chat", requestId, baseline, widget.name, etaRecoverySha256(text.toByteArray()))
    }

    @Test fun toolEvidenceTracksOnlyNamedWidgetsAndUndoIsScopedToTheChat() {
        widget.writeText("a")
        val unrelated = folder.newFile("unrelated.owl").apply { writeText("original") }
        val baseline = history.capture()
        val step = EtaRecoveryStep("id", "fileChange", EtaToolStatus.Running, listOf(EtaRecoveryFile(path)))
        history.record("chat", "turn", baseline, step)
        unrelated.writeText("manual edit")
        widget.writeText("b")
        history.record("chat", "turn", baseline, step.copy(status = EtaToolStatus.Done))
        val row = history.entries("chat").single()
        assertTrue(row.available)
        assertFalse(row.created)
        assertEquals(widget.name, row.name)
        assertFalse(history.restore("other", row))
        assertTrue(history.restore("chat", row))
        assertEquals("a", widget.readText())
        assertFalse(history.restore("chat", row))
        val redo = history.entries("chat").single()
        assertTrue(redo.undone)
        assertTrue(history.restore("chat", redo))
        assertFalse(history.restore("chat", row))
        assertEquals("b", widget.readText())
        assertEquals("manual edit", unrelated.readText())
        history.clear("chat")
        assertTrue(history.entries("chat").isEmpty())
        assertEquals("b", widget.readText())
    }

    @Test fun newWidgetCanBeRemovedAndRecreatedWithoutReplacingAnotherFile() {
        val baseline = history.capture()
        change(baseline, "first")
        change(baseline, "final")
        val row = history.entries("chat").single()
        assertTrue(row.created)
        assertTrue(history.restore("chat", row))
        assertFalse(widget.exists())
        val redo = history.entries("chat").single()
        widget.writeText("user's new file")
        assertFalse(history.restore("chat", redo))
        assertFalse(history.entries("chat").single().available)
        assertEquals("user's new file", widget.readText())
        assertTrue(widget.delete())
        assertTrue(history.restore("chat", redo))
        assertEquals("final", widget.readText())
    }

    @Test fun repeatedWritesCoalesceAndPriorTurnsBecomeAvailableInOrder() {
        widget.writeText("original")
        val baseline = history.capture()
        change(baseline, "intermediate")
        change(baseline, "first change")
        change(history.capture(), "second change", "other")
        val rows = history.entries("chat")
        assertEquals(listOf("other", "turn"), rows.map { it.requestId })
        assertFalse(rows.last().available)
        assertTrue(history.restore("chat", rows.first()))
        assertEquals("first change", widget.readText())
        assertTrue(history.restore("chat", history.entries("chat").last()))
        assertEquals("original", widget.readText())
    }

    @Test fun staleContentOrAStorageFailureCannotOverwriteEdits() {
        widget.writeText("a")
        change(history.capture(), "b")
        val row = history.entries("chat").single()
        vault.beforeWrite = { throw IOException("Storage unavailable") }
        assertThrows(IOException::class.java) { history.restore("chat", row) }
        assertEquals("b", widget.readText())
        vault.beforeWrite = { widget.writeText("c") }
        assertFalse(history.restore("chat", row))
        assertEquals("c", widget.readText())
        assertFalse(history.entries("chat").single().available)
        assertEquals(listOf(widget.name), dir.list().orEmpty().toList())
    }

    @Test fun skipsUnreadableFilesAndSymlinksEvenIfTheBytesMatch() {
        val outside = folder.newFile("outside").apply { writeText("b") }
        Files.createSymbolicLink(widget.toPath(), outside.toPath())
        val baseline = history.capture()
        assertTrue(widget.delete())
        change(baseline, "a")
        assertTrue(history.entries("chat").isEmpty())
        change(history.capture(), "b")
        val row = history.entries("chat").single()
        assertTrue(widget.delete())
        Files.createSymbolicLink(widget.toPath(), outside.toPath())
        assertFalse(history.restore("chat", row))
        assertTrue(Files.isSymbolicLink(widget.toPath()))
        assertEquals("b", outside.readText())
    }

    @Test fun onlySuccessfulMatchingWritesToHomeWidgetsAreRecorded() {
        val baseline = history.capture()
        val args = JSONObject().put("file", widget.name).put("source", "new")
        val expected = requireNotNull(etaExpectedOwlWrite(args))
        assertEquals(path, expected.path)
        val step = EtaRecoveryStep("id", "owl_write", EtaToolStatus.Done, listOf(EtaRecoveryFile(path, expected.sha256)))
        widget.writeText("changed by user")
        history.record("chat", "turn", baseline, step)
        widget.writeText("new")
        history.record("chat", "turn", baseline, step.copy(status = EtaToolStatus.Failed))
        history.record("chat", "turn", baseline, step.copy(name = "owl_read"))
        history.record("chat", "turn", baseline, step.copy(files = listOf(EtaRecoveryFile("/tmp/${widget.name}"))))
        assertTrue(history.entries("chat").isEmpty())
        history.record("chat", "turn", baseline, step)
        assertTrue(history.entries("chat").single().created)
        for (name in listOf("../x.owl", ".stock-strip.owl", "drawer.owl", "strip.owl", "keybar.owl", "a\u202eb.owl", "x.txt")) {
            assertNull(etaExpectedOwlWrite(args.put("file", name)))
        }
        assertNull(etaExpectedOwlWrite(args.put("file", widget.name).put("source", "é".repeat(31 * 1024))))
    }

    @Test fun interveningEditBeforeAWriteIsNeverCapturedAsAnAgentChange() {
        widget.writeText("original")
        val baseline = history.capture()
        widget.writeText("manual")
        val step = EtaRecoveryStep("id", "arch_write_file", EtaToolStatus.Running,
            listOf(EtaRecoveryFile(path, etaRecoverySha256("new".toByteArray()))))
        history.record("chat", "turn", baseline, step)
        widget.writeText("new")
        history.record("chat", "turn", baseline, step.copy(status = EtaToolStatus.Done))
        assertTrue(history.entries("chat").isEmpty())
    }

    @Test fun lateCliStartOnlyAcceptsTheExactVersionObservedAtCompletion() {
        val step = EtaRecoveryStep("id", "fileChange", EtaToolStatus.Running, listOf(EtaRecoveryFile(path)))
        val baseline = history.capture()
        widget.writeText("already published")
        history.record("chat", "turn", baseline, step)
        history.record("chat", "turn", baseline, step.copy(status = EtaToolStatus.Done))
        assertTrue(history.entries("chat").single().created)
        widget.writeText("intervening edit")
        history.record("chat", "second", baseline, step)
        widget.writeText("changed again")
        history.record("chat", "second", baseline, step.copy(status = EtaToolStatus.Done))
        assertEquals("turn", history.entries("chat").single().requestId)
    }

    @Test fun historyBoundsBytesAndRowsAndRejectsRecordsFromAnotherChat() {
        repeat(15) { change(history.capture(), "version $it", "turn-$it") }
        assertEquals(12, history.entries("chat").size)
        repeat(12) { change(history.capture(), "x".repeat(60000) + it, "large-$it") }
        assertTrue(vault.records.values.single().size <= 1024 * 1024)
        assertEquals("large-11", history.entries("chat").first().requestId)
        val baseline = history.capture()
        widget.writeText("a new change")
        history.recordWidget("other", "turn", baseline, widget.name, etaRecoverySha256(widget.readBytes()))
        val (first, second) = vault.names()
        vault.records[first] = vault.records.getValue(second)
        assertThrows(IOException::class.java) { history.entries("chat") }
    }
}
