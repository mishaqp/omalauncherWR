package dev.omalauncher.eta

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.archivers.zip.UnixStat
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class EtaArchivePagesTest {
    private val id = "33333333-3333-4444-8555-666666666666"
    private val other = "22222222-3333-4444-8555-666666666666"

    @Test fun zipPagesContinueAfterTheLastPreviewedFile() = withCache { cache ->
        val input = zip((1..15).map { "notes/$it.txt" to "Text $it" })
        fun read(position: EtaArchivePosition) = input.inputStream().use { readEtaArchivePage(it, cache, "notes.zip", position) {} }
        val first = read(EtaArchivePosition())
        val rest = read(requireNotNull(first.next))
        assertEquals((1..12).map { "notes/$it.txt" }, first.rows.map(EtaArchiveRow::path))
        assertEquals((13..15).map { "notes/$it.txt" }, rest.rows.map(EtaArchiveRow::path))
        assertEquals("Text 13", JSONObject(rest.attachment!!.content).getJSONArray("files").getJSONObject(0).getString("text"))
        assertNull(rest.next)
        assertEquals(rest, read(first.next))
        assertEquals(emptyArray<String>().toList(), cache.list()!!.toList())
    }

    @Test fun zipSkipsEntriesUsingOptionalCodecsAndReadsTheRemainingFiles() = withCache { cache ->
        for (method in listOf(20, 93, 95)) {
            val input = zip(listOf("optional.txt" to "optional", "visible.txt" to "readable"))
            val header = ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN)
            val firstDirectoryEntry = header.getInt(input.size - 6)
            assertEquals(0x02014b50, header.getInt(firstDirectoryEntry))
            header.putShort(8, method.toShort())
            header.putShort(firstDirectoryEntry + 10, method.toShort())
            val page = input.inputStream().use { readEtaArchivePage(it, cache, "mixed.zip", EtaArchivePosition()) {} }
            assertEquals(listOf(EtaArchiveEntryStatus.Unsupported, EtaArchiveEntryStatus.Text), page.rows.map(EtaArchiveRow::status))
            val files = JSONObject(requireNotNull(page.attachment).content).getJSONArray("files")
            assertFalse(files.getJSONObject(0).has("text"))
            assertEquals("readable", files.getJSONObject(1).getString("text"))
        }
    }

    @Test fun compressedTarPagesResumeAndDetectChangesBeforeTheirCursor() = withCache { cache ->
        var files = (1..15).map { "./data/$it.txt" to "Part $it" }
        fun read(position: EtaArchivePosition) = tar(files, compressed = true).inputStream().use {
            readEtaArchivePage(it, cache, "project.tar.gz", position) {}
        }
        val first = read(EtaArchivePosition())
        val next = requireNotNull(first.next)
        assertEquals(listOf("data/13.txt", "data/14.txt", "data/15.txt"), read(next).rows.map(EtaArchiveRow::path))
        files = listOf("new.txt" to "A new file") + files.drop(1)
        assertEquals(EtaArchiveError.Changed, assertThrows(EtaArchiveException::class.java) { read(next) }.reason)
    }

    @Test fun tarCannotResumePastReplacedTextWithTheSameNameDateAndSize() = withCache { cache ->
        for (compressed in listOf(false, true)) {
            var files = (1..15).map { "$it.txt" to "Part $it" }
            fun read(position: EtaArchivePosition) = tar(files, compressed).inputStream().use {
                readEtaArchivePage(it, cache, "data.tar", position) {}
            }
            val next = requireNotNull(read(EtaArchivePosition()).next)
            files = listOf("1.txt" to "Edit 1") + files.drop(1)
            assertEquals(EtaArchiveError.Changed, assertThrows(EtaArchiveException::class.java) { read(next) }.reason)
        }
    }

    @Test fun shortTarHeadersAreUnreadableAndAProperlyEmptyTarIsAccepted() = withCache { cache ->
        fun read(data: ByteArray) = data.inputStream().use { readEtaArchivePage(it, cache, "data.tar", EtaArchivePosition()) {} }
        assertNull(read(tar(emptyList())).attachment)
        val data = tar(listOf("one.txt" to "First", "two.txt" to "Second"))
        for (incomplete in listOf(ByteArray(0), data.copyOf(200), data.copyOf(1024 + 128))) {
            assertEquals(EtaArchiveError.Unreadable, assertThrows(EtaArchiveException::class.java) { read(incomplete) }.reason)
        }
    }

    @Test fun finalTarPageChecksTheGzipTrailerAfterTarPadding() = withCache { cache ->
        val padded = tar(listOf("one.txt" to "First")).copyOf(20 * 1024)
        val compressed = ByteArrayOutputStream().use { bytes ->
            GZIPOutputStream(bytes).use { it.write(padded) }
            bytes.toByteArray()
        }
        compressed[compressed.size - 8] = (compressed[compressed.size - 8].toInt() xor 1).toByte()
        assertThrows(java.io.IOException::class.java) {
            compressed.inputStream().use { readEtaArchivePage(it, cache, "data.tar.gz", EtaArchivePosition()) {} }
        }
    }

    @Test fun attachmentsThenFitTheTextBudgetEvenWhenTheArchivePartCouldUseMoreFiles() = withCache { cache ->
        val input = zip((1..5).map { "$it.txt" to ("A quote \"\n".repeat(1_500)) })
        var position: EtaArchivePosition? = EtaArchivePosition()
        val names = mutableListOf<String>()
        while (position != null) {
            val page = input.inputStream().use { readEtaArchivePage(it, cache, "text.zip", position!!) {} }
            val text = requireNotNull(page.attachment)
            etaAttachmentMessage("Read these files", listOf(text), EtaProviderId.OPENAI)
            names += page.rows.map(EtaArchiveRow::path)
            position = page.next
        }
        assertEquals((1..5).map { "$it.txt" }, names)
    }

    @Test fun symlinksTraversalBinaryAndOversizeEntriesAreNeverIncludedAsText() = withCache { cache ->
        val files = listOf("link.txt" to "private-target", "binary.txt" to "secret-binary\u0000", "../escape.txt" to "private-path",
            "long.txt" to "large-private".repeat(6_000), "visible.txt" to "regular file")
        for ((filename, data) in listOf("test.zip" to zip(files, symlink = true), "test.tar" to tar(files, link = true))) {
            val page = data.inputStream().use { readEtaArchivePage(it, cache, filename, EtaArchivePosition()) {} }
            assertEquals(listOf(EtaArchiveEntryStatus.Unsupported, EtaArchiveEntryStatus.Unsupported, EtaArchiveEntryStatus.Unsupported,
                EtaArchiveEntryStatus.TooLarge, EtaArchiveEntryStatus.Text), page.rows.map(EtaArchiveRow::status))
            val attachment = requireNotNull(page.attachment).content
            assertEquals("regular file", JSONObject(attachment).getJSONArray("files").getJSONObject(4).getString("text"))
            for (forbidden in listOf("private-target", "secret-binary", "private-path", "large-private")) assertFalse(forbidden in attachment)
        }
    }

    @Test fun documentProgressPersistsByConversationAndRejectsAnOldCursorAdvance() {
        val cache = Vault()
        val selected = EtaArchiveDocument("content://files/notes", "notes.zip")
        val next = EtaArchivePosition(4, "f".repeat(64))
        val docs = EtaArchiveDocuments(cache)
        docs.select(id, selected)
        docs.select(other, selected)
        assertEquals(selected.copy(next = next), docs.advance(id, selected, next))
        assertNull(EtaArchiveDocuments(cache).advance(id, selected, null))
        assertEquals(next, EtaArchiveDocuments(cache).load(id)?.next)
        assertEquals(EtaArchivePosition(), docs.load(other)?.next)
        assertNotNull(docs.advance(id, selected.copy(next = next), null))
        assertNull(EtaArchiveDocuments(cache).load(id)?.next)
    }

    @Test fun archivePermissionsLastUntilTheFinalReaderAcrossScopesIsDone() {
        val vault = Vault()
        val grants = mutableSetOf("content://files/already-owned")
        fun documents(scope: String) = EtaArchiveDocuments(vault.scope(scope), vault, grants::add) { grants.remove(it) }
        val a = documents("home")
        val b = documents("widget")
        val shared = EtaArchiveDocument("content://files/notes", "notes.zip")
        val second = shared.copy(uri = "content://files/second")

        a.select(id, shared)
        val fromB = b.select(id, shared)
        a.select(id, second)
        assertEquals(setOf(shared.uri, second.uri, "content://files/already-owned"), grants)
        assertNotNull(documents("widget").advance(id, fromB, null))
        assertEquals(setOf(second.uri, "content://files/already-owned"), grants)
        a.select(id, shared.copy(uri = "content://files/already-owned"))
        a.forget(id)
        assertEquals(setOf("content://files/already-owned"), grants)
    }

    @Test fun anUnreadableCursorAllowsSelectionButKeepsPossiblySharedGrants() {
        val vault = Vault()
        vault.write("other-cursor.bin", byteArrayOf(1))
        val shared = EtaArchiveDocument("content://files/notes", "notes.zip")
        val second = shared.copy(uri = "content://files/second")
        val grants = mutableSetOf(shared.uri)
        val docs = EtaArchiveDocuments(vault.scope("home"), vault, grants::add) { grants.remove(it) }
        assertFalse(docs.select(id, shared).ownsReadGrant)
        docs.select(id, second)
        docs.forget(id)
        assertEquals(setOf(shared.uri, second.uri), grants)
    }

    @Test fun failedSelectionReleasesOnlyTheNewlyAcquiredGrant() {
        val vault = Vault()
        val grants = mutableSetOf<String>()
        val doc = EtaArchiveDocument("content://files/notes", "notes.zip")
        val docs = EtaArchiveDocuments(vault, vault, grants::add) { grants.remove(it) }
        val before = docs.select(id, doc)
        val failing = object : EtaPrivateFiles by vault {
            override fun write(name: String, bytes: ByteArray) { throw java.io.IOException() }
        }
        val failed = EtaArchiveDocuments(failing, vault, grants::add) { grants.remove(it) }
        assertThrows(java.io.IOException::class.java) { failed.select(id, doc.copy(uri = "content://files/second")) }
        assertEquals(before, docs.load(id))
        assertEquals(setOf(doc.uri), grants)
        docs.forget(id)
        assertEquals(emptySet<String>(), grants)
    }

    private fun zip(files: List<Pair<String, String>>, symlink: Boolean = false): ByteArray = ByteArrayOutputStream().use { bytes ->
        ZipArchiveOutputStream(bytes).use { zip ->
            for ((path, text) in files) {
                val entry = ZipArchiveEntry(path)
                if (symlink && path == "link.txt") entry.unixMode = UnixStat.LINK_FLAG or 0x1ff
                zip.putArchiveEntry(entry)
                zip.write(text.encodeToByteArray())
                zip.closeArchiveEntry()
            }
        }
        bytes.toByteArray()
    }

    private fun tar(files: List<Pair<String, String>>, compressed: Boolean = false, link: Boolean = false): ByteArray =
        ByteArrayOutputStream().use { bytes ->
            TarArchiveOutputStream(if (compressed) GZIPOutputStream(bytes) else bytes).use { tar ->
                for ((path, text) in files) {
                    val isLink = link && path == "link.txt"
                    val data = if (isLink) byteArrayOf() else text.encodeToByteArray()
                    val entry = TarArchiveEntry(path, if (isLink) TarConstants.LF_SYMLINK else TarConstants.LF_NORMAL).apply {
                        size = data.size.toLong()
                        modTime = java.util.Date(0)
                        if (isLink) linkName = text
                    }
                    tar.putArchiveEntry(entry)
                    tar.write(data)
                    tar.closeArchiveEntry()
                }
            }
            bytes.toByteArray()
        }

    private fun withCache(test: (java.io.File) -> Unit) {
        val dir = Files.createTempDirectory("eta-archive-pages").toFile()
        try {
            test(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private class Vault(private val files: MutableMap<String, ByteArray> = mutableMapOf(), private val prefix: String = "") : EtaPrivateFiles {
        fun scope(name: String) = Vault(files, "$name-")
        override fun read(name: String, maxBytes: Int) = files[prefix + name]?.also { require(it.size <= maxBytes) }
        override fun write(name: String, bytes: ByteArray) { files[prefix + name] = bytes }
        override fun delete(name: String) { files.remove(prefix + name) }
        override fun names() = files.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
        override fun <T> locked(action: () -> T): T = synchronized(files, action)
    }
}
