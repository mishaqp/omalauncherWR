package dev.omalauncher.eta

import java.io.IOException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaProjectMemoryTest {
    private class Files : EtaPrivateFiles {
        val records = linkedMapOf<String, ByteArray>()
        val reads = mutableListOf<String>()
        val staleNames = mutableListOf<String>()
        private val monitor = Any()

        override fun read(name: String, maxBytes: Int): ByteArray? {
            check(Thread.holdsLock(monitor))
            reads += name
            return records[name]?.also { if (it.size > maxBytes) throw IOException("Record exceeds the limit") }
        }

        override fun write(name: String, bytes: ByteArray) {
            check(Thread.holdsLock(monitor))
            records[name] = bytes
        }

        override fun delete(name: String) {
            check(Thread.holdsLock(monitor))
            records.remove(name)
        }

        override fun names(): List<String> {
            check(Thread.holdsLock(monitor))
            return records.keys.toList() + staleNames
        }

        override fun <T> locked(action: () -> T): T = synchronized(monitor, action)
    }

    @Test
    fun loadsOnlyTheSelectedNormalizedWorkspace() {
        val files = Files()
        val memory = EtaProjectMemory(files)
        val note = " Keep leading spaces\n\tカフェ ☕\n"
        assertEquals("", memory.load("/root/panel"))
        assertTrue(files.records.isEmpty())

        memory.save("/root//panel/./", note)
        val panelFile = files.records.keys.single()
        memory.save("/root/style", "Different project")
        assertTrue(files.records.keys.all { Regex("project-memory-[0-9a-f]{64}\\.bin").matches(it) })
        files.reads.clear()

        val reopened = EtaProjectMemory(files)
        assertEquals(note, reopened.load("/root/panel"))
        assertEquals(listOf(panelFile), files.reads)
        assertEquals("Different project", reopened.load("/root/style"))
        assertEquals("", reopened.load("/root/Panel"))
        assertEquals("", reopened.load("/root/panel/../panel"))
        assertEquals("", reopened.load("/root"))
    }

    @Test
    fun refusesOtherWorkspaceDataEvenIfItAppearsUnderTheRightFilename() {
        val files = Files()
        val memory = EtaProjectMemory(files)
        memory.save("/root/first", "First scope")
        memory.save("/root/second", "Second scope")
        val (first, second) = files.records.keys.toList()
        files.records[second] = files.records.getValue(first)

        assertThrows(IOException::class.java) { memory.load("/root/second") }
        assertEquals("First scope", memory.load("/root/first"))
    }

    @Test
    fun rejectsInvalidTextAndWorkspacesWithoutReplacingSavedNotes() {
        val files = Files()
        val memory = EtaProjectMemory(files)
        val current = "é".repeat(ETA_PROJECT_MEMORY_LIMIT / 2)
        assertTrue(etaProjectMemoryTextValid(current))
        memory.save("/root", current)

        for (invalid in listOf(current + "x", "x".repeat(ETA_PROJECT_MEMORY_LIMIT + 1), "\uD800", "A\u0000B")) {
            assertFalse(etaProjectMemoryTextValid(invalid))
            assertThrows(IllegalArgumentException::class.java) { memory.save("/root", invalid) }
        }
        for (invalid in listOf("", "root", "/root\nsubdir", "/" + "z".repeat(EtaWorkspace.MAX_BYTES), "/\uD800")) {
            assertThrows(IllegalArgumentException::class.java) { memory.save(invalid, "Note") }
            assertThrows(IllegalArgumentException::class.java) { memory.load(invalid) }
        }
        assertEquals(current, memory.load("/root"))
        assertEquals(1, files.records.size)
    }

    @Test
    fun usesVersionedMetadataAndValidatesDecodedRecords() {
        val files = Files()
        val memory = EtaProjectMemory(files)
        val workspace = "/root/panel"
        memory.save("$workspace/", "Keep it local")
        val name = files.records.keys.single()
        val record = JSONObject(files.records.getValue(name).decodeToString())
        assertEquals(1, record.getInt("v"))
        assertEquals(workspace, record.getJSONObject("data").getString("workspace"))

        val payload = record.getJSONObject("data")
        files.records[name] = payload.toString().encodeToByteArray()
        assertThrows(IOException::class.java) { memory.load(workspace) }

        for (invalid in listOf("", "é".repeat(ETA_PROJECT_MEMORY_LIMIT / 2 + 1), 123)) {
            payload.put("text", invalid)
            files.records[name] = record.toString().encodeToByteArray()
            assertThrows(IOException::class.java) { memory.load(workspace) }
        }

        files.records[name] = byteArrayOf(0xc0.toByte(), 0xaf.toByte())
        assertThrows(IOException::class.java) { memory.load(workspace) }
    }

    @Test
    fun savingBlankDeletesOnlyThatWorkspace() {
        val files = Files()
        val memory = EtaProjectMemory(files)
        memory.save("/root/projects", "Old")
        memory.save("/root/projects/inside", "New")
        memory.save("/root/projects/./", " \r\n\t")

        assertEquals("", memory.load("/root/projects"))
        assertEquals("New", memory.load("/root/projects/inside"))
        assertEquals(1, files.records.size)
        memory.save("/root/projects/inside", "")
        assertTrue(files.records.isEmpty())
    }

    @Test
    fun capacityDoesNotEvictAndReclaimsSpaceAfterAClear() {
        val files = Files()
        val memory = EtaProjectMemory(files)
        files.staleNames += "other-feature.bin"
        repeat(ETA_PROJECT_MEMORY_WORKSPACE_LIMIT) { memory.save("/root/project-$it", "Note $it") }
        files.staleNames += files.records.keys.first() + ".bak"

        assertThrows(EtaProjectMemoryFull::class.java) { memory.save("/root/new", "New project") }
        repeat(ETA_PROJECT_MEMORY_WORKSPACE_LIMIT) { assertEquals("Note $it", memory.load("/root/project-$it")) }
        memory.save("/root/project-1", "Updated")
        assertEquals("Updated", memory.load("/root/project-1"))
        memory.save("/root/project-1", "")
        memory.save("/root/new", "New project")
        assertEquals("New project", memory.load("/root/new"))
        assertEquals(ETA_PROJECT_MEMORY_WORKSPACE_LIMIT, files.records.size)
    }
}
