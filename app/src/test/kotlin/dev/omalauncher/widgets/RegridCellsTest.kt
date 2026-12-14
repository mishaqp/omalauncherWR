package dev.omalauncher.widgets

import dev.omalauncher.appwidgets.WidgetGrid
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.home.DesktopBackup
import dev.omalauncher.ui.home.DockLayout
import dev.omalauncher.ui.home.HomeBackup
import dev.omalauncher.ui.home.NowOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RegridCellsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val personal = Shortcut("personal", 1, "Mail")
    private val work = Shortcut("work", 1, "Mail", profile = 14L)
    private val cells = Screen.entries.associateWith {
        mutableMapOf(personal.key to Cell(0, 0, 1, 1), work.key to Cell(1, 0, 1, 1))
    }

    @Test fun doublingColumnsLeavesRoomBetweenShortcutsForAnAndroidWidget() {
        val apps = (0..3).flatMap { y -> listOf(1, 3, 5).map { x -> Shortcut("app:$x-$y", 1, "App") to Cell(x, y, 1, 1) } }
        val grid = Screen.entries.associateWith { apps.associate { (app, c) -> app.key to c }.toMutableMap() }
        regridCells(grid, Screen.MAIN, 6, 12) { mapOf(1 to apps.map { it.first }) }
        val target = WidgetGrid(12, 4, 100f, 200f, 0, false)
        for (screen in listOf(Screen.MAIN, Screen.COVER)) {
            assertEquals(Cell(3, 0, 3, 2), target.freeCell(3 to 2, grid.getValue(screen).values.toList()))
        }
        assertEquals(apps.associate { (app, c) -> app.key to c }, grid[Screen.UNFOLDED])
    }

    @Test fun desktopExportRoundTripsFoldersAndAppsAfterWidening() = runBlocking {
        val mail = personal.copy(key = "app:mail")
        val folder = Folder("folder:1", 1, listOf(work.copy(key = "app:work"), personal.copy(key = "app:home")), "Apps")
        val grid = Screen.entries.associateWith { mutableMapOf(mail.key to Cell(1, 1, 1, 1), folder.key to Cell(5, 1, 1, 1)) }
        regridCells(grid, Screen.MAIN, 6, 12) { mapOf(1 to listOf(mail, folder)) }
        val screens = grid.mapValues { (screen, byKey) ->
            val page = TilePage(listOf(AppTile(mail.key, byKey[mail.key]), FolderTile(folder.name, folder.apps.map { it.key }, byKey[folder.key])))
            HomeLayout(if (screen == Screen.UNFOLDED) 6 else 12, listOf(page))
        }
        val backup = HomeBackup(screens, DockLayout(false, emptyList()), emptyMap())
        val stage = tmp.newFolder()
        DesktopBackup.capture(tmp.newFolder(), stage, backup, Style().with(Style.COLUMNS, 12), NowOptions(), "{}")
        assertEquals(backup, HomeBackup.decode(stage.resolve("home.json").readBytes()))
    }

    @Test fun existingWideShortcutsAndFolderMembersRecoverWithoutChangingColumnsOrMovingWidgets() {
        val folder = Folder("folder:1", 1, listOf(work), "Apps")
        for ((screen, saved) in cells) {
            val y = screen.ordinal
            saved[personal.key] = Cell(4, y, 2, 1)
            saved[work.key] = Cell(3, y, 3, 5)
            saved[folder.key] = Cell(0, y, 2, 1)
            val widget = Cell(1, y, 2, 4)
            saved["app:also-a-widget.owl"] = widget
            saved["native:clock"] = widget
            val columns = if (screen.ownColumns) 12 else 6
            rescaleCells(saved, columns, columns, listOf(personal, folder))
            assertEquals(Cell(4, y, 1, 1), saved[personal.key])
            assertEquals(Cell(3, y, 1, 1), saved[work.key])
            assertEquals(Cell(0, y, 1, 1), saved[folder.key])
            assertEquals(widget, saved["app:also-a-widget.owl"])
            assertEquals(widget, saved["native:clock"])
        }
    }

    @Test fun importingAcrossDifferentGridsScalesWidgetSpansButOnlyMovesShortcuts() {
        val app = Cell(5, 2, 0, 0)
        assertEquals(Cell(10, 2, 1, 1), app.imported(1 to 1, 6, 12, false))
        assertEquals(Cell(5, 2, 1, 1), app.imported(1 to 1, 6, 6, false))
        assertEquals(Cell(3, 2, 1, 1), Cell(11, 2, 2, 1).imported(2 to 1, 12, 4, false))
        assertEquals(Cell(2, 2, 4, 3), Cell(1, 2, 0, 0).imported(2 to 3, 6, 12, true))
        assertEquals(Cell(2, 2, 4, 3), Cell(1, 2, 2, 3).imported(1 to 1, 6, 12, true))
    }

    @Test fun coverCollisionsUseTheCoversOwnPages() {
        val unfolded = cells.getValue(Screen.UNFOLDED).toMap()
        regridCells(cells, Screen.MAIN, 12, 6) { screen ->
            val other = if (screen == Screen.COVER) work else work.copy(page = 2)
            listOf(personal, other).groupBy { it.page }
        }
        val left = Cell(0, 0, 1, 1)
        assertEquals(mapOf(personal.key to left, work.key to left), cells[Screen.MAIN])
        assertEquals(mapOf(personal.key to left), cells[Screen.COVER])
        assertEquals(unfolded, cells[Screen.UNFOLDED])
    }

    @Test fun mainCollisionsLeaveSeparateCoverPagesAlone() {
        regridCells(cells, Screen.MAIN, 12, 6) { screen ->
            val other = if (screen == Screen.MAIN) work else work.copy(page = 2)
            listOf(personal, other).groupBy { it.page }
        }
        val left = Cell(0, 0, 1, 1)
        assertEquals(mapOf(personal.key to left), cells[Screen.MAIN])
        assertEquals(mapOf(personal.key to left, work.key to left), cells[Screen.COVER])
    }

    @Test fun unfoldedColumnsOnlyChangeTheInnerGridAndHonorWidgetMinimums() {
        val widget = AndroidWidgetItem("clock", "app/.Clock", 14L, 1, 4 to 2, 3 to 2)
        val inner = cells.getValue(Screen.UNFOLDED)
        inner[widget.key] = Cell(0, 0, 4, 2)
        inner[work.key] = Cell(4, 0, 1, 1)
        val main = cells.getValue(Screen.MAIN).toMap()
        regridCells(cells, Screen.UNFOLDED, 12, 6) { screen ->
            assertEquals(Screen.UNFOLDED, screen)
            mapOf(1 to listOf(widget, personal, work))
        }
        assertEquals(mapOf(widget.key to Cell(0, 0, 3, 2)), inner)
        assertEquals(main, cells[Screen.MAIN])
        assertEquals(main, cells[Screen.COVER])
    }
}
