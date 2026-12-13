package dev.omalauncher.widgets

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WidgetRemovalTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root
    private val trash get() = File(dir, ".removed")

    private fun widget(name: String): WidgetSpec {
        val file = File(dir, "$name.owl").apply { writeText("current $name") }
        return WidgetSpec(file, name, 1, 0, null, stamp = file.lastModified())
    }

    @Test fun failedMoveMustNotAuthorizeStateCleanup() {
        val clock = widget("clock")
        trash.writeText("occupied")
        assertFalse(moveOwlFilesToTrash(dir, listOf(clock)))
        assertEquals("current clock", clock.file.readText())
        assertEquals("occupied", trash.readText())
    }

    @Test fun anotherRemovalOfTheSameNamePreservesBothSources() {
        val clock = widget("clock")
        trash.mkdir()
        val previous = File(trash, "clock.owl").apply { writeText("previous") }
        assertTrue(moveOwlFilesToTrash(dir, listOf(clock)))
        assertFalse(clock.file.exists())
        assertEquals("previous", previous.readText())
        assertEquals(listOf("current clock", "previous"), trash.walk().filter { it.isFile }.map { it.readText() }.sorted().toList())
    }

    @Test fun stalePageCannotRemoveEitherWidget() {
        val a = widget("clock")
        val b = widget("news")
        b.file.writeText("new version")
        assertTrue(b.file.setLastModified(b.stamp + 5000))
        assertFalse(moveOwlFilesToTrash(dir, listOf(a, b)))
        assertEquals("current clock", a.file.readText())
        assertEquals("new version", b.file.readText())
    }

    @Test fun brokenSecondEntryLeavesTheFirstInPlace() {
        val a = widget("a")
        val b = widget("b")
        assertTrue(b.file.delete())
        assertFalse(moveOwlFilesToTrash(dir, listOf(a, b)))
        assertTrue(a.file.isFile)
    }

    @Test fun redirectedTrashCannotMoveSourcesOutOfTheWidgetsDirectory() {
        val a = widget("a")
        val outside = folder.newFolder()
        Files.createSymbolicLink(trash.toPath(), outside.toPath())
        assertFalse(moveOwlFilesToTrash(dir, listOf(a)))
        assertTrue(a.file.isFile)
        assertTrue(outside.listFiles()!!.isEmpty())
    }

    @Test fun aPageMovesEverySourceAndLeavesUnrelatedFilesAlone() {
        val a = widget("a")
        val b = widget("b")
        val c = widget("c")
        assertTrue(moveOwlFilesToTrash(dir, listOf(a, b)))
        assertEquals("current a", File(trash, "a.owl").readText())
        assertEquals("current b", File(trash, "b.owl").readText())
        assertEquals("current c", c.file.readText())
        assertFalse(a.file.exists() || b.file.exists())
    }
}
