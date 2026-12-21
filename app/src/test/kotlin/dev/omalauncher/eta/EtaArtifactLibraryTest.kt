package dev.omalauncher.eta

import dev.omalauncher.linux.GuestFs
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaArtifactLibraryTest {
    private val chat = "22222222-3333-4444-8555-666666666666"
    private val revision = "33333333-4444-4555-8666-777777777777"
    private val workspace = "/root/project"
    private val sampleImage = EtaAttachment.Image("screen.jpg", byteArrayOf(255.toByte(), 216.toByte(), 255.toByte(), 217.toByte()))

    @Test fun findsExplicitLocalMarkdownLinksOutsideCode() {
        val answer = """
            [report](./build/report.md)
            ![screenshot](<file:///root/project/build/home page.png>)
            [bundle][output]
            [same](./build/report.md)
            [remote](https://example.com/report.md)
            [authority](file://external/root/project/report.md)
            [android](content://files/root/project/report.md)
            [encoded separator](build%2Freport.md)
            [query](build/report.md?foo=bar)
            [fragment](build/report.md#remote)
            `[example](build/inline.txt)`

            ```md
            [example](build/fenced.txt)
            ```

            [output]: sandbox:/root/project/build/release.pdf
        """.trimIndent()

        assertEquals(listOf("./build/report.md", "/root/project/build/home page.png", "/root/project/build/release.pdf"),
            etaArtifactLinkedPaths(answer))
    }

    @Test fun authorizesOnlyVisibleRegularFilesInsideTheChosenWorkspace() = withGuest { root, guest ->
        val file = output(root, "docs/review.md", "review")
        val other = File(root, "root/project-copy/review.md").apply { parentFile?.mkdirs(); writeText("outside workspace") }
        val project = file.parentFile!!.parentFile!!
        Files.createSymbolicLink(File(project, "link.md").toPath(), Path.of("/root/project/docs/review.md"))
        Files.createSymbolicLink(File(project, "escape.md").toPath(), Path.of("/root/project-copy/review.md"))
        Files.createSymbolicLink(File(project, "fake-dir").toPath(), Path.of("/root/project/docs"))
        assertEquals(file, etaArtifactWorkspaceFile(guest, workspace, "./docs/review.md"))
        assertEquals(file, etaArtifactWorkspaceFile(guest, "$workspace/", "~/project/docs/review.md"))
        assertNull(etaArtifactWorkspaceFile(guest, workspace, "link.md"))
        assertNull(etaArtifactWorkspaceFile(guest, workspace, "escape.md"))
        assertNull(etaArtifactWorkspaceFile(guest, workspace, "fake-dir/review.md"))
        assertTrue(other.isFile)
        assertNull(etaArtifactWorkspacePath(workspace, "/root/project-copy/review.md"))
        assertNull(etaArtifactWorkspacePath(workspace, "docs/../review.md"))
        assertNull(etaArtifactWorkspacePath(workspace, "docs//review.md"))
        assertNull(etaArtifactWorkspacePath(workspace, "docs/.env.md"))
        assertNull(etaArtifactWorkspacePath(workspace, "docs/api_key.json"))
        assertNull(etaArtifactWorkspacePath(workspace, "docs/token.txt"))
        assertNull(etaArtifactWorkspacePath(workspace, "docs/app.apk"))
        assertNull(etaArtifactWorkspacePath("/", "root/project/docs/review.md"))
        assertNull(etaArtifactWorkspacePath("/etc", "config.md"))
        assertNull(etaArtifactWorkspacePath("/root/.ssh", "notes.md"))
        assertEquals("${EtaWorkspace.WIDGETS}/card.owl", etaArtifactWorkspacePath(EtaWorkspace.WIDGETS, "card.owl"))
    }

    @Test fun versionsKeepTheirOriginalBytesAndSkipIdenticalContent() = withGuest { root, guest ->
        val file = output(root, "output.md", "version one")
        val vault = MemoryVault()
        val library = EtaArtifactLibrary(vault, ::readFile)
        val report = "# Deliverables\n[Output](output.md)"
        library.collectCompleted(chat, "My chat", revision, workspace, report, listOf(sampleImage), guest)
        file.writeText("version two")
        library.collectCompleted(chat, "My chat", revision, workspace, report, listOf(sampleImage), guest)
        library.collectCompleted(chat, "My chat", revision, workspace, report, listOf(sampleImage), guest)
        assertTrue(file.delete())

        val reopened = EtaArtifactLibrary(vault)
        val entries = reopened.entries()
        assertEquals(4, entries.size)
        val versions = entries.filter { it.kind == EtaArtifactKind.File }
        assertEquals(listOf(2, 1), versions.map(EtaArtifact::version))
        assertEquals(listOf("version two", "version one"), versions.map { reopened.bytes(it)?.decodeToString() })
        assertEquals("My chat", versions.first().chatTitle)
        assertEquals(revision, versions.first().revision)
        assertEquals("Deliverables", entries.single { it.kind == EtaArtifactKind.Report }.label)
        assertArrayEquals(sampleImage.jpeg, reopened.bytes(entries.single { it.kind == EtaArtifactKind.Image }))
    }

    @Test fun followsSuccessfulToolPathsButBoundsEveryRun() = withGuest { root, guest ->
        val vault = MemoryVault()
        val library = EtaArtifactLibrary(vault, ::readFile)
        val paths = (1..18).map { "deliverables/result-$it.txt" }
        paths.forEach { output(root, it, it) }
        output(root, "deliverables/not-a-report.pdf", "not a PDF")
        output(root, "deliverables/.hidden.txt", "hidden")
        library.collectCompleted(chat, null, null, workspace, "", emptyList(), guest,
            listOf("deliverables/not-a-report.pdf", "deliverables/.hidden.txt") + paths)
        assertEquals(5, library.entries().size)
        assertTrue(library.entries().all { it.kind == EtaArtifactKind.File && it.format == EtaArtifactFormat.Text })
    }

    @Test fun keepsLegacyScopesSeparateAndDoesNotDuplicateLiveReportsOrImages() {
        val vault = MemoryVault()
        val library = EtaArtifactLibrary(vault)
        val files = mutableMapOf<String, String>()
        val archive = EtaConversationArchive("history.bin", { name, _ -> files[name] }, { name, text -> files[name] = text }, { files.remove(it) })
        val prompt = EtaMessage("user", "Origin", attachmentNames = listOf(sampleImage.name),
            imageAttachmentNames = listOf(sampleImage.name), imageSetId = revision)
        val first = archive.save("legacy", null, listOf(prompt), sentImages = listOf(sampleImage))
        val report = "# Delivery notes\nThe requested outputs are ready."
        archive.save("legacy", first.revision, listOf(prompt, EtaMessage("assistant", report)))

        library.collectCompleted("legacy", "Origin", revision, null, report, listOf(sampleImage), scope = "one")
        library.backfill(archive, scope = "one")
        assertEquals(2, library.entries().size)
        assertEquals(revision, library.entries().single { it.kind == EtaArtifactKind.Report }.revision)
        library.backfill(archive, scope = "two")
        library.backfill(archive, scope = "two")
        assertEquals(4, library.entries().size)
        assertEquals(2, vault.names().count { it.startsWith("artifact-blob-") })
    }

    @Test fun rejectsNewIndexFailureWithoutDeletingSavedDataAndBoundsRetention() {
        val vault = MemoryVault()
        val library = EtaArtifactLibrary(vault)
        fun report(n: Int) = library.collectCompleted(chat, null, null, null, "# Report $n\nChecked the exported files.", emptyList())
        report(0)
        vault.failIndex = true
        assertThrows(IOException::class.java) { report(1) }
        assertEquals("Report 0", library.entries().single().label)
        assertEquals(1, vault.names().count { it.startsWith("artifact-blob-") })

        (1..100).forEach(::report)
        val retained = library.entries()
        assertEquals(96, retained.size)
        assertEquals("Report 100", retained.first().label)
        assertFalse(retained.any { it.label == "Report 0" })
        assertEquals(96, vault.names().count { it.startsWith("artifact-blob-") })
    }

    @Test fun aFileChangedAfterVerificationIsNotAttachedToTheOldTask() = withGuest { root, guest ->
        val library = EtaArtifactLibrary(MemoryVault(), ::readFile)
        val path = "$workspace/output.md"
        val expected = mapOf(path to etaRecoverySha256("original".toByteArray()))
        output(root, "output.md", "new unrelated file")
        library.collectCompleted(chat, null, null, workspace, "", emptyList(), guest, listOf(path), expectedDigests = expected)
        assertTrue(library.entries().isEmpty())
        output(root, "output.md", "original")
        library.collectCompleted(chat, null, null, workspace, "", emptyList(), guest, listOf(path), expectedDigests = expected)
        assertEquals(1, library.entries().size)
    }

    @Test fun ignoresTrivialRepliesWithoutSkippingFilesImagesOrShortStructuredReports() = withGuest { root, guest ->
        val library = EtaArtifactLibrary(MemoryVault(), ::readFile)
        output(root, "output.md", "workspace file")
        library.collectCompleted(chat, null, null, workspace, "Hello!", emptyList(), guest)
        assertTrue(library.entries().isEmpty())
        library.collectCompleted(chat, null, null, workspace, "Done. [File](output.md)", listOf(sampleImage), guest)
        assertEquals(setOf(EtaArtifactKind.File, EtaArtifactKind.Image), library.entries().map(EtaArtifact::kind).toSet())
        library.collectCompleted(chat, null, null, workspace, "# Build report\nTests passed.", emptyList(), guest)
        assertEquals("Build report", library.entries().single { it.kind == EtaArtifactKind.Report }.label)
    }

    @Test fun capsFilesReadAndTotalUniquePayloadStored() = withGuest { root, guest ->
        val vault = MemoryVault()
        val library = EtaArtifactLibrary(vault) { file, limit ->
            if (limit < ETA_ARTIFACT_MAX_BYTES) null else ByteArray(ETA_ARTIFACT_MAX_BYTES).apply {
                "%PDF-".encodeToByteArray().copyInto(this)
                this[lastIndex] = file.name.first().code.toByte()
            }
        }
        val paths = ('a'..'g').map { "$it.pdf" }
        paths.forEach { output(root, it, it) }
        library.collectCompleted(chat, null, null, workspace, "", emptyList(), guest, paths)
        assertEquals(1, library.entries().size)
        paths.drop(1).forEach { path -> library.collectCompleted(chat, null, null, workspace, "", emptyList(), guest, listOf(path)) }
        assertEquals(6, library.entries().size)
        assertEquals(48 * 1024 * 1024, vault.blobBytes())
        assertFalse(library.entries().any { it.name == "a.pdf" })
    }

    @Test fun textCopiesAreScopedByChatRequestAndSlotAndClearedIndependently() {
        val vault = MemoryVault()
        val files = listOf(EtaAttachment.Text("notes", "one"), EtaAttachment.Text("notes", "two"))
        val library = EtaArtifactLibrary(vault)
        for (target in listOf("first", "second")) {
            library.collectSentTexts(chat, target, revision, files)
        }
        val reopened = EtaArtifactLibrary(vault)
        assertTrue(reopened.entries().isEmpty())
        assertTrue(reopened.chatFiles(chat, null).isEmpty())
        assertTrue(reopened.chatFiles(revision, "first").isEmpty())
        val saved = reopened.chatFiles(chat, "first").getValue(revision).sortedBy { it.slot }
        assertEquals(listOf(0, 1), saved.map { it.slot })
        assertEquals(listOf("one", "two"), saved.map { reopened.bytes(it.artifact)?.decodeToString() })
        reopened.forgetSentTexts(chat, "first")
        assertTrue(reopened.chatFiles(chat, "first").isEmpty())
        assertNull(reopened.bytes(saved.first().artifact))
        val kept = reopened.chatFiles(chat, "second").getValue(revision)
        assertEquals(setOf("one", "two"), kept.map { reopened.bytes(it.artifact)?.decodeToString() }.toSet())
    }

    @Test fun longTextNamesKeepTheirCopiesAfterTheLibraryReopens() {
        val vault = MemoryVault()
        val stem = "a".repeat(91)
        val files = listOf(EtaAttachment.Text("$stem.ini", "first"), EtaAttachment.Text("$stem note", "second"),
            EtaAttachment.Text("short.ini", "third"))
        EtaArtifactLibrary(vault).collectSentTexts(chat, null, revision, files)
        val reopened = EtaArtifactLibrary(vault)
        reopened.entries()
        val saved = reopened.chatFiles(chat, null).getValue(revision).sortedBy { it.slot }.map { it.artifact }
        assertEquals(files.map { it.name }, saved.map { it.label })
        assertEquals(listOf("$stem.txt", "$stem.txt", "short.ini.txt"), saved.map { it.name })
        assertEquals(files.map { it.content }, saved.map { reopened.bytes(it)?.decodeToString() })
    }

    @Test fun existingTextCopiesWithADotAtTheTruncationPointSurviveCleanup() {
        val vault = MemoryVault()
        val stem = "a".repeat(91)
        val file = EtaAttachment.Text("old.txt", "original")
        EtaArtifactLibrary(vault).collectSentTexts(chat, null, revision, listOf(file))
        val index = "artifact-index-v1"
        val contents = checkNotNull(vault.read(index, 256 * 1024)).decodeToString()
        vault.write(index, contents.replace("old.txt", "$stem..txt").encodeToByteArray())
        val reopened = EtaArtifactLibrary(vault)
        reopened.entries()
        val saved = reopened.chatFiles(chat, null).getValue(revision).single().artifact
        assertEquals("$stem.txt", saved.name)
        assertEquals("original", reopened.bytes(saved)?.decodeToString())
    }

    @Test fun indexedOutputsOpenSavedVersionsAndNeverReadAnotherFileByName() = withGuest { root, guest ->
        val file = output(root, "docs/example.md", "old")
        val widget = File(root, EtaWorkspace.WIDGETS.removePrefix("/") + "/new.owl")
        widget.parentFile!!.mkdirs()
        widget.writeText("a face")
        val library = EtaArtifactLibrary(MemoryVault(), ::readFile)
        val paths = listOf("$workspace/docs/example.md", "${EtaWorkspace.WIDGETS}/new.owl", "${EtaWorkspace.WIDGETS}/../new.owl")
        for (id in listOf(chat, revision)) {
            library.collectCompleted(chat, null, null, EtaWorkspace.HOME, "", emptyList(), guest, paths, requestId = id)
            file.writeText("new")
        }
        widget.delete()
        val files = library.chatFiles(chat, null)
        assertEquals(2, files.getValue(chat).size)
        assertEquals(2, files.getValue(revision).size)
        fun contents(id: String) = files.getValue(id).associate { it.artifact.name to library.bytes(it.artifact)?.decodeToString() }
        assertEquals(mapOf("example.md" to "old", "new.owl" to "a face"), contents(chat))
        assertEquals(mapOf("example.md" to "new", "new.owl" to "a face"), contents(revision))
        assertEquals(3, library.entries().size)
    }

    @Test fun screensAreBoundToTheirOwnNamesAndHiddenPathsRemainOutOfScope() = withGuest { root, guest ->
        val library = EtaArtifactLibrary(MemoryVault(), ::readFile)
        val fake = File(root, EtaWorkspace.WIDGETS.removePrefix("/") + "/other.owl")
        fake.parentFile!!.mkdirs()
        fake.writeText("never open this")
        library.collectCompleted(chat, null, null, EtaWorkspace.HOME, "[other](${EtaWorkspace.WIDGETS}/other.owl)",
            emptyList(), guest, requestId = revision)
        library.collectCompleted(chat, null, null, workspace, "", emptyList(), guest,
            listOf("${EtaWorkspace.WIDGETS}/other.owl"), requestId = revision)
        library.collectScreen(chat, null, revision, "other.owl", "unrelated")
        assertTrue(library.chatFiles(chat, null).isEmpty())
        library.collectScreen(chat, null, revision, "eta-$revision.owl", "generated")
        val screen = library.chatFiles(chat, null).getValue(revision).single()
        assertNull(screen.slot)
        assertEquals("generated", library.bytes(screen.artifact)?.decodeToString())
    }

    @Test fun splitViewerContentDoesNotDropNewlinesOrBisectASurrogatePair() {
        val text = "a".repeat(2047) + "🦉" + "\n".repeat(150) + "b".repeat(2047) + "\r\n" + "tail"
        val blocks = etaFileBlocks(text)
        assertEquals(text, blocks.joinToString(""))
        assertTrue(blocks.all { it.length <= 2048 && !it.endsWith('\r') && !it.last().isHighSurrogate() })
        assertTrue(etaFileBlocks("x".repeat(ETA_ARTIFACT_TEXT_BYTES + 1)).isEmpty())
    }

    @Test fun recoveredRequestsKeepDistinctCopiesOfSameNamedFilesAtTheSameSlot() {
        val records = mutableMapOf<String, String>()
        fun archive() = EtaConversationArchive("history.bin", { name, _ -> records[name] },
            { name, text -> records[name] = text }, { records.remove(it) })
        val library = EtaArtifactLibrary(MemoryVault())
        val recoveryId = "11111111-2222-4333-8444-555555555555"
        val attempts = listOf(chat, revision)
        val rows = attempts.flatMapIndexed { index, attempt ->
            val file = EtaAttachment.Text("note.txt", "input $index")
            library.collectSentTexts(chat, null, attempt, listOf(file))
            library.collectCompleted(chat, null, null, null, "", emptyList(), requestId = attempt,
                outputPaths = listOf("${EtaWorkspace.WIDGETS}/card.owl"), verifiedWidgets = mapOf("card.owl" to "version $index"))
            listOf(EtaMessage("user", "continue", requestId = recoveryId, artifactTurnId = attempt,
                recoveryContinuation = index > 0, attachmentNames = listOf(file.name)), EtaMessage("assistant", "output"))
        }
        archive().save(chat, null, rows)
        val restored = etaDisplayHistory(archive().history(chat).messages)
        val files = library.chatFiles(chat, null)
        assertEquals(listOf(chat, null, revision, null), restored.map(EtaMessage::artifactTurnId))
        restored.filter { it.role == "user" }.forEachIndexed { index, user ->
            assertEquals(recoveryId, user.requestId)
            val linked = files.getValue(checkNotNull(user.artifactTurnId))
            assertEquals("input $index", library.bytes(linked.single { it.slot == 0 }.artifact)?.decodeToString())
            assertEquals("version $index", library.bytes(linked.single { it.slot == null }.artifact)?.decodeToString())
        }
    }

    @Test fun trustedWidgetSourcesNeedExplicitCompletedPathsAndKeepNormalLimits() {
        val library = EtaArtifactLibrary(MemoryVault()) { _, _ -> error("Do not read current files") }
        val names = listOf("private-key.owl", "../escape.owl", "large.owl", "wrong.txt") + (1..7).map { "$it.owl" }
        val sources = names.associateWith { name -> if (name == "large.owl") "a".repeat(60 * 1024 + 1) else "content" }
        val tracked = names.map { "${EtaWorkspace.WIDGETS}/$it" }
        for (turn in listOf(revision, chat)) library.collectCompleted(chat, null, null, "/root/other-project",
            "[untracked](${EtaWorkspace.WIDGETS}/untracked.owl)", emptyList(), outputPaths = tracked,
            requestId = turn, verifiedWidgets = sources + ("untracked.owl" to "ignore"))
        val files = library.chatFiles(chat, null)
        assertEquals((1..5).map { "$it.owl" }.toSet(), library.entries().map(EtaArtifact::name).toSet())
        assertEquals(files.getValue(chat), files.getValue(revision))
        assertEquals(5, files.getValue(chat).size)
    }

    @Test fun oneMebibyteSingleLineIsSplitBeforeLayoutIntoBoundedLazyItems() {
        val text = "x".repeat(ETA_ARTIFACT_TEXT_BYTES)
        val blocks = etaFileBlocks(text)
        assertEquals(512, blocks.size)
        assertTrue(blocks.all { it.length <= 2048 })
        assertEquals(text, blocks.joinToString(""))
    }

    private fun readFile(file: File, max: Int): ByteArray? = file.length().takeIf { it in 1L..max.toLong() }?.let { file.readBytes() }

    private fun output(root: File, name: String, text: String) = File(root, "root/project/$name").apply {
        parentFile?.mkdirs()
        writeText(text)
    }

    private fun withGuest(test: (File, GuestFs) -> Unit) {
        val root = Files.createTempDirectory("eta-artifact-test").toFile().canonicalFile
        try {
            test(root, GuestFs({ File(root, it.removePrefix("/")) }, { it.toPath().startsWith(root.toPath()) }))
        } finally {
            root.deleteRecursively()
        }
    }

    private class MemoryVault : EtaPrivateFiles {
        private val data = mutableMapOf<String, ByteArray>()
        var failIndex = false
        override fun read(name: String, maxBytes: Int) = data[name]?.copyOf()?.also { require(it.size <= maxBytes) }
        override fun write(name: String, bytes: ByteArray) {
            if (name == "artifact-index-v1" && failIndex) {
                failIndex = false
                throw IOException("Index write failed")
            }
            data[name] = bytes.copyOf()
        }
        override fun delete(name: String) { data.remove(name) }
        override fun names() = data.keys.toList()
        override fun <T> locked(action: () -> T) = synchronized(this, action)
        fun blobBytes() = data.filterKeys { it.startsWith("artifact-blob-") }.values.sumOf(ByteArray::size)
    }
}
