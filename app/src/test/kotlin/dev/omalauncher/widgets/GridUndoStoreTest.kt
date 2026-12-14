package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GridUndoStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "home/grid-undo") }
    private val store get() = GridUndoStore(file)
    private val face = FacePage("Ночь.owl")
    private val app = AppTile("app:pkg/.Phone@10", Cell(0, 0, 1, 1))
    private val native = AndroidWidgetTile(
        "native:12345678-0000-0000-0000-000000000001", "pkg/.Clock", Long.MAX_VALUE, Cell(0, 1, 3, 2),
    )
    private val group = FolderTile("Чаты", listOf("app:pkg/.Main", "linux:chat.desktop"), Cell(2, 0, 1, 1))
    private val page = TilePage(listOf(app, group, native, WidgetTile("notes.owl")))
    private val before = GridSnapshot(
        mapOf(
            Screen.MAIN to HomeLayout(6, listOf(face, page)),
            Screen.COVER to HomeLayout(6, listOf(page, face)),
            Screen.UNFOLDED to HomeLayout(12, listOf(face, page)),
        ), 0,
    )
    private val after = GridSnapshot(before.screens.mapValues { (screen, layout) ->
        if (screen.ownColumns) layout else layout.copy(columns = 8)
    }, 11)

    @Test fun reloadsOneExactStepRegardlessOfScreenMapOrder() {
        assertNull(store.load(before))
        store.save(before, after)
        assertNull(store.load(before))
        assertEquals(before, store.load(after.copy(screens = after.screens.toList().reversed().toMap())))
        val next = after.copy(rows = 14)
        store.save(after, next)
        assertNull(store.load(after))
        assertEquals(after, store.load(next))
        store.clear()
        store.clear()
        assertNull(store.load(next))
    }

    @Test fun distinguishesNoPagesFromEmptyTilePagesAndFaceOnlyScreens() {
        for (pages in listOf(emptyList(), listOf(face), listOf(TilePage(emptyList()), face, TilePage(emptyList())))) {
            val original = GridSnapshot(mapOf(Screen.MAIN to HomeLayout(4, pages)), 20)
            val target = original.copy(rows = 0)
            store.save(original, target)
            assertEquals(original, store.load(target))
            assertNull(store.load(GridSnapshot(mapOf(Screen.MAIN to HomeLayout(4, pages + TilePage(emptyList()))), 0)))
        }
    }

    @Test fun sparsePageNumbersAndImplicitWidgetPositionsSurviveAndGuardUndo() {
        val source = before.copy(
            pageIds = before.pageIds + (Screen.MAIN to listOf(-7, 9)) + (Screen.COVER to listOf(0, 6)),
            implicit = mapOf(Screen.MAIN to setOf("notes.owl", face.file), Screen.COVER to setOf(face.file)),
        )
        val target = after.copy(
            pageIds = source.pageIds,
            implicit = mapOf(Screen.MAIN to setOf(face.file, "notes.owl")),
        )
        store.save(source, target)
        assertEquals(source, store.load(target.copy(implicit = mapOf(Screen.MAIN to setOf("notes.owl", face.file)))))
        assertNull(store.load(target.copy(pageIds = source.pageIds + (Screen.MAIN to listOf(-7, 10)))))
        assertNull(store.load(target.copy(implicit = source.implicit)))
        assertNull(store.load(target.copy(implicit = emptyMap())))
        val reordered = source.copy(
            pageIds = source.pageIds.toList().reversed().toMap(),
            implicit = source.implicit.toList().reversed().toMap(),
        )
        val saved = file.readBytes()
        store.save(reordered, target)
        assertArrayEquals(saved, file.readBytes())
    }

    @Test fun rejectsIncompleteOrAmbiguousPageAndWidgetMetadata() {
        for (ids in listOf(listOf(0), listOf(3, 3), listOf(4, -1), listOf(-1, 0, 1))) {
            assertThrows(IOException::class.java) {
                store.save(before.copy(pageIds = before.pageIds + (Screen.MAIN to ids)), after)
            }
        }
        assertThrows(IOException::class.java) { store.save(before, after.copy(pageIds = after.pageIds - Screen.COVER)) }
        for (name in listOf("missing.owl", native.key, app.app)) {
            assertThrows(IOException::class.java) {
                store.save(before.copy(implicit = mapOf(Screen.MAIN to setOf(name))), after)
            }
        }
        val main = GridSnapshot(mapOf(Screen.MAIN to before.screens.getValue(Screen.MAIN)), 0)
        assertThrows(IOException::class.java) { store.save(main, main.copy(implicit = mapOf(Screen.COVER to setOf(face.file)))) }
    }

    @Test fun stalePositionsRowsProfilesOrOtherScreensHideUndo() {
        store.save(before, after)
        fun changed(screen: Screen, tiles: List<Tile>) = after.copy(
            screens = after.screens + (screen to after.screens.getValue(screen).copy(pages = listOf(face, TilePage(tiles)))),
        )
        assertNull(store.load(after.copy(rows = 0)))
        assertNull(store.load(after.copy(screens = after.screens - Screen.COVER, pageIds = after.pageIds - Screen.COVER)))
        assertNull(store.load(changed(Screen.UNFOLDED, page.tiles.reversed())))
        assertNull(store.load(changed(Screen.MAIN, page.tiles.map { if (it == app) app.copy(cell = Cell(1, 0, 1, 1)) else it })))
        assertNull(store.load(changed(Screen.MAIN, page.tiles.map { if (it == native) native.copy(profile = 1) else it })))
        assertEquals(before, store.load(after))
    }

    @Test fun corruptedOversizedAndUnsupportedRecordsNeverOfferUndo() {
        store.save(before, after)
        val text = file.readText()
        for (broken in listOf("", text.dropLast(1), text + "x", text.replace("Чаты", "новое"), "x".repeat(3 * 1024 * 1024))) {
            file.writeText(broken)
            assertNull(store.load(after))
        }
        val body = text.substringAfter('\n')
        for (invalid in listOf(body.replace("rows = 0", "rows = 2"), body.replace("columns = 6", "columns = 100"),
            body.replace("pkg/.Clock", "invalid"), body.replace("pkg/.Clock", "pkg/.Other"),
            body.replaceBefore('\n', "OML-grid-undo-v2"))) {
            assertNotEquals(body, invalid)
            file.writeText(sha256Hex(invalid.encodeToByteArray()) + "\n" + invalid)
            assertNull(store.load(after))
        }
    }

    @Test fun aFailedSaveLeavesTheLastGoodRecordUsable() {
        store.save(before, after)
        assertThrows(IOException::class.java) { store.save(before.copy(rows = 3), after) }
        assertThrows(IOException::class.java) { store.save(before, after.copy(screens = emptyMap())) }
        assertThrows(IOException::class.java) { store.save(before, after.copy(screens = after.screens - Screen.COVER)) }
        assertThrows(IOException::class.java) { GridUndoStore(file.resolve("bad")).save(before, after) }
        assertEquals(before, store.load(after))
    }
}
