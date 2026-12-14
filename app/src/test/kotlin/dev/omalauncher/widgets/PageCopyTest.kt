package dev.omalauncher.widgets

import dev.omalauncher.appwidgets.WidgetBindings
import dev.omalauncher.ui.home.DesktopReview
import dev.omalauncher.ui.home.DockLayout
import dev.omalauncher.ui.home.HomeBackup
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.sha256Hex
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PageCopyTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = folder.root
    private val work = Shortcut("app:pkg/.Phone@13", 3, "Phone", profile = 13L)
    private val chat = Shortcut("shortcut:pkg/#13#chat:1", 3, "Chat", profile = 13L)

    @Test fun independentFolderAndItsMembersKeepTheirTargetsWhenCopiedAgain() {
        val original = Folder("folder:1", 3, listOf(work, chat).map { it.copy(folder = "folder:1") }, "Contacts")
        val copy = original.pageCopy(5) as Folder
        val second = copy.pageCopy(6) as Folder
        assertEquals(9, listOf(original, copy, second).flatMap { item -> item.apps.map { it.key } + item.key }.distinct().size)
        for (item in listOf(copy, second)) {
            assertEquals(original.name, item.name)
            assertEquals(original.apps, item.apps.map {
                assertEquals(item.page, it.page)
                assertEquals(item.key, it.folder)
                it.copy(key = shortcutTarget(it.key), folder = original.key, page = original.page)
            })
        }
        assertFalse(second.apps.toMutableList().pinIfAbsent(work, Screen.MAIN))
    }

    @Test fun storeCopiesStillOpenTheBuiltInStoreAndNeedNoInstalledApp() {
        val store = Shortcut("launcher:store", 1, "Store")
        val copy = store.pageCopy(2).pageCopy(3) as Shortcut
        assertTrue(copy.isStore)
        assertFalse(copy.copy(key = copy.key + ":extra").isStore)
        assertFalse(mutableListOf(copy).pinIfAbsent(store, Screen.MAIN))
        val pages = listOf(store, copy).map { TilePage(listOf(AppTile(it.key))) }
        val home = HomeBackup(mapOf(Screen.MAIN to HomeLayout(6, pages)), DockLayout(), emptyMap())
        val review = DesktopReview(HomeBackup.decode(home.encode()), emptyMap(), emptySet(), emptyList())
        assertTrue(review.missing(emptySet(), emptySet(), emptySet()).isEmpty())
    }

    @Test fun backupKeepsBothPinsButChecksAvailabilityOfOneProfileTarget() {
        val copy = work.pageCopy(5)
        val pages = listOf(work, copy).map { TilePage(listOf(AppTile(it.key))) }
        val home = HomeBackup(mapOf(Screen.MAIN to HomeLayout(6, pages)), DockLayout(), emptyMap())
        val restored = HomeBackup.decode(home.encode())
        assertEquals(home, restored)
        val review = DesktopReview(restored, emptyMap(), emptySet(), emptyList())
        assertEquals(listOf("a:pkg/.Phone@13"), review.missing(setOf("pkg/.Phone"), emptySet(), emptySet()))
        assertTrue(review.missing(setOf("pkg/.Phone@13"), emptySet(), emptySet()).isEmpty())
    }

    @Test fun nativeCopyKeepsSizeAndProfileAndCannotUseTheOriginalBinding() {
        val original = AndroidWidgetItem("native:12345678-1234-1234-1234-123456789abc", "pkg/.Clock", 13L, 3, 5 to 2, 2 to 1)
        val store = WidgetBindings(dir.resolve("ids.json"))
        store.begin(original, 42)
        store.finish()
        store.consume()
        val copy = original.pageCopy(5) as AndroidWidgetItem
        assertTrue(copy.valid())
        assertEquals(original.copy(key = copy.key, page = 5), copy)
        assertNull(store.id(copy))
        assertEquals(42, store.id(original))
        assertEquals(setOf(42), store.ids)
    }

    @Test fun duplicatedCellsKeepTheirOwnScreenCoordinatesEvenWhenSplitAcrossOtherPages() {
        val copies = listOf(work, chat).associate { it.key to it.pageCopy(4) }
        val a = copies.getValue(work.key).key
        val b = copies.getValue(chat.key).key
        val left = Cell(1, 2, 1, 1)
        val right = Cell(4, 2, 1, 1)
        val main = copyPositions(mapOf(3 to listOf(work, chat)), copies) { if (it == work.key) left else right }!!
        assertEquals(GridPosition(4, left, false), main[a])
        assertEquals(GridPosition(4, right, false), main[b])
        val cover = copyPositions(mapOf(1 to listOf(chat), 6 to listOf(work)), copies) { left }!!
        assertEquals(GridPosition(7, left, false), cover[b])
        assertEquals(GridPosition(8, left, false), cover[a])
        assertNull(copyPositions(mapOf(Int.MAX_VALUE to listOf(work, chat)), copies) { left })
        assertNull(copyPositions(mapOf(3 to listOf(work)), copies) { left })
    }

    private fun widget(name: String, kind: OwlKind = OwlKind.Widget): WidgetSpec {
        val file = dir.resolve("$name.owl").apply { writeText(name) }
        return WidgetSpec(file, name, 1, 0, null, stamp = file.lastModified(), kind = kind)
    }

    @Test fun importedCopiesStayRestrictedEvenWhenCopiedAgain() {
        val original = WidgetItem(widget("clock"))
        val copy = original.pageCopy(1, ownWidget = false) as WidgetItem
        assertTrue(copy.key.startsWith("shared-"))
        assertTrue(copy.pageCopy(2, ownWidget = true).key.startsWith("shared-"))
        assertFalse(original.pageCopy(2, ownWidget = true).key.startsWith("shared-"))
    }

    @Test fun addingMoreThanTheSupportedPageCountIsRejectedBeforeCopying() {
        val pages = (1..128).associateWith { listOf<HomeItem>(if (it == 3) work else work.copy(key = "item-$it", page = it)) }
        assertNull(copyPositions(pages, mapOf(work.key to work.pageCopy(3))) { null })
    }

    @Test fun owlCopiesStartWithTheirOwnFileAndNoSavedState() {
        val original = widget("clock", OwlKind.Face)
        val copy = (WidgetItem(original).pageCopy(0) as WidgetItem).spec
        dir.resolve("clock.owl.secret").writeText("secret")
        val files = PageWidgetFiles(dir, mapOf(original to copy))
        assertTrue(files.prepare())
        assertFalse(copy.file.exists())
        assertTrue(files.install(mapOf("clock.owl" to sha256Hex(original.file.readBytes()))))
        files.discard()
        assertTrue(copy.isFace)
        assertEquals("clock", copy.file.readText())
        copy.file.writeText("edited")
        assertEquals("clock", original.file.readText())
        assertEquals(setOf("clock.owl", "clock.owl.secret", copy.file.name), dir.list()!!.toSet())
    }

    @Test fun existingDestinationOrStaleSourceCannotPublishHalfAPage() {
        val sources = listOf(widget("clock"), widget("news"))
        val copies = sources.associateWith { (WidgetItem(it).pageCopy(2) as WidgetItem).spec }
        val hashes = sources.associate { it.file.name to sha256Hex(it.file.readBytes()) }
        val files = PageWidgetFiles(dir, copies)
        assertTrue(files.prepare())
        copies.values.last().file.writeText("occupied")
        assertFalse(files.install(hashes))
        files.discard()
        assertFalse(copies.values.first().file.exists())
        assertEquals("occupied", copies.values.last().file.readText())
        assertEquals(3, dir.list()!!.size)
        val stale = PageWidgetFiles(dir, copies)
        assertTrue(stale.prepare())
        val last = sources.last()
        assertTrue(last.file.setLastModified(last.stamp + 5000))
        assertFalse(stale.install(hashes))
        stale.discard()
        assertEquals(3, dir.list()!!.size)
    }

    @Test fun stagedBytesMustMatchTheCompiledFileAndMustNotFollowSymlinks() {
        val original = widget("clock")
        val copy = (WidgetItem(original).pageCopy(2) as WidgetItem).spec
        val files = PageWidgetFiles(dir, mapOf(original to copy))
        assertTrue(files.prepare())
        assertFalse(files.install(mapOf("clock.owl" to "different")))
        files.discard()
        assertTrue(original.file.delete())
        Files.createSymbolicLink(original.file.toPath(), folder.newFile().toPath())
        assertFalse(files.prepare())
        assertFalse(copy.file.exists())
    }
}
