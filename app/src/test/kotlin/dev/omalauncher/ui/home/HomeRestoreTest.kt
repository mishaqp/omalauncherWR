package dev.omalauncher.ui.home

import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.withPageDesign
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FacePage
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HomeRestoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val directory get() = folder.root
    private val studio get() = StudioStore(File(directory, "studio"))
    private val dock get() = DockStore(File(directory, "dock"))
    private val undo get() = File(directory, "undo.json")
    private val service get() = HomeRestore(dock, studio, undo)
    private val face = StudioTarget(Screen.MAIN, "1.owl")
    private val pages = mapOf(Screen.MAIN to HomeLayout(6, listOf(FacePage("1.owl"), FacePage("2.owl"))))
    private val old = HomeBackup(pages, DockLayout(), emptyMap())
    private val next = HomeBackup(pages.mapValues { it.value.copy(pages = it.value.pages.reversed()) },
        DockLayout(true).add("a:pkg/.Phone"), mapOf(face to StudioLayout(listOf(StudioPin("a:pkg/.Phone", .3f, .4f)), dock = true)))

    @Test fun savesBeforeChangingAnythingAndCanUndoAllOverlays() = runBlocking {
        val restore = service
        assertFalse(restore.hasUndo())
        val base = restore.capture(pages)
        val changed = restore.apply(base, next) {
            assertEquals(old, restore.previous())
            true
        }
        assertEquals(next, changed.backup)
        assertEquals(next, service.capture(next.screens).backup)
        val undone = service.apply(changed, service.previous()) { true }
        assertEquals(old, undone.backup)
        assertEquals(old, service.capture(pages).backup)
        assertEquals(next, service.previous())
    }

    @Test fun rollsBackDockAndPinsWhenLayoutChangesInArch() = runBlocking {
        val base = service.capture(pages)
        val result = runCatching { service.apply(base, next) { false } }
        assertTrue(result.exceptionOrNull() is HomeChanged)
        assertEquals(old, service.capture(pages).backup)
        assertFalse(service.hasUndo())
    }

    @Test fun checkpointPreservesTheOuterCellsOfAWiderCustomPage() = runBlocking {
        val page = TilePage(listOf(AppTile("app:pkg/.Map", Cell(8, 1, 1, 1))))
        val style = Style().withPageDesign(1, PageDesign(columns = 9, rows = 5))
        val saved = service.capture(mapOf(Screen.MAIN to HomeLayout(6, listOf(page))))
        val target = saved.backup.copy(dock = DockLayout(true).add("a:pkg/.Phone"))
        service.apply(saved, target, style) { true }
        assertEquals(saved.backup, service.previous(style))
    }

    @Test fun refusedUndoRetainsTheOriginalRecoveryPoint() = runBlocking {
        val applied = service.apply(service.capture(pages), next) { true }
        val failed = runCatching { service.apply(applied, service.previous()) { false } }
        assertTrue(failed.exceptionOrNull() is HomeChanged)
        assertEquals(old, service.previous())
        val retry = service.apply(service.capture(next.screens), service.previous()) { true }
        assertEquals(old, retry.backup)
    }

    @Test fun staleStudioRevisionDoesNotOverwriteANewerSave() = runBlocking {
        val base = service.capture(pages)
        val edited = StudioLayout(snap = true)
        studio.save(face, StudioRecord(), edited)
        assertTrue(runCatching { service.apply(base, next) { fail(); true } }.isFailure)
        assertEquals(edited, studio.load(face).current)
        assertEquals(DockLayout(), dock.load().current)
    }

    @Test fun refusesMismatchedWidgetsAndSymlinkedUndoBeforeWriting() = runBlocking {
        val base = service.capture(pages)
        val other = next.copy(screens = mapOf(Screen.MAIN to HomeLayout(6, listOf(FacePage("3.owl")))))
        assertTrue(runCatching { service.apply(base, other) { fail(); true } }.exceptionOrNull() is HomeMismatch)
        assertFalse(undo.exists())
        val privateFile = folder.newFile("private")
        privateFile.writeText("safe")
        Files.createSymbolicLink(undo.toPath(), privateFile.toPath())
        assertTrue(runCatching { service.apply(base, next) { fail(); true } }.isFailure)
        assertEquals("safe", privateFile.readText())
        assertEquals(old, service.capture(pages).backup)
    }

    @Test fun conflictDuringRollbackNeverDestroysAnIndependentEdit() = runBlocking {
        val base = service.capture(pages)
        val independent = DockLayout(true).add("a:new/.App")
        val failed = runCatching {
            service.apply(base, next) {
                dock.save(dock.load(), independent)
                false
            }
        }
        assertTrue(failed.exceptionOrNull() is HomeRecovery)
        assertEquals(independent, dock.load().current)
        assertEquals(StudioLayout(), studio.load(face).current)
        assertEquals(old, service.previous())
    }
}
