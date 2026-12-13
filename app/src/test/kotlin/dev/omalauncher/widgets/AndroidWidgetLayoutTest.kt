package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AndroidWidgetLayoutTest {
    private val key = "native:9c5fa6c3-467a-475c-acba-dfe9c62ee404"
    private val provider = "com.calendar/com.calendar.Calendar\$Widget"
    private val tile = AndroidWidgetTile(key, provider, Long.MAX_VALUE, Cell(1, 0, 4, 3))

    @Test fun v1GridMigrationKeepsExistingCellsAndAssignments() {
        val old = JSONObject().put("columns", 6).put("pages", JSONObject().put("face.owl", -2))
            .put("cells_cover", JSONObject().put("app:clock", JSONObject().put("x", 1)))
        val grid = readWidgetGrid(Versioned.write(1, old))!!
        assertEquals(6, grid.getInt("columns"))
        assertEquals(-2, grid.getJSONObject("pages").getInt("face.owl"))
        assertEquals(1, grid.getJSONObject("cells_cover").getJSONObject("app:clock").getInt("x"))
        assertTrue(grid.androidWidgetSlots().isEmpty())
    }

    @Test fun aDamagedSlotDoesNotDropAnotherOrItsMinimumSize() {
        val item = AndroidWidgetItem(key, provider, 0, 1, 4 to 3, 2 to 1)
        val grid = JSONObject().apply { putWidgetSlots(listOf(item)) }
        grid.getJSONObject("androidWidgets").put(key.dropLast(1) + "b", JSONObject())
        assertEquals(mapOf(key to item), readWidgetGrid(Versioned.write(GRID_VERSION, grid))!!.androidWidgetSlots())
    }

    @Test fun tomlKeepsDistinctWidgetsFromOneProviderAndTheExactUserSerial() {
        val second = tile.copy(key = key.dropLast(1) + "b", cell = Cell(1, 3, 4, 2))
        val main = HomeLayout(6, listOf(FacePage("TOJI.owl"), TilePage(listOf(tile, second))))
        val cover = HomeLayout(5, listOf(TilePage(listOf(second)), TilePage(listOf(tile))))
        val text = Toml.write(HomeFile.encode(emptyMap(), main, mapOf(Screen.COVER to cover)), HomeFile.HEADER)
        val decoded = HomeFile.decode(Toml.parse(text), 6)
        assertEquals(emptyList<String>(), decoded.problems)
        assertEquals(mapOf(Screen.MAIN to main, Screen.COVER to cover), decoded.screens)
        assertEquals(main, decoded.layout.withInstalledApps { false })
    }

    @Test fun badReferencesOrExtraIdFieldsAreReported() {
        val layout = HomeLayout(6, listOf(TilePage(listOf(tile))))
        val good = Toml.write(HomeFile.encode(emptyMap(), layout))
        for (text in listOf(
            good.replace(key, "native:123"),
            good.replace(provider, "pkg/../path"),
            good.replace(Long.MAX_VALUE.toString(), "-1"),
            good.replace("provider =", "appWidgetId = 4, provider ="),
            Toml.write(HomeFile.encode(emptyMap(), HomeLayout(6, listOf(TilePage(listOf(tile, tile)))))),
            Toml.write(HomeFile.encode(emptyMap(), layout, mapOf(Screen.COVER to HomeLayout(6, listOf(TilePage(listOf(tile.copy(profile = 1)))))))),
        )) assertTrue(text, HomeFile.decode(Toml.parse(text), 6).problems.isNotEmpty())
    }
}
