package dev.omalauncher.ui.home

import dev.omalauncher.storage.DesktopArchive
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Tile
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AndroidWidgetBackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val tile = AndroidWidgetTile("native:66c9ece0-7173-47b6-b459-688848ab1336", "com.weather/.Widget", 23, Cell(0, 1, 5, 2))
    private fun layout(vararg tiles: Tile) = HomeLayout(6, listOf(TilePage(tiles.toList())))

    private val home = HomeBackup(
        mapOf(Screen.MAIN to layout(tile), Screen.COVER to layout(tile.copy(cell = Cell(0, 0, 4, 3)))),
        DockLayout(),
        emptyMap(),
    )

    @Test fun unboundWidgetSurvivesTransferWithoutSystemIdOrOwlFile() = runBlocking {
        val stage = folder.newFolder()
        DesktopBackup.capture(folder.newFolder(), stage, home, Style(), NowOptions(), DesktopGestures.encode(emptyMap()))
        val zip = ByteArrayOutputStream()
        DesktopArchive.write(stage, zip)
        val copy = folder.newFolder()
        DesktopArchive.read(zip.toByteArray().inputStream(), copy)
        val decoded = HomeBackup.decode(copy.resolve("home.json").readBytes())
        assertEquals(home, decoded)
        assertTrue(decoded.widgets.isEmpty())
        assertTrue(decoded.apps.isEmpty())
        assertEquals(1, DesktopBackup.prepare(copy).review.androidWidgets)
        val text = copy.resolve("home/layout.toml").readText()
        assertFalse(text.contains("appWidgetId"))
        assertEquals(home.screens, HomeFile.decode(Toml.parse(text), 6).screens)
    }

    @Test fun refusesDuplicateSlotsOverlapsInvalidCellsAndDifferentProviders() {
        for (bad in listOf(
            layout(tile, tile.copy(cell = null)),
            layout(tile, AppTile("app:pkg/.Clock", Cell(3, 2, 1, 1))),
            layout(tile.copy(cell = Cell(4, 0, 3, 2))),
            layout(tile.copy(provider = "com.other/.Widget")),
            layout(tile.copy(profile = 1)),
            layout(tile.copy(key = "native:5")),
        )) {
            val invalid = home.copy(screens = home.screens + (Screen.COVER to bad))
            assertThrows(IllegalArgumentException::class.java) { invalid.encode() }
        }
    }

    @Test fun validChecksumCannotImportAnAndroidHostId() {
        val envelope = JSONObject(home.encode().decodeToString())
        val data = envelope.getJSONObject("data")
        val body = JSONObject(data.getString("omlHome"))
        body.getJSONObject("home").getJSONArray("page").getJSONObject(0)
            .getJSONArray("tiles").getJSONObject(0).put("appWidgetId", 42)
        val content = body.toString()
        data.put("omlHome", content).put("sha256", sha256Hex(content.encodeToByteArray()))
        assertThrows(InvalidHomeBackup::class.java) { HomeBackup.decode(envelope.toString().encodeToByteArray()) }
    }
}
