package dev.omalauncher.upgrade

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SyncedPairTest {
    @get:Rule val folder = TemporaryFolder()

    private fun synced(name: String): SyncedFile {
        val dir = folder.newFolder(name)
        val file = File(dir, "$name.toml").apply { writeText("$name  \n") }
        return SyncedFile(file, File(dir, "errors"), name) { error("unexpected save") }
            .also { it.open(); it.onWritten = { fail("unexpected write") } }
    }

    private fun assertClean(vararg stores: SyncedFile) {
        for (store in stores) assertEquals(listOf(store.file), store.file.parentFile!!.listFiles()!!.toList())
    }

    @Test fun publishesBothChangesOnlyAfterBothMovesAndRecognizesTheNextSave() = runBlocking {
        val home = synced("layout")
        val style = synced("style")
        val events = mutableListOf<String>()
        home.onWritten = { events += "layout $it" }
        style.onWritten = { events += "style $it" }
        assertTrue(home.replaceTogether("first", style, "second", { true }) {
            events += home.file.readText() + " " + style.file.readText()
        })
        assertEquals(listOf("first second", "layout first", "style second"), events)
        assertTrue(style.replaceTogether("new", home, "grid", { true }) {})
        assertEquals("new", style.file.readText())
        assertEquals("grid", home.file.readText())
        assertClean(home, style)
    }

    @Test fun rejectsEitherUnreadableOrConcurrentlyEditedFile() = runBlocking {
        val home = synced("layout")
        val style = synced("style")
        for (store in listOf(home, style)) {
            val original = store.file.readText()
            store.readable = false
            assertFalse(home.replaceTogether("new", style, "new", { true }) { fail() })
            store.readable = true
            store.file.writeText("Arch")
            assertFalse(home.replaceTogether("new", style, "new", { true }) { fail() })
            assertEquals("Arch", store.file.readText())
            store.file.writeText(original)
        }
        assertFalse(home.replaceTogether("new", home, "other", { true }) { fail() })
        assertClean(home, style)
    }

    @Test fun discardsStagedFilesIfThePreviewOrLayoutChanges() = runBlocking {
        val home = synced("layout")
        val style = synced("style")
        var checks = 0
        assertFalse(home.replaceTogether("new", style, "other", { ++checks == 1 }) { fail() })
        checks = 0
        assertFalse(home.replaceTogether("new", style, "other", {
            if (++checks == 2) home.file.writeText("external edit")
            true
        }) { fail() })
        assertEquals("external edit", home.file.readText())
        assertEquals("style  \n", style.file.readText())
        assertClean(home, style)
    }

    @Test fun aFailedSecondMoveRestoresTheExactOriginalAndAllowsRetry() = runBlocking {
        val home = synced("layout")
        val style = synced("style")
        var checks = 0
        assertFalse(home.replaceTogether("new", style, "other", {
            if (++checks == 2) {
                val staged = style.file.parentFile!!.listFiles()!!.single { it != style.file }
                assertEquals("other", staged.readText())
                Files.delete(staged.toPath())
            }
            true
        }) { fail() })
        assertEquals("layout  \n", home.file.readText())
        assertEquals("style  \n", style.file.readText())
        assertClean(home, style)
        home.onWritten = {}
        style.onWritten = {}
        assertTrue(home.replaceTogether("new", style, "other", { true }) {})
        assertClean(home, style)
    }

    @Test fun detectsAnEditorPreservingTheSizeAndModificationTimeOfTheSecondFile() = runBlocking {
        val home = synced("layout")
        val style = synced("style")
        val path = style.file.toPath()
        val stamp = Files.getLastModifiedTime(path)
        var checks = 0
        assertFalse(home.replaceTogether("new", style, "other", {
            if (++checks == 2) {
                style.file.writeText("modified")
                Files.setLastModifiedTime(path, stamp)
            }
            true
        }) { fail() })
        assertEquals("modified", style.file.readText())
        assertEquals("layout  \n", home.file.readText())
        assertClean(home, style)
    }

    @Test fun aSymlinkOrDamagedTextIsNeverReplaced() = runBlocking {
        val home = synced("layout")
        val style = synced("style")
        val original = folder.newFile("private").apply { writeText("style  \n") }
        val path = style.file.toPath()
        Files.delete(path)
        Files.createSymbolicLink(path, original.toPath())
        assertFalse(home.replaceTogether("new", style, "other", { true }) { fail() })
        assertTrue(Files.isSymbolicLink(path))
        Files.delete(path)
        style.file.writeBytes(byteArrayOf(0xff.toByte()))
        assertFalse(home.replaceTogether("new", style, "other", { true }) { fail() })
        assertEquals("layout  \n", home.file.readText())
        assertEquals("style  \n", original.readText())
        assertClean(home, style)
    }
}
