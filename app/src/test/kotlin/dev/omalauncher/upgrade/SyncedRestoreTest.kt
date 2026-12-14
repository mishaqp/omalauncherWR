package dev.omalauncher.upgrade

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SyncedRestoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun synced(file: File) = SyncedFile(file, File(folder.root, "errors"), "home") { "rendered" }
        .also { it.open() }

    @Test fun refusesExternalEditsAndNeverReportsAnUnappliedWrite() = runBlocking {
        val file = folder.newFile("layout.toml").apply { writeText("original") }
        val state = synced(file)
        state.onWritten = { fail() }
        file.writeText("Arch")
        assertFalse(state.replace("new", { true }) { fail() })
        assertEquals("Arch", file.readText())
        assertEquals(listOf(file), folder.root.listFiles()!!.toList())
    }

    @Test fun rechecksTheCatalogAfterPreparingTheReplacement() = runBlocking {
        val file = folder.newFile("layout.toml").apply { writeText("original") }
        val state = synced(file)
        var checks = 0
        assertFalse(state.replace("new", { ++checks == 1 }) { fail() })
        assertEquals("original", file.readText())
        assertEquals(listOf(file), folder.root.listFiles()!!.toList())
    }

    @Test fun anEditDuringTheFinalCatalogCheckSurvivesRestore() = runBlocking {
        val file = folder.newFile("layout.toml").apply { writeText("original") }
        val state = synced(file)
        state.onWritten = { fail() }
        var checks = 0
        assertFalse(state.replace("new", {
            if (++checks == 2) file.writeText("external edit")
            true
        }) { fail() })
        assertEquals("external edit", file.readText())
        assertEquals(listOf(file), folder.root.listFiles()!!.toList())
    }

    @Test fun publishesOnlyAfterAnAtomicReplacementAndKeepsUnrelatedFiles() = runBlocking {
        val file = folder.newFile("layout.toml").apply { writeText("original") }
        val other = folder.newFile("private").apply { writeText("safe") }
        Files.createSymbolicLink(File(folder.root, ".layout.toml.tmp").toPath(), other.toPath())
        val state = synced(file)
        val changes = mutableListOf<String>()
        state.onWritten = { changes += it }
        assertTrue(state.replace("new", { true }) { changes += "applied " + file.readText() })
        assertEquals(listOf("applied new", "new"), changes)
        assertEquals("safe", other.readText())
        assertTrue(state.replace("again", { true }) {})
        assertEquals("again", file.readText())
    }
}
