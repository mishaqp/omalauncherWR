package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile
import javax.imageio.ImageIO

class KwgtInteractiveTemplateTest {
    @get:Rule val files = TemporaryFolder()
    private val assets = File("src/main/assets/kwgt")
    private val preset = File(assets, "preset-interactive.json")
    private val root by lazy { JSONObject(preset.readText()).getJSONObject("preset_root") }

    @Test fun faceCompilesOnTheSelectedPage() {
        val source = File(assets, "face-example.owl").readText()
        val pageLine = Regex("^  page: 99$", RegexOption.MULTILINE)
        assertEquals(1, pageLine.findAll(source).count())
        val program = Compiler.compile(source.replace(pageLine, "  page: 7"))
        assertEquals(OwlKind.Face, program.kind)
        assertEquals(7, program.page)
    }

    @Test fun studioPagesAvoidTheUnionOfPlacedAndDeclaredFaces() {
        assertEquals(0, kwgtStudioFacePage(listOf(1, 2)))
        assertEquals(-8, kwgtStudioFacePage(listOf(0, -1, -7, 2)))
        assertEquals(-1, kwgtStudioFacePage(listOf(0, -1000)))
        assertNull(kwgtStudioFacePage(-1000..0))
    }

    @Test fun bothViewsSwitchTheSameGlobalAndShowOppositeStates() {
        val global = root.getJSONObject("globals_list").getJSONObject("weather")
        assertEquals("SWITCH", global.getString("type"))
        assertEquals(0, global.getInt("value"))
        for ((state, viewName, buttonName) in listOf(Triple(0, "MusicView", "ShowWeather"), Triple(1, "WeatherView", "ShowMusic"))) {
            val view = root.child(viewName)
            assertEquals("OverlapLayerModule", view.getString("internal_type"))
            assertEquals(10, view.getJSONObject("internal_toggles").getInt("config_visible"))
            assertEquals("\$if(gv(weather)=$state,ALWAYS,REMOVE)\$", view.getJSONObject("internal_formulas").getString("config_visible"))
            val tap = view.child(buttonName).singleTap()
            assertEquals("SWITCH_GLOBAL", tap.getString("action"))
            assertEquals("weather", tap.getString("switch"))
        }
    }

    @Test fun playbackControlsUseTheCurrentPlayerAndTheAppShortcutStartsHidden() {
        val music = root.child("MusicView")
        for ((buttonName, action) in mapOf("PlayPause" to null, "Previous" to "PREVIOUS", "Next" to "NEXT")) {
            val tap = music.child(buttonName).singleTap()
            assertEquals("MUSIC", tap.getString("action"))
            assertEquals(action, tap.opt("music_action"))
        }
        val shortcut = root.child("LauncherShortcut")
        assertEquals("REMOVE", shortcut.getString("config_visible"))
        assertFalse(shortcut.child("LauncherButton").has("internal_events"))
        for (layer in root.allLayers()) {
            val events = layer.optJSONArray("internal_events") ?: continue
            for (i in 0 until events.length()) {
                val event = events.getJSONObject(i)
                assertFalse(event.has("intent"))
                assertFalse(event.optString("action") == "LAUNCH_APP")
            }
        }
    }

    @Test fun packedDashboardCanSeedAnEditWithEveryReferencedBitmap() {
        val draft = files.newFolder("draft")
        preset.copyTo(File(draft, "preset.json"))
        File(assets, "bitmaps").copyRecursively(File(draft, "bitmaps"))
        val archive = files.newFile("1-60c87462-5406-42f3-8db6-fa8ebd14c952.kwgt")
        archive.outputStream().use { KwgtDraft.pack(files.root, draft.toPath().fileName, it) }
        ZipFile(archive).use { zip ->
            val packed = zip.getInputStream(zip.getEntry("preset.json")).use { it.readBytes() }
            assertArrayEquals(preset.readBytes(), packed)
            val provider = "kfile://org.kustom.provider/"
            val bitmaps = root.allLayers().filter { it.optString("internal_type") == "BitmapModule" }.map {
                val uri = it.getString("bitmap_bitmap")
                assertTrue(uri, uri.startsWith(provider))
                uri.removePrefix(provider)
            }.toSet()
            assertEquals(setOf("bitmaps/music.png", "bitmaps/weather.png", "bitmaps/apps.png"), bitmaps)
            for (path in bitmaps) {
                val bytes = zip.getInputStream(zip.getEntry(path)).use { it.readBytes() }
                assertArrayEquals(path, File(assets, path).readBytes(), bytes)
                assertNotNull(path, ImageIO.read(bytes.inputStream()))
            }
        }

        val edit = files.newFolder("edit")
        KwgtDraft.seed(archive, edit)
        val repacked = files.newFile("1-60c87462-5406-42f3-8db6-b5bdb114c953.kwgt")
        repacked.outputStream().use { KwgtDraft.pack(files.root, edit.toPath().fileName, it, repacked.name) }
        assertTrue(KwgtDraft.sameContent(archive, repacked))
    }

    private fun JSONObject.children(): List<JSONObject> {
        val children = optJSONArray("viewgroup_items") ?: return emptyList()
        return (0 until children.length()).map(children::getJSONObject)
    }

    private fun JSONObject.child(name: String) = children().single { it.optString("internal_title") == name }

    private fun JSONObject.allLayers(): List<JSONObject> = listOf(this) + children().flatMap { it.allLayers() }

    private fun JSONObject.singleTap(): JSONObject {
        val events = getJSONArray("internal_events")
        assertEquals(1, events.length())
        return events.getJSONObject(0).also { assertEquals("SINGLE_TAP", it.getString("type")) }
    }
}
