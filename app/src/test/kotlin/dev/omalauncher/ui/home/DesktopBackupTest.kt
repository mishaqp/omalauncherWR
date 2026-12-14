package dev.omalauncher.ui.home

import dev.omalauncher.storage.DesktopArchive
import dev.omalauncher.storage.DesktopSwap
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.FacePage
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.PANEL_WIDGET_HEADER
import dev.omalauncher.widgets.Screen
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopBackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val source by lazy { folder.newFolder() }
    private val page = "Тодзи.owl"
    private val target = StudioTarget(Screen.MAIN, page)
    private val desktop = HomeBackup(
        mapOf(Screen.MAIN to HomeLayout(6, listOf(FacePage(page)))),
        DockLayout(true, listOf(DockItem("", listOf("a:pkg/.Phone")))),
        mapOf(target to StudioLayout(now = true, dock = true)),
    )
    private val style = Style().with(Style.PAGE_TURN, "curl")
    private val options = NowOptions(home = true)
    private val gestures = DesktopGestures.encode(mapOf("gestures.swipe-up" to "system:recents"))
    private val photo = "widget-picked/$page/0123456789abcdef.webp"
    private fun File.put(key: String, data: String = key) = resolve(key).apply { parentFile?.mkdirs(); writeText(data) }

    private suspend fun export(): File {
        source.put("widgets/$page", """face "Toji" { meta { owl: 31 }; Text { text: "TOJI" } }""")
        source.put("widgets/assets/toji/Eclipse.gif")
        source.put("widget-state/$page.json", """{"v":1,"values":{"x":2,"photos":["picked:0123456789abcdef.webp"]}}""")
        source.put(photo)
        source.put("widget-picked/$page/2222222222222222.gif")
        source.put("widget-state/$page.secret")
        source.put("arch/root/.ssh/id_rsa")
        source.put("widgets/.inbox/command.req")
        source.put("widgets/assets/token.txt")
        source.put("widgets/.removed/old.owl")
        source.put("widgets/.preview/tile.png")
        val dir = folder.newFolder()
        DesktopBackup.capture(source, dir, desktop, style, options, gestures)
        return dir
    }

    @Test fun gestureDataCannotEnableRootOrReplaceSecurityPreferences() {
        val assignment = mapOf("gestures.swipe-up" to "system:recents")
        assertEquals(assignment, DesktopGestures.decode(gestures))
        for ((key, value) in listOf("root" to "true", "safe" to "false", "gestures.swipe-up" to "system:root")) {
            val forged = Versioned.write(1, JSONObject(assignment).put(key, value))
            assertThrows(IllegalArgumentException::class.java) { DesktopGestures.decode(forged) }
        }
    }

    @Test fun panelAndIconArePortableButPreviewAndItsStateAreTemporary() = runBlocking {
        val panel = "widgets/oml-dock-p2.owl"
        val icon = "widgets/assets/oml-icons/org.example.app.png"
        val scratch = "oml-preview-now-omltmp-01234abCDE.owl"
        val personal = "widgets/oml-preview-dock-backup.owl"
        source.put(personal, """strip "Mine" { meta { owl: 31 }; Text { text: "Backup" } }""")
        source.put(panel, """strip "Dock" { meta { owl: 31 }; Text { text: "Apps" } }""")
        source.put(icon)
        source.put("widgets/$scratch", "unfinished")
        source.put("widget-state/$scratch.json", "unfinished")
        val dir = export()
        assertTrue(dir.resolve(panel).isFile)
        assertTrue(dir.resolve(personal).isFile)
        assertTrue(dir.resolve(icon).isFile)
        assertFalse(dir.resolve("widgets/$scratch").exists())
        assertFalse(dir.resolve("widget-state/$scratch.json").exists())
        assertEquals(3, DesktopBackup.prepare(dir).media)
    }

    @Test fun widgetPanelsTransferWithoutASecondGridPlacement() = runBlocking {
        val slot = "oml-now-p1.owl"
        val body = """widget "Battery" { Text { text: 42 } }"""
        source.put("widgets/$slot", PANEL_WIDGET_HEADER + body)
        source.put("widget-state/$slot.json", """{"v":1,"values":{"compact":true}}""")
        val dir = export()
        val restored = DesktopBackup.prepare(dir)
        assertEquals(2, restored.widgets)
        assertEquals(PANEL_WIDGET_HEADER + body, dir.resolve("widgets/$slot").readText())
        assertTrue(dir.resolve("widget-state/$slot.json").isFile)
        val decoded = HomeFile.decode(Toml.parse(dir.resolve("home/layout.toml").readText()), 6)
        assertEquals(desktop.screens, decoded.screens)
        for (wrong in listOf(body, PANEL_WIDGET_HEADER + """widget { meta { owl: 24 }; Terminal { } }""")) {
            val invalid = export()
            invalid.put("widgets/$slot", wrong)
            assertThrows(Exception::class.java) { runBlocking { DesktopBackup.prepare(invalid) } }
        }
    }

    @Test fun transferToFreshInstallationRestoresLayoutPreferencesPhotosAndMedia() = runBlocking {
        val dir = export()
        assertFalse(dir.resolve("widget-state/$page.secret").exists())
        assertFalse(dir.resolve("arch").exists())
        assertFalse(dir.resolve("widget-picked/$page/2222222222222222.gif").exists())
        assertEquals(setOf(page, "assets"), dir.resolve("widgets").list()!!.toSet())
        assertFalse(dir.resolve("widgets/assets/token.txt").exists())
        val zip = ByteArrayOutputStream()
        DesktopArchive.write(dir, zip)
        val stage = folder.newFolder()
        DesktopArchive.read(zip.toByteArray().inputStream(), stage)
        val candidate = DesktopBackup.prepare(stage)
        assertEquals(1, candidate.pages)
        assertEquals(1, candidate.widgets)
        assertEquals(2, candidate.media)
        val live = folder.newFolder()
        var saved = ""
        val swap = DesktopSwap(live, folder.newFolder(), { saved }) { saved = it }
        candidate.queue(swap)
        assertEquals(true, swap.start())
        assertEquals(gestures, saved)
        assertTrue(live.resolve(photo).isFile)
        assertTrue(live.resolve("widgets/assets/toji/Eclipse.gif").isFile)
        assertTrue(live.resolve("style/style.toml").readText().contains("curl"))
        assertTrue(live.resolve("widget-state/$page.json").isFile)
        assertEquals(options, NowStore(live.resolve("oml-now")).load())
        assertEquals(desktop.dock, DockStore(live.resolve("oml-dock")).load().current)
        assertEquals(desktop.studio[target], StudioStore(live.resolve("oml-studio")).load(target).current)
        val decoded = HomeFile.decode(Toml.parse(live.resolve("home/layout.toml").readText()), 6)
        assertEquals(desktop.screens, decoded.screens)
    }

    @Test fun verifiedZipCannotSmuggleSettingsSecretsOrScriptsOutsideOwl() = runBlocking {
        for (bad in listOf("widget-state/$page.secret", "arch/run", "oml-dock/dock.json",
            "widgets/.inbox/x.req", "widgets/assets/payload.sh", "widget-state/unknown.owl.json", "widgets/other.owl")) {
            val stage = export()
            stage.put(bad)
            assertThrows(Exception::class.java) { runBlocking { DesktopBackup.prepare(stage) } }
        }
    }

    @Test fun incompleteOrInvalidWidgetCannotReplaceTheLiveDesktop() = runBlocking {
        for (bad in listOf(null, "unclosed {", """widget "wrong kind" { Text { text: "test" } }""")) {
            val stage = export()
            if (bad == null) stage.resolve("widgets/$page").delete() else stage.put("widgets/$page", bad)
            assertThrows(Exception::class.java) { runBlocking { DesktopBackup.prepare(stage) } }
        }
    }

    @Test fun backupDoesNotFollowLinksToOtherAppData() = runBlocking {
        val sensitive = source.put("arch/secret")
        source.resolve("widgets").mkdirs()
        Files.createSymbolicLink(source.resolve("widgets/leak.owl").toPath(), sensitive.toPath())
        val dir = export()
        assertFalse(dir.resolve("widgets/leak.owl").exists())
    }

    @Test fun missingOrEmptyPickedPhotoDoesNotProduceASilentPartialBackup() {
        for (remove in listOf(true, false)) {
            val stage = runBlocking { export() }
            for (tree in listOf(stage, source)) {
                if (remove) tree.resolve(photo).delete() else tree.resolve(photo).writeBytes(byteArrayOf())
            }
            assertThrows(MissingDesktopPhoto::class.java) {
                runBlocking { DesktopBackup.capture(source, folder.newFolder(), desktop, style, options, gestures) }
            }
            assertThrows(MissingDesktopPhoto::class.java) { runBlocking { DesktopBackup.prepare(stage) } }
        }
    }

    @Test fun photosMustBelongToTheStateOfTheirOwnWidget() {
        val stage = runBlocking { export() }
        stage.put("widget-picked/$page/5555555555555555.webp")
        assertThrows(Exception::class.java) { runBlocking { DesktopBackup.prepare(stage) } }
    }

    @Test fun plainTextStartingWithPickedIsNotATransferPath() = runBlocking {
        val dir = export()
        dir.put("widget-state/$page.json", """{"v":1,"values":{"x":"picked:../other","bg":"picked:0123456789abcdef.webp"}}""")
        assertEquals(2, DesktopBackup.prepare(dir).media)
    }

    @Test fun twoWidgetsCannotUseTheSamePhotoFromAnotherWidgetsStorage() {
        val stage = runBlocking { export() }
        stage.put("widgets/other.owl", """panel "Menu" { meta { owl: 31 }; Text { text: "Menu" } }""")
        stage.put("widget-state/other.owl.json", """{"v":1,"values":{"bg":"picked:0123456789abcdef.webp"}}""")
        val error = assertThrows(MissingDesktopPhoto::class.java) { runBlocking { DesktopBackup.prepare(stage) } }
        assertEquals("other.owl", error.widget)
    }

    @Test fun invalidOwlReportsTheAffectedFile() {
        val stage = runBlocking { export() }
        stage.put("widgets/$page", """face "Broken" {""")
        val error = assertThrows(BrokenDesktopWidget::class.java) { runBlocking { DesktopBackup.prepare(stage) } }
        assertEquals(page, error.widget)
    }

    @Test fun reviewMatchesProfilesAndShortcutsAcrossPagesDockStudioAndGestures() = runBlocking {
        val dir = export()
        val folder = FolderTile("Tools", listOf("app:pkg/.Phone", "app:pkg/.Phone@13", "shortcut:pkg/#13#chat:1"))
        val screens = mapOf(Screen.MAIN to HomeLayout(6, listOf(FacePage(page), TilePage(listOf(folder)))))
        val dock = DockLayout(true, listOf(DockItem("Pinned", listOf("a:pkg/.Phone@13", "l:term.desktop", "o:test.owl"))))
        val studio = mapOf(target to StudioLayout(pins = listOf(StudioPin("a:other/.Main", 0.3f, 0.8f))))
        dir.resolve("home.json").writeBytes(HomeBackup(screens, dock, studio).encode())
        val action = GestureAction.App("a:camera/.Main").stored()
        dir.put("gestures.json", DesktopGestures.encode(mapOf("gestures.swipe-up" to action)))
        dir.put("widgets/test.owl", """app "Test" { meta { owl: 31 }; source r = cmd('date'); Text { text: r } }""")
        val review = DesktopBackup.prepare(dir).review
        assertEquals(2, review.folders)
        assertEquals(1, review.dock)
        assertEquals(1, review.pins)
        assertEquals(listOf("test.owl"), review.linux)
        assertEquals(
            listOf("a:camera/.Main", "a:other/.Main", "a:pkg/.Phone@13", "s:pkg/#13#chat:1"),
            review.missing(setOf("pkg/.Phone"), setOf("pkg/##chat:1"), setOf("term.desktop")),
        )
        assertTrue(review.missing(
            setOf("pkg/.Phone", "pkg/.Phone@13", "camera/.Main", "other/.Main"),
            setOf("pkg/#13#chat:1"), setOf("term.desktop"),
        ).isEmpty())
    }

    @Test fun onlyDockAndStudioCanFollowARenamedActivityInTheSameProfile() {
        val pinned = listOf("a:pkg/.Old", "a:pkg/.Old@4", "a:pkg/.Old@7", "a:pkg/.Old@9")
        val dock = DockLayout(true, listOf(DockItem("Pinned", pinned)))
        val pin = StudioPin("a:music/.Old", 0.4f, 0.6f)
        val home = desktop.copy(dock = dock, studio = mapOf(target to StudioLayout(pins = listOf(pin))))
        val gesture = GestureAction.App("a:pkg/.Old@9").stored()
        val review = DesktopReview(home, mapOf("gestures.swipe-up" to gesture), emptySet(), emptyList())
        val installed = setOf("pkg/.New", "pkg/.New@4", "pkg/.New@9", "music/.New")
        assertEquals(listOf("a:pkg/.Old@7", "a:pkg/.Old@9"), review.missing(installed, emptySet(), emptySet()))
    }
}
