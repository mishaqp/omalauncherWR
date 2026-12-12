package dev.omalauncher.eta

import java.io.File
import java.io.IOException
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EtaScreenProjectsTest {
    @get:Rule val folder = TemporaryFolder()
    private val id = UUID.randomUUID().toString()
    private val source = """face "Sample" { meta { owl: 10 }
        Text { text: "Hello" }
    }"""
    private val reference = EtaAttachment.Image("reference.jpg", byteArrayOf(1, 2))
    private val preview = EtaWidgetPreview(EtaAttachment.Image("preview.jpg", byteArrayOf(3, 4)), "", false, 10,
        etaRecoverySha256(source.toByteArray()))
    private val candidate = EtaReviewedScreen(source, preview, true)
    private val records = mutableMapOf<String, ByteArray>()
    private var failWrites = false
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
    private val projects get() = EtaScreenProjects(vault, folder.root)

    @Test fun followUpUsesOnlyAnOwlReceiptFromThisChat() {
        val user = EtaMessage("user", "Make a new screen", requestId = id)
        val reply = EtaMessage("assistant", "Page added · eta-$id.owl")
        assertNull(etaLatestScreen(listOf(user)))
        assertNull(etaLatestScreen(listOf(user.copy(requestId = null), reply)))
        assertNull(etaLatestScreen(listOf(user, reply.copy(text = "Old page.owl"))))
        assertEquals("eta-$id.owl", etaLatestScreen(listOf(user, reply, EtaMessage("user", "Next"))))
        assertNull(etaLatestScreen(listOf(user, reply) + List(16) { EtaMessage("user", "Other") }))
    }

    @Test fun bundledExampleCompilesInTheSameSandboxAsGeneratedPages() {
        assertTrue(etaCompileWidgetDraft(ETA_SCREEN_EXAMPLE).isFace)
    }

    @Test fun savesOnlyTheDraftAndBindsComparisonToTheExactPictures() {
        val record = projects.save(id, "sample", reference, candidate)
        assertEquals(record, projects.load(id))
        assertTrue(record.matches(reference))
        assertFalse(record.matches(preview.image))
        assertTrue(record.restore(preview, reference).checked)
        assertFalse(record.restore(preview, null).checked)
        assertFalse(record.restore(preview.copy(image = reference), reference).checked)
        assertNull(projects.load(UUID.randomUUID().toString()))
        assertTrue(folder.root.listFiles()!!.isEmpty())
        projects.clear(id)
        assertNull(projects.load(id))
    }

    @Test fun publicationIsCreateOnlyAndRecoverableEvenIfTheAppClosesImmediately() {
        val previous = File(folder.root, "old.owl").apply { writeText("original") }
        val record = projects.save(id, "sample", reference, candidate)
        val name = projects.install(id, record, candidate)
        val installed = checkNotNull(projects.installed(checkNotNull(projects.load(id))))
        assertEquals(name, installed)
        assertEquals(etaScreenRequestId(name), etaScreenRequestId(installed))
        assertThrows(IllegalArgumentException::class.java) { etaScreenRequestId("other.owl") }
        assertEquals(source, File(folder.root, name).readText())
        assertThrows(IllegalArgumentException::class.java) { projects.install(id, record, candidate) }
        assertEquals("original", previous.readText())
        assertEquals(2, folder.root.listFiles()!!.size)
        File(folder.root, name).writeText("edited elsewhere")
        assertThrows(IllegalStateException::class.java) { projects.installed(checkNotNull(projects.load(id))) }
        assertEquals("edited elsewhere", File(folder.root, name).readText())
    }

    @Test fun separateCopyCannotReplaceTheOriginalPageOrAnExistingDraft() {
        val old = File(folder.root, "original.owl").apply { writeText(source) }
        val saved = projects.saveCopy(id, "Gallery", candidate)
        assertEquals(saved, projects.load(id))
        assertFalse(saved.checked)
        assertFalse(saved.matches(reference))
        assertThrows(IllegalArgumentException::class.java) { projects.saveCopy(id, "Again", candidate) }
        val added = projects.install(id, saved, candidate)
        assertEquals(added, projects.installed(checkNotNull(projects.load(id))))
        assertNotEquals(old.name, added)
        assertEquals(source, old.readText())
        assertEquals(source, File(folder.root, added).readText())
        projects.clear(id)
        val photo = projects.save(id, "🌐".repeat(ETA_PROMPT_LIMIT), reference, candidate)
        assertThrows(IllegalArgumentException::class.java) { projects.saveCopy(id, "Gallery", candidate) }
        assertEquals(photo, projects.load(id))
    }

    @Test fun copyingFilesFromChatCannotBypassTheVisualSandboxEvenWithAMatchingDigest() {
        val unsafe = source.replace("""Text { text: "Hello" }""", """Image { src: "/root/file.png" }""")
        val fake = candidate.copy(source = unsafe, preview = preview.copy(sha = etaRecoverySha256(unsafe.toByteArray())))
        val record = projects.saveCopy(id, "Gallery", fake)
        assertThrows(IllegalArgumentException::class.java) { projects.install(id, record, fake) }
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun aCopyMustUseTheExactNonemptyPreview() {
        assertThrows(IllegalArgumentException::class.java) { projects.saveCopy(id, "", candidate.copy(source = source + " ")) }
        assertThrows(IllegalArgumentException::class.java) {
            projects.saveCopy(id, "", candidate.copy(preview = preview.copy(likelyEmpty = true)))
        }
        assertNull(projects.load(id))
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun aStalePreviewOrStorageFailureCannotPublish() {
        val record = projects.save(id, "sample", reference, candidate)
        assertThrows(IllegalArgumentException::class.java) { projects.install(id, record, candidate.copy(source = source + " ")) }
        assertThrows(IllegalArgumentException::class.java) { projects.install(id, record, candidate.copy(preview = preview.copy(likelyEmpty = true))) }
        failWrites = true
        assertThrows(IOException::class.java) { projects.install(id, record, candidate) }
        assertEquals(record, projects.load(id))
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }
}
