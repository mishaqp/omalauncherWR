package dev.omalauncher.eta

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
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

    private fun stableHistory() = EtaFileUndo(vault, dir) { System.currentTimeMillis() + 5_000 }

    @Test fun consecutiveCapturesShareOnlyUnchangedSourcesAndIsolateTurnState() {
        val history = stableHistory()
        widget.writeText("a stable source")
        val sibling = folder.newFile("second.owl").apply { writeText("old") }
        val first = history.capture()
        val original = first[widget.name]
        assertEquals("a stable source", original)
        first.remember(widget.name, "this turn only")
        sibling.writeText("new version")
        val second = history.capture()
        assertSame(original, second[widget.name])
        assertEquals("this turn only", first[widget.name])
        assertEquals("old", first[sibling.name])
        assertEquals("new version", second[sibling.name])
        assertTrue(vault.records.isEmpty())
        history.clear("chat")
        assertNotSame(original, history.capture()[widget.name])
    }

    @Test fun editsAndReplacementsWithTheSameSizeAndMtimeInvalidateTheSnapshot() {
        val history = stableHistory()
        widget.writeText("first")
        val modified = Files.getLastModifiedTime(widget.toPath())
        val first = history.capture()
        assertEquals("first", first[widget.name])
        widget.writeText("other")
        Files.setLastModifiedTime(widget.toPath(), modified)
        assertEquals("other", history.capture()[widget.name])
        val replacement = folder.newFile("new").apply { writeText("third") }
        Files.setLastModifiedTime(replacement.toPath(), modified)
        Files.move(replacement.toPath(), widget.toPath(), REPLACE_EXISTING)
        val third = history.capture()
        assertEquals("third", third[widget.name])
        change(third, "agent")
        assertTrue(history.restore("chat", history.entries("chat").single()))
        assertEquals("third", widget.readText())
    }

    @Test fun droppingTheMemoryCacheLeavesActiveTurnSourcesAndSavedUndoIntact() {
        val history = stableHistory()
        widget.writeText("a stable source")
        val first = history.capture()
        history.dropCache()
        assertNotSame(first[widget.name], history.capture()[widget.name])
        change(first, "agent edit")
        history.dropCache()
        assertTrue(history.restore("chat", history.entries("chat").single()))
        assertEquals("a stable source", widget.readText())
    }

    @Test fun newlyChangedFilesAreReadUntilTheFilesystemTimestampHasSettled() {
        val history = EtaFileUndo(vault, dir) { 0L }
        widget.writeText("very recent change")
        val first = history.capture()
        val second = history.capture()
        assertEquals("very recent change", second[widget.name])
        assertNotSame(first[widget.name], second[widget.name])
    }

    @Test fun deletedWidgetsAndLinksNeverInheritAnEarlierUndoSource() {
        val history = stableHistory()
        widget.writeText("safe")
        assertEquals("safe", history.capture()[widget.name])
        assertTrue(widget.delete())
        val outside = folder.newFile("outside").apply { writeText("private") }
        Files.createSymbolicLink(widget.toPath(), outside.toPath())
        val linked = history.capture()
        assertNull(linked[widget.name])
        assertFalse(linked.canTrack(widget.name))
        assertTrue(widget.delete())
        val deleted = history.capture()
        assertNull(deleted[widget.name])
        assertTrue(deleted.canTrack(widget.name))
        change(deleted, "created")
        assertTrue(history.entries("chat").single().created)
    }

    @Test fun warmAndColdSnapshotsUseTheSameByteAndCountLimits() {
        val history = stableHistory()
        val names = List(18) { "$it.owl" }
        val text = "é".repeat(30 * 1024)
        names.forEach { folder.newFile(it).writeText(text) }
        val first = history.capture()
        val second = history.capture()
        assertEquals(17, names.count(first::canTrack))
        for (name in names) {
            assertEquals(first.canTrack(name), second.canTrack(name))
            assertSame(first[name], second[name])
        }
        val omitted = names.single { !second.canTrack(it) }
        assertTrue(File(dir, names.first(second::canTrack)).delete())
        assertEquals(text, history.capture()[omitted])
        repeat(112) { folder.newFile("extra-$it.owl") }
        assertThrows(IOException::class.java) { history.capture() }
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

    @Test fun repeatedWritesCoalesceAndEarlierChangesRemainBrowsable() {
        widget.writeText("original")
        val baseline = history.capture()
        change(baseline, "intermediate")
        change(baseline, "first change")
        change(history.capture(), "second change", "other")
        val rows = history.entries("chat")
        assertEquals(listOf("other", "turn"), rows.map { it.requestId })
        assertTrue(rows.last().available)
        assertEquals("original", rows.last().before)
        assertEquals("first change", rows.last().after)
        assertTrue(history.restore("chat", rows.first()))
        assertEquals("first change", widget.readText())
        assertTrue(history.restore("chat", history.entries("chat").last()))
        assertEquals("original", widget.readText())
    }

    @Test fun directRollbackAndRedoSurviveReopeningAndRejectStaleSelections() {
        widget.writeText("a")
        change(history.capture(), "b", "one")
        change(history.capture(), "c", "two")
        change(history.capture(), "d", "three")
        val versions = history.entries("chat")
        assertTrue(history.restore("chat", versions.last()))
        assertEquals("a", widget.readText())
        assertFalse(history.restore("chat", versions.first()))
        val redo = history.entries("chat").first().copy(selectAfter = true)
        assertTrue(redo.available)
        assertTrue(history.restore("chat", redo))
        assertEquals("d", widget.readText())
        assertFalse(history.restore("chat", versions.last()))
        val earlier = history.entries("chat").last().copy(selectAfter = true)
        assertTrue(history.restore("chat", earlier))
        assertEquals("b", widget.readText())
        val current = history.entries("chat").last().copy(selectAfter = true)
        assertTrue(current.current)
        assertFalse(history.restore("chat", current))
        assertFalse(history.restore("chat", current.copy(after = "forged")))
    }

    @Test fun switchingToAnOldVersionRequiresOwnershipOfItsCurrentReplacement() {
        widget.writeText("a")
        change(history.capture(), "b", "first")
        change(history.capture(), "c", "second")
        val older = history.entries("chat").last()
        assertFalse(older.ownedBy { it == "first" })
        assertFalse(older.ownedBy { it == "second" })
        assertTrue(older.ownedBy { it == "first" || it == "second" })
        assertFalse(history.restore("chat", older.copy(currentRequestId = "first")))
        assertEquals("c", widget.readText())
    }

    @Test fun preHistoryRowsWithoutCurrentMarkersCanResumeMultipleUndos() {
        widget.writeText("old")
        change(history.capture(), "b", "one")
        change(history.capture(), "c", "two")
        val key = vault.names().single()
        val payload = JSONObject(vault.records.getValue(key).decodeToString())
        val rows = payload.getJSONObject("data").getJSONArray("rows")
        for (i in 0 until rows.length()) {
            rows.getJSONObject(i).also { it.remove("active"); it.put("undone", true) }
        }
        vault.records[key] = payload.toString().toByteArray()
        widget.writeText("old")
        val redo = history.entries("chat").first().copy(selectAfter = true)
        assertTrue(history.restore("chat", redo))
        assertEquals("c", widget.readText())
        assertTrue(history.restore("chat", history.entries("chat").last()))
        assertEquals("old", widget.readText())
    }

    @Test fun manualChangesBlockHistoryEvenWhenTheDiskMatchesAnOldVersion() {
        widget.writeText("old")
        change(history.capture(), "first", "one")
        change(history.capture(), "second", "two")
        val old = history.entries("chat").last()
        widget.writeText("first")
        assertFalse(history.restore("chat", old))
        assertTrue(history.entries("chat").all { it.mismatch == EtaHistoryMismatch.Modified && !it.available })
        widget.writeText("edited outside Owl")
        change(history.capture(), "third", "three")
        val rows = history.entries("chat")
        assertTrue(rows.first().available)
        assertEquals(EtaHistoryMismatch.Disconnected, rows.last().mismatch)
        assertFalse(history.restore("chat", rows.last()))
        assertTrue(history.restore("chat", rows.first()))
        assertEquals("edited outside Owl", widget.readText())
    }

    @Test fun earlierBranchesAndRecreatingAnUndoneWidgetUseOnlyOneFile() {
        val other = folder.newFile("other.owl").apply { writeText("unchanged") }
        change(history.capture(), "first", "one")
        change(history.capture(), "second", "two")
        assertTrue(history.restore("chat", history.entries("chat").first()))
        change(history.capture(), "third", "three")
        val versions = history.entries("chat")
        assertTrue(history.restore("chat", versions.last()))
        assertFalse(widget.exists())
        val branch = history.entries("chat")[1].copy(selectAfter = true)
        assertTrue(history.restore("chat", branch))
        assertEquals("second", widget.readText())
        assertEquals("unchanged", other.readText())
    }

    @Test fun galleryReceivesOnlyVerifiedSourcesOutsideLocksAndFailuresDoNotBlockUndo() {
        val events = mutableListOf<String>()
        val observer = EtaFileUndo(vault, dir, onSavedWidget = { name, source ->
            events += "$name|$source|${Thread.holdsLock(vault)}|${Thread.holdsLock(EtaOwlFiles.publishLock)}"
            throw IOException("Gallery unavailable")
        })
        widget.writeText("original")
        val baseline = observer.capture()
        widget.writeText("change")
        observer.recordWidget("chat", "one", baseline, widget.name, "wrong")
        assertTrue(events.isEmpty())
        observer.recordWidget("chat", "one", baseline, widget.name, etaRecoverySha256(widget.readBytes()))
        assertTrue(observer.restore("chat", observer.entries("chat").single()))
        assertEquals(listOf("${widget.name}|change|false|false", "${widget.name}|original|false|false"), events)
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

    private fun restoredVersion(after: Boolean) {
        widget.writeText("a")
        change(history.capture(), "b", "first")
        change(history.capture(), "c", "second")
        assertTrue(history.restore("chat", history.entries("chat").last().copy(selectAfter = after)))
        assertEquals(if (after) "b" else "a", widget.readText())
    }

    private fun fillOtherWidget(count: Int, bytes: Int = 0) {
        val other = folder.newFile("other.owl").apply { writeText("x".repeat(bytes)) }
        repeat(count) { i ->
            val baseline = history.capture()
            other.writeText("x".repeat(bytes) + i)
            history.recordWidget("chat", "other-$i", baseline, other.name, etaRecoverySha256(other.readBytes()))
        }
    }

    @Test fun rowLimitRebasesTheRestoredVersionOnTheRemainingEdit() {
        restoredVersion(after = true)
        val stale = history.entries("chat").first()
        fillOtherWidget(11)
        val entries = history.entries("chat")
        assertEquals(12, entries.size)
        val retained = entries.single { it.name == widget.name }
        assertEquals("second", retained.requestId)
        assertTrue(retained.undone)
        assertFalse(history.restore("chat", stale))
        assertTrue(history.restore("chat", retained))
        assertEquals("c", widget.readText())
    }

    @Test fun byteBudgetAlsoPreservesTheCurrentVersion() {
        val source = "a".repeat(60_000)
        widget.writeText(source)
        change(history.capture(), source + "b", "first")
        change(history.capture(), source + "c", "second")
        assertTrue(history.restore("chat", history.entries("chat").last().copy(selectAfter = true)))
        fillOtherWidget(7, bytes = 60_000)
        assertTrue(vault.records.values.single().size <= 1024 * 1024)
        val retained = history.entries("chat").single { it.name == widget.name }
        assertTrue(retained.undone)
        assertTrue(history.restore("chat", retained))
        assertEquals(source + "c", widget.readText())
    }

    @Test fun pruningNeverTreatsAUserEditAsTheRestoredVersion() {
        restoredVersion(after = true)
        widget.writeText("c")
        fillOtherWidget(11)
        val retained = history.entries("chat").single { it.name == widget.name }
        assertEquals(EtaHistoryMismatch.Modified, retained.mismatch)
        assertFalse(history.restore("chat", retained))
        assertEquals("c", widget.readText())
    }

    @Test fun rowLimitKeepsAnActiveSnapshotWhenNoOtherRowRepresentsItsSource() {
        restoredVersion(after = false)
        fillOtherWidget(11)
        val retained = history.entries("chat").single { it.name == widget.name }
        assertTrue(retained.undone)
        assertEquals("first", retained.requestId)
        assertTrue(history.restore("chat", retained))
        assertEquals("b", widget.readText())
    }

    @Test fun aCoalescedNoOpPreservesTheRestoredVersion() {
        restoredVersion(after = true)
        val baseline = history.capture()
        change(baseline, "temporary", "third")
        change(baseline, "b", "third")
        val versions = history.entries("chat")
        assertEquals(2, versions.size)
        assertTrue(versions.first().undone)
        assertTrue(history.restore("chat", versions.first()))
        assertEquals("c", widget.readText())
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
