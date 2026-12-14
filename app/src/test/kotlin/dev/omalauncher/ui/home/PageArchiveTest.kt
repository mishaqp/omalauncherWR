package dev.omalauncher.ui.home

import dev.omalauncher.storage.DesktopSwap
import dev.omalauncher.theme.DesktopStyle
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.theme.withPageDesign
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PageArchiveTest {
    @get:Rule val folder = TemporaryFolder()
    private val files by lazy { folder.newFolder() }
    private val photo = byteArrayOf(-1, -40, -1, -32, 0, 16, 74, 70, 73, 70, 0, -1, -39)
    private val token by lazy { PageWallpapers.save(files) { it.write(photo) } }
    private val other by lazy { PageWallpapers.save(files) { it.write(photo.copyOf().apply { this[10] = 4 }) } }
    private val id = "04123123-0000-0000-0000-000000000000"
    private val tiles = TilePage(listOf(
        AppTile("copy:$id:app:pkg/.Phone@123", Cell(0, 1, 1, 1)),
        FolderTile("Чаты", listOf("shortcut:pkg/#123#secret", "linux:foot", "owl:clock.owl"), Cell(1, 1, 1, 1)),
        AndroidWidgetTile("native:$id", "example.widget/.Weather", 123, Cell(2, 1, 2, 2)),
        WidgetTile("Часы.owl", Cell(0, 2, 2, 2)),
    ))

    private fun archive(design: PageDesign = PageDesign(), page: TilePage = tiles): Map<String, ByteArray> {
        val out = ByteArrayOutputStream()
        PageArchive(2, design, page, 6, 8).write(files, out)
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(out.toByteArray().inputStream()).use { input ->
            while (true) entries[(input.nextEntry ?: break).name] = input.readBytes()
        }
        return entries
    }

    @Test fun onlyThisPageAndItsPictureLeaveThePhone() {
        assertEquals(sha256Hex(photo), token)
        assertNotEquals(token, other)
        files.resolve("widgets").mkdir()
        files.resolve("widgets/Часы.owl").writeText("secret")
        val zip = archive(PageDesign("Дом", token, 6, 8, prompt = false, dock = true))
        assertEquals(setOf("page.json", "wallpaper.jpg"), zip.keys)
        assertArrayEquals(photo, zip.getValue("wallpaper.jpg"))
        val text = zip.getValue("page.json").decodeToString()
        assertFalse(listOf(id, "secret", "123", "profile", "appWidgetId", other).any { it in text.replace(token, "") })
        val data = Versioned.read(text, 1) as JSONObject
        assertEquals(2, data.getInt("page"))
        assertEquals("Дом", data.getJSONObject("style").getString("name"))
        assertFalse(data.getJSONObject("style").getBoolean("prompt"))
        val layout = data.getJSONArray("tiles")
        assertEquals(4, layout.length())
        assertEquals("app:pkg/.Phone", layout.getJSONObject(0).getString("app"))
        assertEquals("shortcut:pkg", layout.getJSONObject(1).getJSONArray("apps").getString(0))
        assertEquals("example.widget/.Weather", layout.getJSONObject(2).getString("provider"))
        assertEquals(2, layout.getJSONObject(2).getInt("w"))
        assertEquals("Часы.owl", layout.getJSONObject(3).getString("widget"))
        assertEquals(setOf("page.json"), archive().keys)
    }

    @Test fun exportsStoreWithoutLocalCopyIdsAndRejectsOtherLauncherActions() {
        val store = "launcher:store"
        val page = TilePage(listOf(AppTile(store), FolderTile("Tools", listOf("copy:$id:$store", "linux:foot"))))
        val text = archive(page = page).getValue("page.json").decodeToString()
        val layout = (Versioned.read(text, 1) as JSONObject).getJSONArray("tiles")
        assertEquals(store, layout.getJSONObject(0).getString("app"))
        assertEquals(store, layout.getJSONObject(1).getJSONArray("apps").getString(0))
        assertFalse(id in text)
        for (key in listOf("launcher:settings", "launcher:store:extra", "copy:$id:launcher:other", "copy:bad:$store")) {
            assertThrows(IllegalArgumentException::class.java) { archive(page = TilePage(listOf(AppTile(key)))) }
        }
    }

    @Test fun rejectsTraversalLinksCorruptionAndExcessiveSizes() {
        for (invalid in listOf("../secret", token.uppercase(), "f".repeat(64))) {
            assertThrows(Exception::class.java) { archive(PageDesign(wallpaper = invalid)) }
        }
        for (invalid in listOf(WidgetTile("../key.owl"), AppTile("mailto:secret"), AppTile("linux:../../secret"))) {
            assertThrows(Exception::class.java) { archive(page = TilePage(listOf(invalid))) }
        }
        assertThrows(Exception::class.java) { archive(page = TilePage(List(513) { tiles.tiles.first() })) }
        val picture = files.resolve(PageWallpapers.path(token))
        picture.writeBytes(PageWallpapers.read(files, other))
        assertThrows(Exception::class.java) { archive(PageDesign(wallpaper = token)) }
        RandomAccessFile(picture, "rw").use { it.setLength(6L * 1024 * 1024 + 1) }
        assertThrows(Exception::class.java) { PageWallpapers.read(files, token) }
        assertTrue(picture.delete())
        val private = folder.newFile().also { it.writeBytes(photo) }
        Files.createSymbolicLink(picture.toPath(), private.toPath())
        assertThrows(Exception::class.java) { archive(PageDesign(wallpaper = token)) }
    }

    @Test fun failedPicksLeavePreviousPhotoIntactAndNoTempFiles() {
        assertEquals(token, PageWallpapers.save(files) { it.write(photo) })
        assertThrows(Exception::class.java) { PageWallpapers.save(files) { it.write(1) } }
        assertThrows(Exception::class.java) { PageWallpapers.save(files) { throw IllegalStateException() } }
        assertArrayEquals(photo, PageWallpapers.read(files, token))
        assertEquals(listOf("$token.jpg"), files.resolve(PageWallpapers.DIR).list()!!.toList())
    }

    @Test fun cleanupKeepsLiveAndUndoImagesRecentDraftsAndUnrelatedFiles() {
        val current = Style().withPageDesign(1, PageDesign(wallpaper = token))
        val undo = Style().withPageDesign(2, PageDesign(wallpaper = other))
        val dropped = PageWallpapers.save(files) { it.write(photo.copyOf().apply { this[10] = 5 }) }
        val recent = PageWallpapers.save(files) { it.write(photo.copyOf().apply { this[10] = 6 }) }
        val unrelated = files.resolve(PageWallpapers.DIR).resolve("other.jpg").apply { writeBytes(photo) }
        for (old in listOf(token, other, dropped).map { files.resolve(PageWallpapers.path(it)) } + unrelated) {
            assertTrue(old.setLastModified(1L))
        }
        val keep = PageWallpapers.tokens(current[Style.PAGE_DESIGNS]) + PageWallpapers.tokens(undo[Style.PAGE_DESIGNS])
        PageWallpapers.prune(files, keep)
        assertTrue(unrelated.isFile)
        assertFalse(files.resolve(PageWallpapers.path(dropped)).exists())
        for (kept in listOf(token, other, recent)) assertTrue(files.resolve(PageWallpapers.path(kept)).isFile)
    }

    private suspend fun desktop(): File {
        val page = TilePage(listOf(AppTile("app:pkg/.Phone", Cell(0, 0, 1, 1))))
        val wide = TilePage(listOf(AppTile("app:chat/.Inbox", Cell(8, 0, 1, 1))))
        val home = HomeBackup(mapOf(Screen.MAIN to HomeLayout(6, listOf(page, wide))), DockLayout(), emptyMap())
        val original = Style().withPageDesign(3, PageDesign("Wide", token, 9, 6, now = false)).with(Style.HOME_PAGE, 3)
        val style = home.desktopStyle(original, listOf(1, 3))
        return folder.newFolder().also {
            DesktopBackup.capture(files, it, home, style, NowOptions(), DesktopGestures.encode(emptyMap()))
        }
    }

    @Test fun fullBackupTransfersOnlySavedPicturesAndRejectsTampering() = runBlocking {
        val spare = PageWallpapers.path(other)
        val stage = desktop()
        assertFalse(stage.resolve(spare).exists())
        val target = folder.newFolder()
        val original = PageWallpapers.read(files, other)
        PageWallpapers.save(target) { it.write(original) }
        val swap = DesktopSwap(target, folder.newFolder(), { "" }) { }
        DesktopBackup.prepare(stage).queue(swap)
        assertEquals(true, swap.start())
        assertArrayEquals(photo, PageWallpapers.read(target, token))
        val style = DesktopStyle.validate(target)
        assertEquals(2, style[Style.HOME_PAGE])
        assertEquals(PageDesign("Wide", token, 9, 6, now = false), style.pageDesign(2))
        assertEquals(PageDesign(), style.pageDesign(3))
        val restored = HomeFile.decode(Toml.parse(target.resolve("home/layout.toml").readText()), 6)
        assertEquals(8, (restored.layout.pages[1] as TilePage).tiles.single().cell?.x)
        assertFalse(target.resolve(spare).exists())
        swap.undo()
        assertEquals(true, swap.start())
        assertArrayEquals(original, PageWallpapers.read(target, other))
        assertFalse(target.resolve(PageWallpapers.path(token)).exists())
        val bad = desktop()
        bad.resolve(spare).writeBytes(PageWallpapers.read(files, other))
        assertThrows(Exception::class.java) { runBlocking { DesktopBackup.prepare(bad) } }
        bad.resolve(spare).delete()
        val picture = bad.resolve(PageWallpapers.path(token))
        picture.writeBytes(PageWallpapers.read(files, other))
        assertThrows(Exception::class.java) { runBlocking { DesktopBackup.prepare(bad) } }
        assertTrue(picture.delete())
        assertThrows(Exception::class.java) { runBlocking { DesktopBackup.prepare(bad) } }
        assertFalse(picture.isFile)
    }
}
