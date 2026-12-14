package dev.omalauncher.ui.home

import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.withPageDesign
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FacePage
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HomeBackupTest {
    private val face = FacePage("Тодзи.owl")
    private val phone = "app:a/.Phone@13"
    private val folder = FolderTile("Чаты", listOf("linux:chat.desktop", "shortcut:pkg/chat"), Cell(2, 0, 1, 1))
    private val tiles = TilePage(listOf(AppTile(phone, Cell(0, 0, 1, 1)), WidgetTile("music.owl", Cell(0, 1, 3, 2)), folder))
    private val target = StudioTarget(Screen.MAIN, face.file)
    private val original = HomeBackup(
        mapOf(Screen.MAIN to HomeLayout(6, listOf(face, tiles)), Screen.COVER to HomeLayout(5, listOf(tiles, face))),
        DockLayout(true).addFolder("Друзья", "s:app#chat").addToFolder(0, "a:a/.Phone@13"),
        mapOf(target to StudioLayout(listOf(StudioPin("a:a/.Phone@13", .1f, .8f)), true, true, true)),
    )

    @Test fun preservesScreenOrderFoldersProfilesAndStudioOptions() {
        val copy = HomeBackup.decode(original.encode())
        assertEquals(original, copy)
        assertEquals(1, copy.pinCount)
        assertEquals(setOf("music.owl" to false, face.file to true), copy.widgets)
        assertEquals(setOf(phone, "shortcut:pkg/chat", "linux:chat.desktop"), copy.apps)
    }

    @Test fun preservesStoreAndItsCopyAsDistinctShortcuts() {
        val store = "launcher:store"
        val copy = "copy:04123123-0000-0000-0000-000000000000:$store"
        val page = TilePage(listOf(AppTile(store), FolderTile("Tools", listOf(copy, phone))))
        val backup = HomeBackup(mapOf(Screen.MAIN to HomeLayout(6, listOf(page))), DockLayout(), emptyMap())
        val restored = HomeBackup.decode(backup.encode())
        assertEquals(backup, restored)
        assertEquals(setOf(store, copy, phone), restored.apps)
    }

    @Test fun refusesOtherLauncherActionsAndMalformedCopies() {
        val prefix = "copy:04123123-0000-0000-0000-000000000000:"
        for (key in listOf("launcher:settings", "launcher:store:extra", "${prefix}launcher:other", "copy:bad:launcher:store")) {
            val page = TilePage(listOf(AppTile(key)))
            val backup = HomeBackup(mapOf(Screen.MAIN to HomeLayout(6, listOf(page))), DockLayout(), emptyMap())
            assertThrows(IllegalArgumentException::class.java) { backup.encode() }
        }
    }

    @Test fun checksEnvelopeAndDigestBeforeOpening() {
        val text = original.encode().decodeToString()
        for (invalid in listOf(text.dropLast(1), text + "{}", text.replace("Чаты", "новое"),
            JSONObject(text).put("v", 2).toString(), "[".repeat(5000), "{}")) {
            assertThrows(InvalidHomeBackup::class.java) { HomeBackup.decode(invalid.toByteArray()) }
        }
        assertThrows(InvalidHomeBackup::class.java) { HomeBackup.decode(ByteArray(MAX_HOME_BACKUP + 1)) }
    }

    @Test fun validChecksumsDoNotMakeInvalidLayoutsAcceptable() {
        fun rejects(change: (JSONObject) -> Unit) {
            val root = JSONObject(original.encode().decodeToString())
            val data = root.getJSONObject("data")
            val body = JSONObject(data.getString("omlHome")).also(change).toString()
            data.put("omlHome", body).put("sha256", sha256Hex(body.toByteArray()))
            assertThrows(InvalidHomeBackup::class.java) { HomeBackup.decode(root.toString().toByteArray()) }
        }
        rejects { it.getJSONObject("home").getJSONArray("page").put(JSONObject()) }
        rejects { it.getJSONObject("home").remove("cover.columns") }
        rejects { it.getJSONObject("home").put("other.page", 1) }
        rejects {
            val home = it.getJSONObject("home")
            for ((pages, index) in listOf("page" to 1, "cover.page" to 0)) {
                home.getJSONArray(pages).getJSONObject(index).getJSONArray("tiles").getJSONObject(0).put("app", "launcher:store:extra")
            }
        }
        rejects { it.getJSONArray("studio").apply { put(get(0)) } }
        rejects { it.getJSONArray("studio").getJSONObject(0).put("screen", "unknown") }
        rejects { it.getJSONObject("dock").getJSONArray("items").getJSONObject(0).getJSONArray("keys").put("s:app#chat") }
    }

    @Test fun refusesUnrelatedFacesBadPathsAndInconsistentScreens() {
        fun rejects(copy: HomeBackup) {
            assertThrows(IllegalArgumentException::class.java) { copy.encode() }
        }
        rejects(original.copy(studio = mapOf(StudioTarget(Screen.COVER, "other.owl") to StudioLayout())))
        rejects(original.copy(screens = mapOf(Screen.MAIN to HomeLayout(6, listOf(FacePage("../leak.owl")))), studio = emptyMap()))
        rejects(original.copy(screens = original.screens + (Screen.COVER to HomeLayout(5, listOf(face)))))
        rejects(original.copy(screens = original.screens - Screen.MAIN))
    }

    @Test fun rejectsDuplicateAppsAndInvalidCells() {
        val more = listOf(AppTile(phone), AppTile("app:b/.B", Cell(2, 0, 1, 1)), AppTile("app:b/.B", Cell(7, 0, 1, 1)),
            WidgetTile("bad.owl", Cell(1, 0, 3, 999999)), FolderTile("empty", emptyList()))
        for (tile in more) {
            val layout = HomeLayout(6, listOf(face, TilePage(tiles.tiles + tile)))
            val copy = original.copy(screens = mapOf(Screen.MAIN to layout))
            assertThrows(IllegalArgumentException::class.java) { copy.encode() }
        }
    }

    @Test fun emptyLayoutsAreNotConfusedWithTruncatedInput() {
        val empty = HomeBackup(mapOf(Screen.MAIN to HomeLayout(6, emptyList())), DockLayout(), emptyMap())
        assertEquals(empty, HomeBackup.decode(empty.encode()))
    }

    @Test fun localWidthsApplyOnlyToTheCorrespondingMainGrid() {
        val wide = TilePage(listOf(AppTile("app:pkg/.News", Cell(8, 0, 1, 1)), WidgetTile("mail.owl", Cell(6, 1, 3, 2))))
        val main = HomeLayout(6, listOf(face, tiles, wide))
        val backup = original.copy(screens = mapOf(Screen.MAIN to main))
        val design = PageDesign(columns = 9, rows = 6)
        val style = Style().withPageDesign(2, design)
        val encoded = backup.encode(style)
        assertEquals(backup, HomeBackup.decode(encoded, style))
        assertThrows(InvalidHomeBackup::class.java) { HomeBackup.decode(encoded) }
        assertThrows(IllegalArgumentException::class.java) { backup.encode(Style().withPageDesign(1, design)) }
        assertThrows(IllegalArgumentException::class.java) { backup.encode(style.withPageDesign(2, design.copy(columns = 8))) }
        assertThrows(IllegalArgumentException::class.java) {
            backup.copy(screens = backup.screens + (Screen.COVER to main)).encode(style)
        }
    }
}
