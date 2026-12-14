package dev.omalauncher.eta

import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.ui.home.GridBounds
import dev.omalauncher.ui.home.onlyPageChanged
import dev.omalauncher.ui.home.tilesOn
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FacePage
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaHomePlanTest {
    private val bounds = GridBounds(700, 700, 0, 16, false, null)
    private val owl = WidgetTile("clock.owl", Cell(0, 0, 7, 2))
    private val native = AndroidWidgetTile("native:private", "private/.Weather", 11, Cell(0, 2, 7, 2))
    private val sizes = mapOf(native.key to WidgetDimensions(700, 200, 0, 100, 0, 300, 7, 2, false, true))
    private val apps = List(14) { AppTile("app:private/$it", Cell(it % 7, 4 + it / 7, 1, 1)) }
    private val folder = FolderTile("private", listOf("private/a", "private/b"), Cell(0, 0, 1, 1))
    private val other = TilePage(listOf(folder, AppTile("private/c", Cell(4, 1, 1, 1))))
    private val style = PageDesign("private", "a".repeat(64), prompt = true)
    private val before = GridSnapshot(
        mapOf(Screen.MAIN to HomeLayout(7, listOf(FacePage("face.owl"), TilePage(listOf(owl, native) + apps), other)),
            Screen.COVER to HomeLayout(5, listOf(other))), 7,
        designs = mapOf("1" to style.table(), "2" to PageDesign(columns = 5, rows = 6).table()), homePage = 2,
    )

    private fun move(id: Int, x: Int, y: Int) = JSONObject().put("id", id).put("x", x).put("y", y)
    private fun edits(vararg moves: JSONObject) = JSONObject().put("moves", JSONArray(moves.toList()))
    private fun plan(args: JSONObject, page: Int = 1, known: Boolean = true) =
        etaPlanHomePage(before, page, etaPageDesign(before.design(page), args), args, bounds,
            mapOf(owl.file to (2 to 2)), if (known) sizes else emptyMap())

    @Test fun inspectReportsTheLocalWallpaperWithoutExposingTheTokenAndResetPreservesThePage() {
        val info = before.etaPageInfo(1)
        assertTrue(info.getBoolean("hasWallpaper"))
        assertFalse(info.toString().contains(style.wallpaper))
        val reset = etaPageDesign(style, JSONObject().put("wallpaper_image", 0))
        assertEquals(style.copy(wallpaper = ""), reset)
        assertTrue(runCatching { etaPageDesign(style, JSONObject().put("wallpaper_image", "/sdcard/foo.png")) }.isFailure)
        assertTrue(runCatching { etaPageDesign(style, JSONObject().put("wallpaper_image", 1)) }.isFailure)
    }

    @Test fun applyingTheSecondPhotoOnlyUpdatesTheRequestedBackground() {
        val token = "b".repeat(64)
        val change = JSONObject().put("wallpaper_image", 2)
        val design = etaPageDesign(style, change, listOf("c".repeat(64), token))
        val after = etaPlanHomePage(before, 1, design, change, bounds, mapOf(owl.file to (2 to 2)), sizes)
        assertEquals(style.copy(wallpaper = token), after.design(1))
        assertTrue(before.onlyPageChanged(after, 1))
        assertEquals(before.tilesOn(1), after.tilesOn(1))
        assertThrows(IllegalArgumentException::class.java) { etaPageDesign(style, change, listOf(token)) }
        assertThrows(IllegalArgumentException::class.java) { etaPageDesign(style, JSONObject().put("wallpaper", token)) }
    }

    @Test fun compactsClockAndBatteryWithTwoRowsOfShortcutsWithoutTouchingOtherPages() {
        val clock = WidgetTile("clock.owl", Cell(0, 0, 4, 2))
        val power = WidgetTile("battery.owl", Cell(4, 0, 3, 2))
        val widgets = listOf(clock, power)
        val rows = apps.mapIndexed { i, app -> app.copy(cell = Cell(i % 7, 3 + i / 7, 1, 1)) }
        val screen = GridSnapshot(mapOf(Screen.MAIN to HomeLayout(7, listOf(TilePage(widgets + rows), other))), 7)
        val moves = JSONArray().put(move(0, 0, 0).put("h", 1)).put(move(1, 4, 0).put("h", 1))
        rows.indices.forEach { moves.put(move(it + 2, it % 7, 1 + it / 7)) }
        val args = JSONObject().put("moves", moves).put("panels", "combined")
        val next = etaPlanHomePage(screen, 1, etaPageDesign(screen.design(1), args), args,
            GridBounds(1152, 2140, 22, 32, false, null), widgets.associate { it.file to (2 to 1) }, emptyMap())
        val tiles = next.tilesOn(1)!!.tiles
        assertTrue(screen.onlyPageChanged(next, 1))
        assertEquals("combined", next.design(1).panels)
        assertEquals(Cell(0, 0, 4, 1), tiles[0].cell)
        assertEquals(Cell(4, 0, 3, 1), tiles[1].cell)
        rows.forEachIndexed { index, app ->
            assertEquals(app.copy(cell = Cell(index % 7, 1 + index / 7, 1, 1)), tiles[index + 2])
        }
    }

    @Test fun resizesBothWidgetsAndMovesBothRowsOfAppsTogetherOnSevenBySeven() {
        val moves = JSONArray().put(move(0, 0, 0).put("h", 3)).put(move(1, 0, 3).put("h", 1))
        apps.indices.forEach { moves.put(move(it + 2, it % 7, 5 + it / 7)) }
        val args = JSONObject().put("action", "preview").put("revision", "test").put("moves", moves)
            .put("panels", "separate").put("now", false).put("dock", true)
        val after = plan(args)
        assertTrue(before.onlyPageChanged(after, 1))
        assertEquals(2, after.homePage)
        assertEquals(other, after.tilesOn(2))
        assertEquals(before.screens[Screen.COVER], after.screens[Screen.COVER])
        assertEquals(style.copy(panels = "separate", now = false, dock = true), after.design(1))
        val tiles = after.tilesOn(1)!!.tiles
        assertEquals(owl.copy(cell = Cell(0, 0, 7, 3)), tiles[0])
        assertEquals(native.copy(cell = Cell(0, 3, 7, 1)), tiles[1])
        assertEquals(apps.mapIndexed { i, app -> app.copy(cell = Cell(i % 7, 5 + i / 7, 1, 1)) }, tiles.drop(2))
        assertEquals(listOf(owl, native) + apps, before.tilesOn(1)!!.tiles)
    }

    @Test fun swapsAreAtomicAndReflowKeepsTheRequestedCellOnTheSelectedPage() {
        val swapped = plan(edits(move(2, 1, 4), move(3, 0, 4))).tilesOn(1)!!
        assertEquals(apps[1].copy(cell = apps[0].cell), swapped.tiles[2])
        assertEquals(apps[0].copy(cell = apps[1].cell), swapped.tiles[3])
        val args = edits(move(1, 0, 0)).put("columns", 4).put("rows", 4)
        val after = plan(args, 2)
        assertTrue(before.onlyPageChanged(after, 2))
        assertEquals(AppTile("private/c", Cell(0, 0, 1, 1)), after.tilesOn(2)!!.tiles.first())
        assertEquals(folder.copy(cell = Cell(1, 0, 1, 1)), after.tilesOn(2)!!.tiles.last())
        assertEquals(4, after.design(2).columns)
    }

    @Test fun unknownAndroidWidgetsMayMoveButCannotChangeSize() {
        val moved = plan(edits(move(0, 0, 2), move(1, 0, 0)), known = false)
        assertEquals(native.copy(cell = Cell(0, 0, 7, 2)), moved.tilesOn(1)!!.tiles.first())
        assertThrows(IllegalArgumentException::class.java) { plan(edits(move(1, 0, 2).put("h", 1)), known = false) }
        assertThrows(IllegalArgumentException::class.java) { plan(edits(move(1, 0, 2).put("w", 6))) }
        assertThrows(IllegalArgumentException::class.java) { plan(edits(move(1, 0, 2).put("h", 4))) }
    }

    @Test fun rejectsOverlapsBadSizesDuplicateIdsAndHiddenFields() {
        val invalid = listOf(
            edits(move(2, 1, 4)), edits(move(3, 0, 6), move(2, 0, 6)), edits(move(3, 0, 6), move(3, 2, 6)),
            edits(move(0, 0, 0).put("h", 1)), edits(move(2, 0, 6).put("w", 2)), edits(move(1, 0, 6)),
            edits(move(16, 0, 0)), edits(move(2, -1, 6)), edits(move(2, 0, 7)), edits(move(2, Int.MAX_VALUE, 6)),
            edits(move(3, 0, 6).put("x", 0.1)), edits(move(2, 0, 6).put("package", "other")), edits(JSONObject().put("id", 1)),
            JSONObject().put("moves", "invalid"), JSONObject().put("rows", 7), JSONObject().put("columns", 5).put("rows", 2),
            JSONObject().put("prompt", "false"), JSONObject().put("panels", "none"), JSONObject().put("name", "changed"),
        )
        for (args in invalid) assertThrows(args.toString(), IllegalArgumentException::class.java) { plan(args) }
        assertThrows(IllegalArgumentException::class.java) { plan(edits(move(0, 0, 0).put("h", 2)), 2) }
        assertThrows(IllegalArgumentException::class.java) { plan(JSONObject(), 0) }
        assertThrows(IllegalArgumentException::class.java) { before.etaPageInfo(9) }
    }

    @Test fun inspectionShowsAnonymousPositionsAndEffectiveSettingsOnly() {
        val main = before.etaPageInfo(1)
        val second = before.etaPageInfo(2)
        assertTrue(main.getBoolean("inherited"))
        assertEquals(7, main.getInt("columns"))
        assertEquals(7, main.getInt("rows"))
        assertTrue(main.getBoolean("prompt"))
        assertTrue(main.isNull("dock"))
        assertEquals("auto", main.getString("panels"))
        assertFalse(second.getBoolean("inherited"))
        assertEquals(5, second.getInt("columns"))
        assertEquals(6, second.getInt("rows"))
        assertFalse("private" in main.toString() + second.toString())
        assertFalse(style.wallpaper in main.toString())
        val tiles = main.getJSONArray("tiles")
        assertEquals(16, tiles.length())
        assertEquals(owl.file, tiles.getJSONObject(0).getString("file"))
        assertEquals("android", tiles.getJSONObject(1).getString("kind"))
        assertEquals("folder", second.getJSONArray("tiles").getJSONObject(0).getString("kind"))
        assertEquals(15, tiles.getJSONObject(15).getInt("id"))
        assertEquals(5, tiles.getJSONObject(15).getInt("y"))
    }
}
