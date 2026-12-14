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

    @Test fun aFreshInstallCanAlternateBetweenAnEmptyAndARestoredDesktop() {
        val tree = folder.newFolder()
        tree.put("widgets/only.owl")
        tree.put("widget-state/only.owl.json")
        swap.queue(tree, setOf("widgets/only.owl", "widget-state"), "new")
        repeat(4) { i ->
            if (i > 0) swap.undo()
            assertEquals(true, swap.start())
            swap.cleanUp()
            val restored = i % 2 == 0
            assertEquals(restored, files.resolve("widgets/only.owl").isFile)
            assertEquals(restored, files.resolve("widget-state").exists())
            assertEquals(if (restored) "new" else "old", gestures)
            assertTrue(swap.canUndo)
        }
    }

    @Test fun repeatedUndoForgetsAssetsAbsentFromBothDesktops() {
        val asset = "widgets/assets/icon.png"
        val tree = stage()
        tree.put(asset)
        swap.queue(tree, setOf("home/layout.toml", "widgets/new.owl", "widget-state", asset), "new")
        assertEquals(true, swap.start())
        assertTrue(files.resolve(asset).delete())
        swap.undo()
        assertEquals(true, swap.start())
        files.put(asset, "unrelated")
        swap.undo()
        assertEquals(true, swap.start())
        assertEquals("unrelated", files.resolve(asset).readText())
    }

    @Test fun restoringWithoutOverridesRemovesOnlyLivePackageIconsAndUndoBringsThemBack() {
        val dir = "widgets/assets/oml-icons"
        queue()
        val icon = files.put("$dir/org.example.chat.png", "custom")
        val unrelated = listOf("widgets/assets/org.example.chat.png", "$dir/in-progress.tmp", "$dir/bad-name.png",
            "$dir/sub/org.example.other.png", "$dir/org.example.chat.svg").map { files.put(it) }
        val outside = folder.newFile().apply { writeText("outside") }
        val link = Files.createSymbolicLink(files.resolve("$dir/org.example.link.png").toPath(), outside.toPath())
        repeat(3) { i ->
            if (i > 0) swap.undo()
            assertEquals(true, swap.start())
            if (i == 1) assertEquals("custom", icon.readText()) else assertFalse(icon.exists())
            assertTrue(unrelated.all { it.isFile })
            assertTrue(Files.isSymbolicLink(link))
            assertEquals("outside", outside.readText())
        }
    }

    @Test fun restoreAndUndoReplaceTheCompleteSetOfIconOverrides() {
        val dir = "widgets/assets/oml-icons"
        val common = "$dir/org.example.chat.png"
        val added = "$dir/org.example.maps.png"
        val removed = files.put("$dir/org.example.music.png")
        files.put(common, "old")
        val tree = stage().apply { put(common, "new"); put(added) }
        swap.queue(tree, setOf("home/layout.toml", "widgets/new.owl", "widget-state", common, added), "new")
        assertEquals(true, swap.start())
        assertEquals("new", files.resolve(common).readText())
        assertTrue(files.resolve(added).isFile)
        assertFalse(removed.exists())
        swap.undo()
        assertEquals(true, swap.start())
        assertEquals("old", files.resolve(common).readText())
        assertFalse(files.resolve(added).exists())
        assertTrue(removed.isFile)
    }

    @Test fun anExternalIconDirectoryIsNeverScannedOrUsedAsARestoreTarget() {
        val path = "widgets/assets/oml-icons"
        val name = "org.example.chat.png"
        val outside = folder.newFolder()
        val icon = outside.put(name, "outside")
        queue()
        val link = Files.createSymbolicLink(files.resolve(path).toPath(), outside.toPath())
        assertEquals(true, swap.start())
        assertTrue(Files.isSymbolicLink(link))
        val tree = folder.newFolder().apply { put("$path/$name", "replacement") }
        swap.queue(tree, setOf("$path/$name"), "new")
        assertEquals(false, swap.start())
        assertTrue(Files.isSymbolicLink(link))
        assertEquals("outside", icon.readText())
    }

    @Test fun interruptedCommitRollsBackOnNextLaunch() {
        queue()
        val icon = files.put("widgets/assets/oml-icons/org.example.chat.png", "custom")
        val broken = DesktopSwap(files, work, { gestures }) {
            gestures = it
            throw Interrupted()
        }
        assertThrows(Interrupted::class.java) { broken.start() }
        assertFalse(icon.exists())
        assertEquals(false, swap.start())
        assertEquals("custom", icon.readText())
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

    @Test fun interruptedUndoAndInterruptedRollbackStillAllowRetry() {
        queue()
        assertEquals(true, swap.start())
        files.put("widgets/late.owl")
        swap.undo()
        val broken = DesktopSwap(files, work, { gestures }) {
            gestures = it
            throw Interrupted()
        }
        assertThrows(Interrupted::class.java) { broken.start() }
        assertTrue(work.resolve("previous").renameTo(work.resolve("retired")))
        assertThrows(Interrupted::class.java) { broken.start() }
        swap.cleanUp()
        assertEquals(false, swap.start())
        assertEquals("new", gestures)
        assertTrue(files.resolve("widgets/late.owl").isFile)
        swap.undo()
        assertEquals(true, swap.start())
        assertEquals("old", gestures)
        assertFalse(files.resolve("widgets/late.owl").exists())
        swap.undo()
        assertEquals(true, swap.start())
        assertTrue(files.resolve("widgets/late.owl").isFile)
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

    @Test fun changedStagedLinksNeverMoveFilesFromOutsideTheTree() {
        queue()
        val outside = folder.newFolder()
        val unrelated = outside.put("new.owl")
        val staged = work.resolve("pending/tree/widgets")
        staged.deleteRecursively()
        Files.createSymbolicLink(staged.toPath(), outside.toPath())
        assertEquals(false, swap.start())
        swap.cleanUp()
        assertTrue(unrelated.isFile)
        assertTrue(files.resolve("widgets/old.owl").isFile)
    }

    @Test fun interruptedPreparationDoesNotReuseTheOldInverseTree() {
        queue()
        val outside = folder.newFolder()
        val inverse = work.resolve("pending/inverse/tree")
        inverse.mkdirs()
        Files.createSymbolicLink(inverse.resolve("widgets").toPath(), outside.toPath())
        assertEquals(true, swap.start())
        swap.cleanUp()
        assertFalse(outside.resolve("old.owl").exists())
        swap.undo()
        assertEquals(true, swap.start())
        assertTrue(files.resolve("widgets/old.owl").isFile)
    }

    @Test fun aStagedDirectoryCannotReplaceAWidgetFile() {
        queue()
        val widget = work.resolve("pending/tree/widgets/new.owl")
        assertTrue(widget.delete() && widget.mkdir())
        assertEquals(false, swap.start())
        assertTrue(files.resolve("widgets/old.owl").isFile)
        assertEquals("old", gestures)
    }

    @Test fun cleanupAfterInterruptionRemovesAbandonedStagingButPreservesUndo() {
        queue()
        assertEquals(true, swap.start())
        work.put("new/tree/widget-state/old.json")
        work.put("retired/tree/widgets/old.owl")
        assertNull(swap.start())
        swap.cleanUp()
        assertFalse(work.resolve("new").exists())
        assertFalse(work.resolve("retired").exists())
        assertTrue(swap.canUndo)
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

    @Test fun failedRollbackDoesNotOfferUndoUntilRecoveryFinishes() {
        queue()
        assertEquals(true, swap.start())
        val next = folder.newFolder()
        next.put("home/layout.toml", "third")
        swap.queue(next, setOf("home/layout.toml"), "third")
        val invalid = DesktopSwap(files, work, { gestures }) { error("disk full") }
        assertEquals(false, invalid.start())
        assertFalse(swap.canUndo)
        assertEquals(false, swap.start())
        assertTrue(swap.canUndo)
        swap.undo()
        assertEquals(true, swap.start())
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
