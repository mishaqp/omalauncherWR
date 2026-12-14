package dev.omalauncher.eta

import dev.omalauncher.theme.DockAppearance
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.withPageDesign
import dev.omalauncher.theme.withDock
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.home.Grid
import dev.omalauncher.ui.home.GridPad
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomePanels
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EtaHomeAppearanceTest {
    private val live = EtaLocalHomePageKey(Screen.MAIN, 3)
    private val style = Style().with(Style.COLUMNS, 9).with(Style.ROWS, 11)
        .with(Style.PAGE_TURN, "curl").with(Style.DOCK_ICONS.scale, 125)
        .with(Style.STUDIO_ICONS.shape, "circle").with(Style.HOME_ICONS.labels, "off")
        .with(Style.PROMPT_RADIUS, 20.0).with(Style.PROMPT_ACCENT, "#abceff")
        .with(Style.ICON_PACK, "private.package").with(Style.THEME, "private theme")
    private val look = EtaHomeAppearance(live, style, 9, "grid", HomePanels("oml-now-p3.owl"), true, true, 4)

    @Test fun activeBarsAndIconSettingsDescribeTheLiveGridWithoutDisclosingApps() {
        val json = look.json()
        assertEquals(9, json.getInt("columns"))
        assertEquals(11, json.getInt("requestedRows"))
        assertEquals("curl", json.getString("pageTurn"))
        assertEquals("oml-now-p3.owl", json.getString("now"))
        assertEquals("favorites", json.getString("dock"))
        assertEquals(4, json.getInt("pngCount"))
        val settings = json.getJSONObject("style")
        assertEquals(125, settings.getInt("icons.dock-scale"))
        assertEquals("circle", settings.getString("icons.studio-shape"))
        assertEquals("off", settings.getString("icons.home-labels"))
        assertEquals(20, settings.getInt("prompt.radius"))
        assertEquals("#abceff", settings.getString("prompt.accent"))
        assertFalse(json.toString().contains("private"))
        assertFalse(look.note().contains("private"))
        assertTrue(look.note().startsWith("OML"))
        assertFalse(look.note().contains('\n'))
        assertTrue(etaProjectMemoryTextValid(look.note()))
        assertTrue("125" in look.note() && "oml-now-p3.owl" in look.note())
    }

    @Test fun measuredGridAndActiveDockExcludeUnrelatedPagesAndPackageKeys() {
        val changed = look.copy(style = style.with(Style.ROWS, 6).with(Style.HOME_ICON_DP, 56).with(Style.SHOW_HOME_PROMPT, false)
            .withDock(3, DockAppearance.preset("neon").copy(after = setOf(2)))
            .withDock(4, DockAppearance.preset("glass")), measuredRows = 15)
        val json = changed.json()
        assertEquals(6, json.getInt("requestedRows"))
        assertEquals(15, json.getInt("actualRows"))
        assertEquals(56, json.getJSONObject("style").getInt("icons.home-dp"))
        assertFalse(json.getJSONObject("style").getBoolean("home.show-prompt"))
        assertTrue(json.getBoolean("pageDock"))
        assertEquals("neon", json.getJSONObject("dockDesign").getString("preset"))
        assertFalse("glass" in json.toString() || "private" in json.toString())
        assertTrue("actualRows=15" in changed.note())
        assertFalse(changed.copy(bars = HomePanels(dock = "oml-dock.owl")).json().has("dockDesign"))
    }

    @Test fun measuredGridShowsWidgetProportionsAndEmptyRowsWithoutExposingApps() {
        val grid = Grid(800, 1488, 10, GridPad(20, 40, 20, 60), 7, requestedRows = 7, requestedGapY = 12)
        val clock = WidgetItem(WidgetSpec(File("private-time.owl"), "private clock", 3, 0, null))
        val power = WidgetItem(WidgetSpec(File("private-battery.owl"), "private battery", 3, 1, null))
        val shortcuts = List(14) { Shortcut("private:$it", 3, "private label") }
        val cells = shortcuts.mapIndexed { i, app -> app.key to Cell(i % 7, 3 + i / 7, 1, 1) }.toMap() +
            mapOf(clock.key to Cell(0, 0, 4, 2), power.key to Cell(4, 0, 3, 2))
        val snapshot = EtaGridSnapshot(grid.widgetGrid, listOf(clock, power) + shortcuts, cells::get)
        val current = look.copy(columns = 7, measuredRows = 7, grid = snapshot)
        val data = current.json().getJSONObject("grid")
        assertFalse(data.getBoolean("partial"))
        assertFalse(data.getBoolean("turned"))
        assertEquals("[760,1388]", data.getJSONArray("areaPx").toString())
        assertEquals("[100,188]", data.getJSONArray("cellPx").toString())
        assertEquals("[10,12]", data.getJSONArray("gapPx").toString())
        val occupied = data.getJSONArray("occupied")
        assertEquals(16, occupied.length())
        assertEquals("""["owl",0,0,4,2,430,388]""", occupied.getJSONArray(0).toString())
        assertEquals("""["owl",4,0,3,2,320,388]""", occupied.getJSONArray(1).toString())
        assertEquals("""["shortcut",0,3,1,1]""", occupied.getJSONArray(2).toString())
        assertEquals("""["shortcut",6,4,1,1]""", occupied.getJSONArray(15).toString())
        assertFalse("private" in data.toString())
        assertFalse(current.copy(kind = "face").json().has("grid"))
        assertFalse(look.json().has("grid"))
        assertEquals(current.copy(grid = null).note(), current.note())
    }

    @Test fun rotatedGridUsesPhysicalPixelSizesAndMarksUnresolvedCells() {
        val grid = Grid(790, 388, 10, GridPad(0, 0, 0, 0), 4, turned = true, requestedRows = 8, requestedGapY = 12)
        val widget = AndroidWidgetItem("private:id", "private.app/.Clock", 14L, 3, 3 to 2)
        val folder = Folder("private:folder", 3, listOf(Shortcut("private", 3, "private")), "private")
        val missing = Shortcut("missing", 3, "private")
        val invalid = Shortcut("outside", 3, "private")
        val cells = mapOf(widget.key to Cell(1, 2, 3, 2), folder.key to Cell(0, 0, 3, 2), invalid.key to Cell(6, 0, 1, 1))
        val data = EtaGridSnapshot(grid.widgetGrid, listOf(widget, folder, missing, invalid), cells::get).json()
        assertTrue(data.getBoolean("turned"))
        assertTrue(data.getBoolean("partial"))
        assertEquals("""[["android",1,2,3,2,190,288],["folder",0,0,1,1]]""", data.getJSONArray("occupied").toString())
        assertFalse("private" in data.toString())
    }

    @Test fun oversizedGridMarksTheLiveContextPartialAndRespectsItsByteBudget() {
        val grid = Grid(1000, 2000, 10, GridPad(0, 0, 0, 0), 10, requestedRows = 20)
        val shortcuts = List(200) { Shortcut(it.toString(), 3, "private") }
        val snapshot = EtaGridSnapshot(grid.widgetGrid, shortcuts) { Cell(it.toInt() % 10, it.toInt() / 10, 1, 1) }
        val current = look.copy(columns = 10, measuredRows = 20, grid = snapshot)
        val workspace = "/" + "a".repeat(EtaWorkspace.MAX_BYTES - 1)
        val encoded = etaLocalHomeContextJson(EtaLaunchContext.Settings, live, true, workspace, emptyList(), appearance = current)
        assertTrue(encoded.encodeToByteArray().size <= ETA_LOCAL_HOME_CONTEXT_BYTES)
        val root = JSONObject(encoded)
        assertTrue(root.getBoolean("truncated"))
        val data = root.getJSONObject("homeAppearance").getJSONObject("grid")
        assertTrue(data.getBoolean("partial"))
        assertTrue(data.getJSONArray("occupied").length() in 1 until shortcuts.size)
    }

    @Test fun savedLookDoesNotBecomeACommandOrShadowTheNextSnapshot() {
        val saved = look.note()
        val changed = look.copy(style = Style(), bars = HomePanels(dock = "oml-combined.owl", combined = true))
        val current = changed.json()
        assertEquals("oml-combined.owl", current.getString("combined"))
        assertFalse(current.has("dock"))
        assertFalse(current.has("now"))
        assertEquals(0, current.getInt("requestedRows"))
        assertFalse(current.toString().contains("oml-now-p3.owl"))
        assertTrue(etaExtraTurnContext(null, saved, null).contains(JSONObject.quote(saved)))
        assertFalse(etaExtraTurnContext(null, null, null).contains("oml-now-p3.owl"))
    }

    @Test fun savingAnotherDockDesignWithTheSamePresetAndGapCapturesItsOverrides() {
        val original = DockAppearance.preset("glass")
        val revised = original.copy(after = setOf(2), dots = false, tint = "#ffaa00", scales = List(8) { 120 })
        val before = look.copy(style = style.withDock(3, original)).note()
        val current = look.copy(style = style.withDock(3, revised).withDock(4, DockAppearance.preset("neon")))
        val after = current.note()
        assertEquals("$before\n$after", etaAppendHomeNote(before, after))
        assertEquals(after, etaAppendHomeNote(after, after))
        assertTrue("after=[2]" in after && "dots=false" in after && "tint=#ffaa00" in after && "scales=[120" in after)
        assertFalse("neon" in after || "private" in after)
        assertFalse("tint=#ffaa00" in current.copy(bars = HomePanels(dock = "oml-dock.owl")).note())
    }

    @Test fun inheritedPromptAndTileSettingsDistinguishSnapshotsAndSavedNotes() {
        val saved = look.note()
        fun <T> checkOverride(key: Setting<T>, value: T) {
            val current = look.copy(style = style.with(key, value))
            val note = current.note()
            val settings = current.json().getJSONObject("style")
            assertFalse(look.json().getJSONObject("style").has(key.key))
            assertEquals(value, settings.get(key.key))
            assertTrue(note.contains("${key.key}=$value"))
            assertEquals("$saved\n$note", etaAppendHomeNote(saved, note))
            assertEquals(note, etaAppendHomeNote(note, note))
        }
        checkOverride(Style.APP_TILES, false)
        checkOverride(Style.TILE_OPACITY, 0.1)
        checkOverride(Style.TILE_FROST, true)
        checkOverride(Style.TILE_BORDER_WIDTH, 1.5)
        checkOverride(Style.TILE_BORDER, "#334455")
        checkOverride(Style.TILE_BORDER_FOCUSED, "cyan")
    }

    @Test fun disabledPanelsAndFullScreenFacesDoNotReportActiveOverrides() {
        val disabled = look.copy(style = style.with(Style.CUSTOM_BARS, false), favorites = false)
        assertEquals("recent", disabled.json().getString("dock"))
        assertEquals("native", disabled.json().getString("now"))
        assertFalse(disabled.note().contains("oml-now-p3.owl"))
        val face = look.copy(kind = "face")
        assertFalse(face.json().getBoolean("gridPage"))
        assertFalse(face.json().has("dock"))
        assertFalse(face.json().has("now"))
        val unfolded = look.copy(live = EtaLocalHomePageKey(Screen.UNFOLDED, 1), columns = 12)
        assertEquals(12, unfolded.json().getInt("columns"))
        assertEquals(0, unfolded.json().getInt("requestedRows"))
    }

    @Test fun pageSpecificPanelsAndRowsFollowTheLiveGridOnly() {
        val page = PageDesign(columns = 9, rows = 7, prompt = false, dock = false)
        val changed = look.copy(style = style.withPageDesign(3, page),
            bars = HomePanels(dock = "oml-combined.owl", combined = true))
        val json = changed.json()
        assertEquals(7, json.getInt("requestedRows"))
        assertFalse(json.getBoolean("pagePrompt"))
        assertFalse(json.has("combined"))
        assertEquals("hidden", json.getString("dock"))
        assertEquals("hidden", json.getString("now"))
        assertTrue("pagePrompt=false" in changed.note())
        assertFalse("oml-combined.owl" in changed.note())
        val other = changed.copy(live = live.copy(screen = Screen.COVER)).json()
        assertFalse(other.has("pagePrompt"))
        assertEquals("oml-combined.owl", other.getString("combined"))
    }

    @Test fun anEmptyFaceSlotDoesNotBecomeARealFaceInMemory() {
        val reserved = look.copy(live = live.copy(page = 0), kind = etaHomePageKind(0, false))
        assertEquals("face_without_owner", reserved.json().getString("kind"))
        assertFalse(reserved.note().contains("(face)"))
        assertFalse(reserved.json().has("dock"))
        assertEquals("face", etaHomePageKind(0, true))
        assertEquals("grid", etaHomePageKind(1, false))
    }

    @Test fun androidSlotsCountWithoutBecomingEditableOwlTargets() {
        val slot = AndroidWidgetItem("native:abcdef", "private.app/.Clock", 14L, 3, 2 to 2)
        val shortcut = Shortcut("app:key", 3, "Private name")
        assertEquals(0, etaNativeWidgetCount(listOf(shortcut)))
        assertEquals(2, etaNativeWidgetCount(listOf(slot, shortcut, slot.copy(key = "native:other"))))
    }

    @Test fun contextRemainsBoundedPreservesFocusAndOmitsUnreadyData() {
        val chosen = "first.owl"
        val target = EtaLaunchContext(EtaEntryOrigin.Widget, chosen, "main", 2)
        val items = (1..150).map {
            val file = if (it == 150) chosen else "weather-$it.owl"
            EtaLocalHomeWidget(file, "owl_widget", "星".repeat(120), EtaLocalPlacement.GridCell, owlBasename = file)
        }
        val pages = listOf(EtaLocalHomePage(live.copy(page = 2), "grid", items, androidWidgetCount = 2))
        val detailed = look.copy(style = style.with(Style.APP_TILES, false).with(Style.TILE_FROST, true)
            .with(Style.TILE_OPACITY, 0.25).with(Style.TILE_BORDER_WIDTH, 1.5)
            .with(Style.TILE_BORDER, "#334455").with(Style.TILE_BORDER_FOCUSED, "cyan"))
        val note = detailed.note()
        val draft = "a".repeat(ETA_PROJECT_MEMORY_LIMIT - note.encodeToByteArray().size - 1)
        assertEquals("$draft\n$note", etaAppendHomeNote(draft, note))
        assertNull(etaAppendHomeNote(draft + "a", note))
        val workspace = "/" + "a".repeat(EtaWorkspace.MAX_BYTES - 1)
        val data = etaLocalHomeContextJson(target, live, true, workspace, pages, appearance = detailed)
        val root = JSONObject(data)
        assertTrue(data.encodeToByteArray().size <= ETA_LOCAL_HOME_CONTEXT_BYTES)
        assertEquals(3, root.getJSONObject("homeAppearance").getInt("page"))
        assertEquals("cyan", root.getJSONObject("homeAppearance").getJSONObject("style").getString("widgets.border-focused"))
        assertEquals(2, root.getJSONObject("focus").getInt("page"))
        assertEquals(2, root.getJSONArray("pages").getJSONObject(0).getInt("androidWidgetCount"))
        assertEquals(chosen, root.getJSONObject("selection").getJSONObject("widget").getString("file"))
        assertTrue(root.getBoolean("truncated"))
        assertFalse(JSONObject(etaLocalHomeContextJson(target, live, false, "/root", pages, appearance = look)).has("homeAppearance"))
    }
}
