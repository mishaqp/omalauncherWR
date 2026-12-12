package dev.omalauncher.eta

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaScreenGalleryTest {
    @get:Rule val folder = TemporaryFolder()
    private val id = UUID.randomUUID().toString()
    private val name = "91-hello.owl"
    private val source = """face "Hello" { meta { owl: 10 }
        Text { text: "Hello" }
    }"""
    private val records = mutableMapOf<String, ByteArray>()
    private var failWrites = false
    private var at = 100L
    private val vault = object : EtaPrivateFiles {
        override fun read(name: String, maxBytes: Int) = records[name]?.also { check(it.size <= maxBytes) }
        override fun write(name: String, bytes: ByteArray) {
            if (failWrites) throw IOException("full")
            records[name] = bytes
        }
        override fun delete(name: String) { records.remove(name) }
        override fun names() = records.keys.toList()
        override fun <T> locked(action: () -> T) = synchronized(this, action)
    }
    private val gallery get() = EtaScreenGallery(vault, id) { at++ }

    @Test fun tracksChatWritesAndBackfillsRetainedVersionsWithoutOpeningUnrelatedFiles() {
        val file = File(folder.root, name).apply { writeText(source) }
        File(folder.root, "other.owl").writeText(source.replace("Hello", "Other"))
        val undo = EtaFileUndo(vault, folder.root, onSavedWidget = gallery::capture)
        undo.recordWidget(id, "request", EtaFileUndoBaseline(), name, etaRecoverySha256(file.readBytes()))
        val saved = gallery.entries().single()
        assertEquals("Hello", saved.title)
        assertEquals(source, saved.source)
        assertTrue(gallery.contains(saved))
        assertFalse(gallery.contains(saved.copy(source = source + " ")))
        gallery.clear()
        assertFalse(gallery.contains(saved))
        assertEquals(saved.sha, gallery.entries(undo.entries(id)).single().sha)
        assertEquals(source, gallery.entries().single().source)
    }

    @Test fun deduplicatesCopiesBoundsVersionsAndClearsOnlyThisChat() {
        val other = EtaScreenGallery(vault, UUID.randomUUID().toString())
        other.capture(name, source)
        repeat(30) { gallery.capture(name, source.replace("Hello", "Hello $it")) }
        val versions = gallery.entries()
        assertEquals(24, versions.size)
        assertEquals("Hello 29", versions.first().title)
        assertEquals("Hello 6", versions.last().title)
        gallery.capture("eta-copy.owl", versions.first().source)
        assertEquals(versions, gallery.entries())
        gallery.clear()
        assertTrue(gallery.entries().isEmpty())
        assertEquals(source, other.entries().single().source)
    }

    @Test fun manualImportCapturesOnlyTheSelectedFaceAndNeverFollowsLinks() {
        File(folder.root, name).writeText(source)
        File(folder.root, "other.owl").writeText(source.replace("Hello", "Other"))
        val link = File(folder.root, "link.owl")
        Files.createSymbolicLink(link.toPath(), File(folder.root, name).toPath())
        assertThrows(IllegalArgumentException::class.java) { gallery.importScreen(folder.root, link.name) }
        assertThrows(IllegalArgumentException::class.java) { gallery.importScreen(folder.root, "../$name") }
        val sha = gallery.importScreen(folder.root, name)
        File(folder.root, name).writeText("changed")
        assertEquals(source, gallery.entries().single().source)
        assertEquals(sha, gallery.entries().single().sha)
        assertEquals("changed", File(folder.root, name).readText())
    }

    @Test fun rejectsBrokenNonFaceAndOversizedSourcesAndPreservesEarlierSavesOnFailure() {
        gallery.capture(name, "broken")
        gallery.capture(name, source.replace("face", "widget"))
        gallery.capture(name, source + " ".repeat(61 * 1024))
        gallery.capture(EtaOwlFiles.LAUNCHER_SOURCES.keys.first(), source)
        assertTrue(gallery.entries().isEmpty())
        gallery.capture(name, source)
        failWrites = true
        assertThrows(IOException::class.java) { gallery.capture(name, source.replace("Hello", "New")) }
        assertEquals(source, gallery.entries().single().source)
    }
}
