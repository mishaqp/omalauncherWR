package dev.omalauncher.ui.home

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DockStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val directory get() = File(folder.root, "dock")
    private val store get() = DockStore(directory)
    private val file get() = directory.listFiles()!!.single()
    private val layout = DockLayout(true).add("a:pkg/.App@2").addFolder("Фото", "o:мои фото.owl").addToFolder(1, "s:app#chat")

    @Test fun readingAnUnusedDockCreatesNothingAndSavingKeepsOnePriorLayout() = runBlocking {
        val empty = store.load()
        assertEquals(DockRecord(), empty)
        assertEquals(empty, store.save(empty, DockLayout()))
        assertFalse(directory.exists())
        val initial = store.save(empty, layout)
        assertNotNull(initial.revision)
        assertEquals(initial, store.load())
        val disabled = store.save(initial, layout.copy(enabled = false))
        assertEquals(layout, disabled.previous)
        assertEquals(layout.items, disabled.current.items)
        assertEquals(disabled, store.save(disabled, disabled.current))
        val restored = store.save(disabled, disabled.previous!!)
        assertEquals(disabled.current, restored.previous)
        assertEquals(layout, store.load().current)
    }

    @Test fun savedRecordDoesNotAliasMutableInputLists() = runBlocking {
        val keys = mutableListOf("l:app")
        val items = mutableListOf(DockItem("Apps", keys))
        val record = store.save(store.load(), DockLayout(true, items))
        keys.clear()
        items.clear()
        assertEquals(store.load(), record)
        assertEquals(listOf("l:app"), record.current.items.single().keys)
    }

    @Test fun competingEditorsCannotSilentlyOverwriteEachOther() = runBlocking {
        val base = store.save(store.load(), layout)
        val results = listOf(layout.remove(0), layout.remove(1)).map { next ->
            async { runCatching { store.save(base, next) } }
        }.awaitAll()
        assertEquals(1, results.count { it.exceptionOrNull() is DockConflict })
        assertEquals(results.single { it.isSuccess }.getOrThrow(), store.load())
    }

    @Test fun rejectsInvalidLayoutsWithoutChangingTheLastGoodRecord() = runBlocking {
        val base = store.save(store.load(), layout)
        val invalid = listOf(
            listOf(DockItem("", listOf("l:a", "l:b"))),
            listOf(DockItem("Bad", emptyList())),
            listOf(DockItem(" ", listOf("l:test"))),
            listOf(DockItem("Bad", listOf("invalid"))),
            listOf(DockItem("Bad", List(MAX_FOLDER_APPS + 1) { "l:$it" })),
            List(MAX_DOCK_ITEMS + 1) { DockItem("", listOf("l:$it")) },
            layout.items + DockItem("", listOf("s:app#chat")),
        )
        for (items in invalid) {
            assertThrows(IOException::class.java) { runBlocking { store.save(base, DockLayout(true, items)) } }
        }
        assertEquals(base, store.load())
    }

    @Test fun corruptOrNewerDocumentsAreNeverResetByAnEdit() = runBlocking {
        val initial = store.save(store.load(), layout)
        val original = file.readText()
        val malformed = JSONObject(original).apply {
            getJSONObject("data").getJSONObject("current").put("enabled", "true")
        }
        for (bad in listOf("", "{", original + "x", JSONObject(original).put("v", 2).toString(), malformed.toString())) {
            file.writeText(bad)
            assertThrows(IOException::class.java) { runBlocking { store.load() } }
            assertThrows(IOException::class.java) { runBlocking { store.save(initial, DockLayout()) } }
            assertEquals(bad, file.readText())
        }
    }

    @Test fun replacedAndMissingFilesInvalidateAnOlderEditor() = runBlocking {
        val initial = store.save(store.load(), layout)
        file.appendText(" ")
        assertThrows(DockConflict::class.java) { runBlocking { store.save(initial, DockLayout()) } }
        assertTrue(file.delete())
        assertThrows(DockConflict::class.java) { runBlocking { store.save(initial, DockLayout()) } }
        assertEquals(DockRecord(), store.load())
    }

    @Test fun linkedFilesCannotRedirectAReadOrWrite() = runBlocking {
        val initial = store.save(store.load(), layout)
        val target = file
        val other = folder.newFile().apply { writeText("unchanged") }
        val staging = File(directory, ".${target.name}.tmp")
        Files.createSymbolicLink(staging.toPath(), other.toPath())
        assertThrows(IOException::class.java) { runBlocking { store.save(initial, DockLayout()) } }
        assertEquals(initial, store.load())
        assertTrue(staging.delete())
        assertTrue(target.delete())
        Files.createSymbolicLink(target.toPath(), other.toPath())
        assertThrows(IOException::class.java) { runBlocking { store.load() } }
        assertThrows(IOException::class.java) { runBlocking { store.save(initial, DockLayout()) } }
        assertEquals("unchanged", other.readText())
    }
}
