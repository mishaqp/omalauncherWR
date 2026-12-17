package dev.omalauncher.widgets

import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HomeMigrationTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun onlyLegacyPageFieldsRequireBackupAndHomeSelection() {
        assertFalse(hasLegacyPages(null))
        assertFalse(hasLegacyPages("[[page]]\ntiles = [ { widget = \"my-hyprland.owl\" } ]"))
        assertFalse(hasLegacyPages("[[page]]\ntiles = [ { folder = \"hyprland\", apps = [\"pkg\"] } ]"))
        assertTrue(hasLegacyPages("[[unfolded.page]]\nhyprland={ id = \"retired\" }"))
        assertTrue(hasLegacyPages("[[page]]\nhyprland = {"))
    }

    @Test fun legacyPagesBecomeGridsWithStableIdsAndKeepEveryOriginalTile() {
        val text = """
            version = 1
            columns = 7
            unrelated = "preserved"
            [[page]]
            face = "a.owl"
            [[page]]
            tiles = []
            hyprland = { id = "old", enabled = true, contents = { original = "never run" } }
            [[page]]
            tiles = [ { widget = "original.owl", x = 1, y = 2, w = 3, h = 4 }, { app = "eta:scenario" } ]
            hyprland = { id = "unchanged", enabled = false }
            [[page]]
            tiles = [ { folder = "apps", apps = ["a","b"] } ]
            [[cover.page]]
            hyprland = { id = "cover" }
            [[unfolded.page]]
            hyprland = { id = "wide", enabled = false }
        """.trimIndent()
        val table = Toml.parse(text)
        val before = HomeFile.decode(table, 6)
        assertTrue(before.problems.toString(), before.problems.isEmpty())
        assertTrue(before.legacy)
        assertEquals(setOf("old", "cover"), before.retired)
        val ids = before.layout.pageIds()
        assertEquals(mapOf(1 to "old", 2 to "unchanged"), ids)
        assertEquals(7, before.layout.columns)
        assertEquals(TilePage(emptyList(), "old"), before.layout.pages[1])
        val tiles = listOf(WidgetTile("original.owl", Cell(1, 2, 3, 4)), AppTile("eta:scenario"))
        assertEquals(TilePage(tiles, "unchanged"), before.layout.pages[2])
        assertEquals(mapOf(1 to "cover"), before.screens.getValue(Screen.COVER).pageIds())
        assertEquals(mapOf(1 to "wide"), before.screens.getValue(Screen.UNFOLDED).pageIds())
        val pages = HomeFile.numbers(before.layout.pages)
        assertEquals(2, migratedHome(1, pages, ids, before.retired))
        assertEquals(3, migratedHome(3, pages, ids, before.retired))
        assertEquals(0, migratedHome(0, pages, ids, before.retired))

        val rewritten = Toml.write(HomeFile.encode(table, before.layout, before.screens))
        assertFalse(LEGACY_PAGE in rewritten || "never run" in rewritten)
        assertEquals("preserved", Toml.parse(rewritten)["unrelated"])
        val after = HomeFile.decode(Toml.parse(rewritten), 6)
        assertEquals(before.screens, after.screens)
        assertTrue(after.retired.isEmpty())
        assertFalse(after.legacy)
        assertEquals(1, migratedHome(1, pages, ids, after.retired))
    }

    @Test fun cacheKeepsTheOriginalColumnsCellsAndInactivePageIdsOnEveryScreen() {
        val previous = JSONObject().put("columns", 8).put("cells", JSONObject().put("a.owl", JSONObject().put("x", 3)))
        previous.put("hyprland", "p1 = { id = \"s1\" }\np2 = { id = \"s2\", enabled = false }")
        previous.put("hyprland_cover", "p1 = { id = \"c1\" }")
        previous.put("hyprland_unfolded", "p1 = { id = \"u1\", enabled = false }")
        val ids = PageIds()
        val upgraded = requireNotNull(ids.cache(Versioned.write(2, previous)))
        assertTrue(ids.legacy)
        assertEquals(setOf("s1", "c1"), ids.retired)
        assertEquals(8, upgraded.getInt("columns"))
        assertEquals(3, upgraded.getJSONObject("cells").getJSONObject("a.owl").getInt("x"))
        assertEquals("s1", upgraded.getJSONObject("page_ids").getString("1"))
        assertEquals("s2", upgraded.getJSONObject("page_ids").getString("2"))
        assertEquals("c1", upgraded.getJSONObject("page_ids_cover").getString("1"))
        assertEquals("u1", upgraded.getJSONObject("page_ids_unfolded").getString("1"))
        assertFalse(LEGACY_PAGE in upgraded.toString())
        val restored = PageIds()
        assertEquals(upgraded.toString(), restored.cache(Versioned.write(LAYOUT_VERSION, upgraded)).toString())
        assertFalse(restored.legacy)
        val original = PageIds()
        assertEquals(5, original.cache(Versioned.write(1, JSONObject().put("columns", 5)))?.getInt("columns"))
        assertFalse(original.legacy)
    }

    @Test fun oldPageNumbersAndFacesFollowTheSameSelectionRulesAsHome() {
        val ids = mapOf(1 to "one", 2 to "two")
        val retired = ids.values.toSet()
        assertEquals(1, migratedHome(2, ids.keys, ids, retired))
        assertEquals(0, migratedHome(2, listOf(-1, 0, 1, 2), ids, retired))
        assertEquals(4, migratedHome(99, listOf(1, 2, 4, 5), ids + (5 to "two"), retired))
        assertEquals(1, migratedHome(7, emptyList(), emptyMap(), emptySet()))
        val idsReader = PageIds()
        val first = idsReader.read(mapOf("hyprland" to mapOf("id" to "same")))
        val second = idsReader.read(mapOf("hyprland" to mapOf("id" to "same")))
        assertNotEquals(first, second)
        assertEquals(setOf(first, second), idsReader.retired)
    }

    @Test fun backupSurvivesInterruptedUpgradesAndNeverOverwritesEarlierSnapshots() {
        val folder = dir.newFolder("private")
        val cache = "{\"v\":2,\"data\":{}}"
        val layout = "[[page]]\n# Пример\n"
        archiveLayout(folder, cache, layout)
        archiveLayout(folder, cache, layout)
        assertEquals(2, folder.listFiles()!!.size)
        val saved = File(folder, "layout-${sha256Hex(layout.toByteArray())}.toml")
        assertEquals(layout, saved.readText())
        archiveLayout(folder, cache, layout + "tiles = []\n")
        assertEquals(3, folder.listFiles()!!.size)
        assertEquals(layout, saved.readText())
        assertTrue(runCatching { archiveLayout(saved, cache, layout) }.isFailure)
        assertEquals(layout, saved.readText())
    }

    @Test fun onlyACompleteCacheCanTakePrecedenceOverTheLastWrittenLayout() {
        val saved = JSONObject().put("pages", JSONObject()).put("cells", JSONObject())
        fun complete(text: String?) = PageIds().also { it.cache(text) }.cacheComplete
        assertFalse(complete(null))
        assertFalse(complete(Versioned.write(LAYOUT_VERSION, JSONObject().put("pages", JSONObject()))))
        assertTrue(complete(Versioned.write(LAYOUT_VERSION, saved)))
        val malformed = saved.put("hyprland", "p1 = {")
        val ids = PageIds()
        ids.cache(Versioned.write(2, malformed))
        assertTrue(ids.legacy)
        assertFalse(ids.cacheComplete)
    }
}
