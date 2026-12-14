package dev.omalauncher.ui.home

import dev.omalauncher.storage.DesktopSwap
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.theme.withPageDesign
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WidgetUndoTest {
    @get:Rule val folder = TemporaryFolder()
    private val saved get() = folder.root.resolve("oml-previous-home.json")
    private val pending get() = folder.root.resolve("oml-previous-home.json.pending")
    private val clock = AndroidWidgetTile("native:66c9ece0-7173-47b6-b459-688848ab1336", "com.weather/.Clock", 0, Cell(0, 0, 2, 1))
    private val weather = clock.copy(key = "native:66c9ece0-7173-47b6-b459-688848ab1337", provider = "com.weather/.Weather")
    private fun backup(tile: AndroidWidgetTile) = HomeBackup(
        mapOf(Screen.MAIN to HomeLayout(6, listOf(TilePage(listOf(tile))))), DockLayout(), emptyMap(),
    )

    @Test fun retrievesBindingsForAWideGridEvenIfTheUserAlreadyResetTheStyle() {
        val style = Style().withPageDesign(1, PageDesign(columns = 9, rows = 6))
        val wide = clock.copy(cell = Cell(7, 0, 2, 1))
        saved.writeBytes(backup(wide).encode(style))
        assertEquals(setOf(clock.key), retainedWidgetKeys(folder.root))
        assertThrows(InvalidHomeBackup::class.java) { HomeBackup.decode(saved.readBytes()) }
    }

    @Test fun keepsBothCheckpointsUntilThePendingSaveIsCommitted() {
        assertEquals(emptySet<String>(), retainedWidgetKeys(folder.root))
        saved.writeBytes(backup(clock).encode())
        assertEquals(setOf(clock.key), retainedWidgetKeys(folder.root))
        pending.writeBytes(backup(weather).encode())
        assertEquals(setOf(clock.key, weather.key), retainedWidgetKeys(folder.root))
        assertTrue(pending.renameTo(saved))
        assertEquals(setOf(weather.key), retainedWidgetKeys(folder.root))
    }

    private fun layout(root: File, widget: AndroidWidgetTile) {
        val path = root.resolve("home/layout.toml")
        path.parentFile?.mkdirs()
        path.writeText(Toml.write(HomeFile.encode(emptyMap(), backup(widget).main), HomeFile.HEADER))
    }

    @Test fun desktopTransferAndItsUndoRetainOnlyTheOtherDesktopsWidgetsPlusJsonUndo() {
        val files = folder.newFolder()
        val tree = folder.newFolder()
        layout(files, clock)
        layout(tree, weather)
        val swap = DesktopSwap(files, folder.root.resolve("oml-desktop"), { "" }, {})
        swap.queue(tree, setOf("home/layout.toml"), "")
        assertEquals(true, swap.start())
        assertEquals(setOf(clock.key), retainedWidgetKeys(folder.root))
        swap.undo()
        assertEquals(true, swap.start())
        assertEquals(setOf(weather.key), retainedWidgetKeys(folder.root))
        saved.writeBytes(backup(clock).encode())
        assertEquals(setOf(weather.key, clock.key), retainedWidgetKeys(folder.root))
    }

    @Test fun unreadableCheckpointPreventsHostIdDeletion() {
        saved.writeBytes(backup(clock).encode())
        pending.writeText("broken")
        assertNull(retainedWidgetKeys(folder.root))
        pending.writeBytes(ByteArray(MAX_HOME_BACKUP + 1))
        assertNull(retainedWidgetKeys(folder.root))
        assertTrue(pending.delete())
        val toml = folder.root.resolve("oml-desktop/previous/inverse/tree/home/layout.toml")
        toml.parentFile?.mkdirs()
        for (text in listOf("[[page", "version = 1", "[[page]]\ntiles = [{ android_widget = \"broken\" }]", " ".repeat(1024 * 1024 + 1))) {
            toml.writeText(text)
            assertNull(retainedWidgetKeys(folder.root))
        }
        assertTrue(toml.delete())
        Files.createSymbolicLink(toml.toPath(), saved.toPath())
        assertNull(retainedWidgetKeys(folder.root))
    }
}
