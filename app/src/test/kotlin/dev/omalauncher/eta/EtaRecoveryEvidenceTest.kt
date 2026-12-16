package dev.omalauncher.eta

import dev.omalauncher.linux.GuestFs
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaRecoveryEvidenceTest {
    @get:Rule val temporary = TemporaryFolder()
    private val workspace = "/root/work"
    private val expected = "recorded content".toByteArray()
    private val digest = etaRecoverySha256(expected)

    @Test fun canonicalGuestPathsStayInsideTheSelectedNonRootWorkspace() {
        assertEquals("/root/work/sub/report.md", etaRecoveryGuestPath("./sub//report.md", "/root//work/./"))
        assertEquals("/root/work/文件.txt", etaRecoveryGuestPath("/root/work/文件.txt", workspace))
        assertEquals("/root/work/name with spaces.txt", etaRecoveryGuestPath("name with spaces.txt", workspace))
        for (invalid in listOf("", " ", ".", "../work/readme", "dir/../readme", "dir/", "dir/.", "/etc/passwd",
            "/root/workspace/readme", workspace, "bad\u0000name", "bad\nname", "bad\u202ename", "bad\u2028name",
            "bad\\name", "bad\uD800name", "é".repeat(513))) {
            assertNull(invalid, etaRecoveryGuestPath(invalid, workspace))
        }
        assertNull(etaRecoveryGuestPath("/etc/config", "/"))
        assertNull(etaRecoveryGuestPath("/root/work/readme", "root/work"))
        assertNull(etaRecoveryGuestPath("/root/work/readme", "/root/files/../work"))
    }

    @Test fun verifiesCurrentFileBytesIndependentlyOfHistoricalStatus() {
        val root = temporary.newFolder("project")
        File(root, "matches").writeBytes(expected)
        File(root, "different").writeText("changed after tool finished")
        File(root, "unknown").writeBytes(expected)
        val resolver = EtaRecoveryStorage(resolver(root))
        val steps = listOf(
            step("a:1", EtaToolStatus.Stopped, "matches"),
            step("a:2", EtaToolStatus.Done, "different"),
            step("a:3", EtaToolStatus.Done, "missing/child"),
            step("a:4", EtaToolStatus.Failed, "unknown", sha = null),
            EtaRecoveryStep("a:5", "arch_run", EtaToolStatus.Done),
            step("a:6", EtaToolStatus.PackageMayContinue, "matches"),
        )
        val rows = etaVerifyRecovery(steps, workspace, resolver)
        assertEquals(steps, rows.map(EtaRecoveryCheck::step))
        assertEquals(listOf(EtaRecoveryFileState.Matches, EtaRecoveryFileState.Different, EtaRecoveryFileState.Missing,
            EtaRecoveryFileState.Present, null, EtaRecoveryFileState.Matches), rows.map { it.files.singleOrNull()?.state })
        assertEquals(digest, etaReadRecoveryDigest("$workspace/matches", workspace, resolver))
        assertNull(etaReadRecoveryDigest("$workspace/missing/child", workspace, resolver))
        assertEquals(EtaRecoveryFileState.Unverified, verify(steps[0], workspace, resolve = { null }))
        val attempted = mutableListOf<String>()
        assertEquals(EtaRecoveryFileState.Unverified, verify(steps[0], null) { attempted += it; root })
        assertTrue(attempted.isEmpty())
    }

    @Test fun anUnfinishedLaterEditKeepsAnEarlierMatchingSnapshotFromConfirmingTheFile() {
        val root = temporary.newFolder("repeated")
        val changed = File(root, "repeat.txt").apply { writeBytes(expected) }
        val steps = listOf(
            step("a:1", EtaToolStatus.Done, "repeat.txt"),
            step("a:2", EtaToolStatus.Running, "repeat.txt", sha = null),
            step("a:3", EtaToolStatus.Stopped, "not-created.txt", sha = null),
        )
        val checks = etaVerifyRecovery(steps, workspace, EtaRecoveryStorage(resolver(root)))
        assertEquals(EtaRecoveryFileState.Matches, checks.first().files.single().state)
        assertEquals(listOf("not-created.txt" to EtaRecoveryFileState.Missing, "repeat.txt" to EtaRecoveryFileState.Present),
            etaRecoveryLatestFiles(checks).map { it.file.path.substringAfterLast('/') to it.state })

        val report = JSONObject(etaRecoveryReport(checks))
        val files = report.getJSONArray("latest_file_checks")
        assertEquals(2, files.length())
        assertEquals("Present", files.getJSONObject(1).getString("current_check"))
        assertEquals(3, report.getJSONArray("recent_tool_statuses").length())
        assertFalse(report.toString().contains(digest))
        assertTrue(expected.contentEquals(changed.readBytes()))

        changed.delete()
        val refreshed = etaVerifyRecovery(steps, workspace, EtaRecoveryStorage(resolver(root)))
        assertTrue(etaRecoveryLatestFiles(refreshed).all { it.state == EtaRecoveryFileState.Missing })
    }

    @Test fun theRecoveryPromptStaysBoundedAndDisclosesOmittedFiles() {
        val longPaths = (1..18).map { index ->
            val name = "a".repeat(900) + index
            EtaRecoveryCheck(step("b:$index", EtaToolStatus.Done, name),
                listOf(EtaRecoveryFileCheck(EtaRecoveryFile("$workspace/$name"), EtaRecoveryFileState.Missing)))
        }
        val text = etaRecoveryReport(longPaths)
        assertTrue(text.length <= 6_000)
        val report = JSONObject(text)
        val included = report.getJSONArray("latest_file_checks").length()
        assertTrue(included in 1 until longPaths.size)
        assertEquals(longPaths.size - included, report.getInt("omitted_file_checks"))
        val statuses = report.getJSONArray("recent_tool_statuses")
        assertEquals(16, statuses.length())
        assertEquals("Done", statuses.getJSONObject(0).getString("recorded_status"))
    }

    @Test fun doesNotFollowSymlinksProbeUnmappedFilesOrReadLargeFiles() {
        val root = temporary.newFolder("project")
        val outside = temporary.newFolder("outside")
        val unrelatedFile = File(outside, "same").apply { writeBytes(expected) }
        Files.createSymbolicLink(File(root, "link").toPath(), unrelatedFile.toPath())
        Files.createSymbolicLink(File(root, "dangling").toPath(), File(outside, "missing").toPath())
        Files.createSymbolicLink(File(root, "subfolder").toPath(), outside.toPath())
        File(root, "folder").mkdir()
        RandomAccessFile(File(root, "large"), "rw").use { it.setLength(1024 * 1024L + 1) }
        val resolver = resolver(root)
        for (path in listOf("link", "dangling", "folder", "subfolder/same", "large")) {
            assertEquals(path, EtaRecoveryFileState.Unverified, verify(step("a:1", EtaToolStatus.Done, path), workspace, resolver))
            assertNull(path, etaReadRecoveryDigest("$workspace/$path", workspace, EtaRecoveryStorage(resolver)))
        }
        assertEquals(EtaRecoveryFileState.Unverified, verify(step("a:1", EtaToolStatus.Done, "link"), workspace) {
            if (it == workspace) root else unrelatedFile
        })
        val largeFileEdits = listOf(step("b:1", EtaToolStatus.Done, "large"), step("b:2", EtaToolStatus.Running, "large", sha = null))
        assertEquals(listOf(EtaRecoveryFileState.Unverified, EtaRecoveryFileState.Present),
            etaVerifyRecovery(largeFileEdits, workspace, EtaRecoveryStorage(resolver)).map { it.files.single().state })
        val foreign = EtaRecoveryStep("a:2", "arch_write_file", EtaToolStatus.Done,
            listOf(EtaRecoveryFile("/root/other/same", digest)))
        val attempted = mutableListOf<String>()
        assertEquals(EtaRecoveryFileState.Unverified, verify(foreign, workspace) { attempted += it; root })
        assertTrue(attempted.isEmpty())
    }

    @Test fun verifiesLauncherFilesBoundOutsideTheGuestHomeWithoutFollowingLinks() {
        val guest = temporary.newFolder("guest")
        val widgets = temporary.newFolder("widgets")
        val mount = "/root/.config/omalauncher/widgets"
        fun mapped(path: String) = if (path == mount || path.startsWith("$mount/"))
            File(widgets, path.removePrefix(mount).trimStart('/'))
        else File(guest, path.trimStart('/'))
        val fs = GuestFs(::mapped) { real -> real.startsWith(guest) || real.startsWith(widgets) }
        val storage = EtaRecoveryStorage(fs, ::mapped)
        val file = "$mount/screen.owl"
        mapped(file).writeBytes(expected)
        val link = "$mount/link"
        Files.createSymbolicLink(mapped(link).toPath(), mapped(file).toPath())
        val steps = listOf(EtaRecoveryStep("c:1", "fileChange", EtaToolStatus.Done,
            listOf(EtaRecoveryFile(file, digest), EtaRecoveryFile("$mount/missing"), EtaRecoveryFile(link))))
        for (project in listOf("/root", "/root/.config/omalauncher", mount)) {
            val checks = etaVerifyRecovery(steps, project, storage).single().files
            assertEquals(listOf(EtaRecoveryFileState.Matches, EtaRecoveryFileState.Missing, EtaRecoveryFileState.Unverified),
                checks.map { it.state })
            assertEquals(digest, etaReadRecoveryDigest(file, project, storage))
        }
        assertNull(etaReadRecoveryDigest(file, "/root/other-project", storage))
        mapped("/root").mkdirs()
        Files.createSymbolicLink(mapped("/root/.config").toPath(), File("/elsewhere").toPath())
        assertNull(etaReadRecoveryDigest(file, "/root", storage))
    }

    @Test fun journalPersistsTheBoundedTypedTailWithNoFreeformDetail() {
        val files = MemoryFiles()
        val journal = EtaRecoveryJournal(files)
        val steps = (1..(ETA_RECOVERY_STEP_LIMIT + 8)).map { id -> step("attempt-1:$id", EtaToolStatus.Running, "test.txt") }
        val report = step("attempt-2:1", EtaToolStatus.Done, "test.txt").copy(files = listOf(
            EtaRecoveryFile("$workspace/../secrets.txt", digest),
            EtaRecoveryFile("$workspace/safe", "not a digest"),
            EtaRecoveryFile("$workspace/confirmed", digest),
        ))
        journal.save("conversation-a", steps + report + EtaRecoveryStep("attempt-2:2", "cat hidden-value", EtaToolStatus.Done))
        val reloaded = EtaRecoveryJournal(files).load("conversation-a")
        assertEquals(ETA_RECOVERY_STEP_LIMIT - 1, reloaded.size)
        assertEquals(report.copy(incomplete = true, files = listOf(EtaRecoveryFile("$workspace/safe"), EtaRecoveryFile("$workspace/confirmed", digest))),
            reloaded.last())
        val saved = files.bytes.getValue(etaRecoveryJournalName("conversation-a")).decodeToString()
        assertEquals(1, JSONObject(saved).getInt("v"))
        assertFalse(saved.contains("hidden-value"))
        assertFalse(saved.contains("recorded content"))
        assertFalse(saved.contains("secrets.txt"))
        assertFalse(saved.contains("not a digest"))
        assertTrue(saved.contains(digest))
        assertEquals(emptyList<EtaRecoveryStep>(), journal.load("conversation-b"))
        journal.save("conversation-b", listOf(steps.first()))
        journal.save("conversation-a", emptyList())
        assertEquals(emptyList<EtaRecoveryStep>(), journal.load("conversation-a"))
        assertEquals(listOf(steps.first()), journal.load("conversation-b"))
    }

    @Test fun journalRejectsAnotherScopesOrMalformedDocument() {
        val files = MemoryFiles()
        val journal = EtaRecoveryJournal(files)
        journal.save("conversation-a", listOf(step("attempt-1:1", EtaToolStatus.Done, "test.txt")))
        val first = etaRecoveryJournalName("conversation-a")
        val second = etaRecoveryJournalName("conversation-b")
        files.bytes[second] = files.bytes.getValue(first)
        assertThrows(IOException::class.java) { journal.load("conversation-b") }
        files.bytes[first] = "{}".toByteArray()
        assertThrows(IOException::class.java) { journal.load("conversation-a") }
    }

    @Test fun eachStableOperationKeepsItsOwnStatusAndTheNewestDuplicateWins() {
        val first = step("attempt-1:1", EtaToolStatus.Failed, "test.txt")
        val second = step("attempt-2:1", EtaToolStatus.Running, "test.txt")
        val updated = second.copy(status = EtaToolStatus.Done)
        assertEquals(listOf(first, updated), boundEtaRecoverySteps(listOf(first, second, updated)))
    }

    private fun step(id: String, status: EtaToolStatus, path: String, sha: String? = digest) =
        EtaRecoveryStep(id, "arch_write_file", status, listOf(EtaRecoveryFile("$workspace/$path", sha)))

    private fun resolver(root: File): (String) -> File? = { path ->
        if (path == workspace) root else if (path.startsWith("$workspace/")) File(root, path.removePrefix("$workspace/")) else null
    }

    private fun verify(step: EtaRecoveryStep, workspace: String?, resolve: (String) -> File?): EtaRecoveryFileState =
        etaVerifyRecovery(listOf(step), workspace, EtaRecoveryStorage(resolve)).single().files.single().state

    private class MemoryFiles : EtaPrivateFiles {
        val bytes = linkedMapOf<String, ByteArray>()
        private val monitor = Any()

        override fun read(name: String, maxBytes: Int): ByteArray? {
            check(Thread.holdsLock(monitor))
            return bytes[name]?.also { if (it.size > maxBytes) throw IOException("Record is too large") }
        }

        override fun write(name: String, bytes: ByteArray) {
            check(Thread.holdsLock(monitor))
            this.bytes[name] = bytes
        }

        override fun delete(name: String) {
            check(Thread.holdsLock(monitor))
            bytes.remove(name)
        }

        override fun names() = bytes.keys.toList()
        override fun <T> locked(action: () -> T): T = synchronized(monitor, action)
    }
}
