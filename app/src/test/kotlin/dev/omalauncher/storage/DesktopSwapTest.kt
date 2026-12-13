package dev.omalauncher.storage

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopSwapTest {
    @get:Rule val folder = TemporaryFolder()
    private val files by lazy { folder.newFolder("live") }
    private val work by lazy { folder.newFolder("work") }
    private var gestures = "old"
    private val swap get() = DesktopSwap(files, work, { gestures }) { gestures = it }
    private fun File.put(name: String, data: String = name) = resolve(name).apply { parentFile?.mkdirs(); writeText(data) }
    private fun stage(): File {
        files.put("widgets/old.owl")
        files.put("widget-state/old.owl.secret")
        files.put("widgets/assets/keep.jpg")
        files.put("home/layout.toml", "old")
        return folder.newFolder().apply {
            put("home/layout.toml", "new")
            put("widgets/new.owl")
            put("widget-state/new.owl.json")
        }
    }

    private fun queue() {
        swap.queue(stage(), setOf("home/layout.toml", "widgets/new.owl", "widget-state"), "new")
    }

    @Test fun queuedRestoreCanBeCancelledAndDoesNotMutateLiveFiles() {
        queue()
        assertTrue(swap.queued)
        assertTrue(files.resolve("widgets/old.owl").isFile)
        swap.cancel()
        assertFalse(swap.queued)
        assertNull(swap.start())
        assertEquals("old", gestures)
    }

    @Test fun replaceAndUndoKeepUnrelatedFilesAndIsolateWidgetSecrets() {
        queue()
        assertEquals(true, swap.start())
        assertTrue(swap.canUndo)
        assertFalse(files.resolve("widgets/old.owl").exists())
        assertFalse(files.resolve("widget-state/old.owl.secret").exists())
        assertTrue(files.resolve("widget-state/new.owl.json").isFile)
        assertEquals("new", files.resolve("home/layout.toml").readText())
        assertEquals("new", gestures)
        swap.undo()
        swap.cancel()
        assertTrue(swap.canUndo)
        swap.undo()
        assertEquals(true, swap.start())
        assertTrue(files.resolve("widgets/old.owl").isFile)
        assertTrue(files.resolve("widget-state/old.owl.secret").isFile)
        assertFalse(files.resolve("widgets/new.owl").exists())
        assertTrue(files.resolve("widgets/assets/keep.jpg").isFile)
        assertEquals("old", files.resolve("home/layout.toml").readText())
        assertEquals("old", gestures)
        assertNull(swap.start())
    }

    @Test fun interruptedCommitRollsBackOnNextLaunch() {
        queue()
        val broken = DesktopSwap(files, work, { gestures }) {
            gestures = it
            throw Interrupted()
        }
        assertThrows(Interrupted::class.java) { broken.start() }
        assertEquals(false, swap.start())
        assertTrue(files.resolve("widgets/old.owl").isFile)
        assertFalse(files.resolve("widgets/new.owl").exists())
        assertEquals("old", files.resolve("home/layout.toml").readText())
        assertEquals("old", gestures)
        assertNull(swap.start())
    }

    @Test fun failureRestoresPreviousDesktopAndRetainsUndo() {
        queue()
        assertEquals(true, swap.start())
        swap.undo()
        val broken = DesktopSwap(files, work, { gestures }) {
            if (it == "old") error("failed to commit")
            gestures = it
        }
        assertEquals(false, broken.start())
        assertTrue(files.resolve("widgets/new.owl").isFile)
        assertEquals("new", gestures)
        assertTrue(swap.canUndo)
    }

    @Test fun symlinkedDestinationIsNeverFollowed() {
        queue()
        val outside = folder.newFolder()
        files.resolve("home").deleteRecursively()
        Files.createSymbolicLink(files.resolve("home").toPath(), outside.toPath())
        assertEquals(false, swap.start())
        assertFalse(outside.resolve("layout.toml").exists())
        assertTrue(files.resolve("widgets/old.owl").isFile)
    }

    @Test fun failedPreferenceRecoveryDoesNotPreventTheNextStartup() {
        queue()
        val invalid = DesktopSwap(files, work, { gestures }) { error("disk full") }
        assertEquals(false, invalid.start())
        assertTrue(files.resolve("widgets/old.owl").isFile)
        assertEquals(false, swap.start())
        assertNull(swap.start())
        assertEquals("old", gestures)
    }

    @Test fun missingStagedDirectoryAbortsBeforeTouchingOriginalFiles() {
        queue()
        work.resolve("pending/tree/widget-state").deleteRecursively()
        assertEquals(false, swap.start())
        assertTrue(files.resolve("widget-state/old.owl.secret").isFile)
        assertTrue(files.resolve("widgets/old.owl").isFile)
        assertEquals("old", gestures)
    }

    @Test fun aDirectoryNamedLikeAnOwlIsNeverReplacedByAFile() {
        queue()
        files.put("widgets/new.owl/owner.txt")
        assertEquals(false, swap.start())
        assertTrue(files.resolve("widgets/new.owl/owner.txt").isFile)
        assertTrue(files.resolve("widgets/old.owl").isFile)
    }

    private class Interrupted : Error()
}
