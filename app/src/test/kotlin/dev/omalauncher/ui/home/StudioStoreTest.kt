package dev.omalauncher.ui.home

import dev.omalauncher.widgets.Screen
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

class StudioStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = File(folder.root, "studio")
    private val store get() = StudioStore(dir)
    private val target = StudioTarget(Screen.MAIN, "моё фото.owl")
    private val pin = StudioPin("a:pkg/.App@42", 0.13f, 0.87f)
    private val layout = StudioLayout(listOf(pin, StudioPin("s:app#chat", 1f, 0f, 56, 40, true)), snap = true)
    private val file get() = dir.listFiles()!!.single()

    @Test fun keepsOnlyOnePreviousLayoutAcrossRestartsAndSeparatesFacesAndScreens() = runBlocking {
        val empty = store.load(target)
        assertEquals(StudioRecord(), empty)
        assertFalse(dir.exists())
        val original = store.save(target, empty, layout)
        assertEquals(StudioLayout(), original.previous)
        assertEquals(original, store.load(target))
        assertEquals(empty, store.load(target.copy(screen = Screen.COVER)))
        assertEquals(empty, store.load(target.copy(file = "другая.owl")))
        val cleared = store.save(target, original, StudioLayout())
        assertEquals(layout, cleared.previous)
        assertEquals(cleared, store.save(target, cleared, cleared.current))
        val restored = store.save(target, cleared, cleared.previous!!)
        assertEquals(layout, restored.current)
        assertEquals(StudioLayout(), restored.previous)
        assertEquals(restored, store.load(target))
    }

    @Test fun versionOneLoadsBothLayoutsWithBarsOffWithoutRewritingTheFile() = runBlocking {
        val prior = layout.copy(pins = listOf(pin.copy(size = 48, mono = true)), snap = false)
        val base = store.save(target, StudioRecord(), prior)
        store.save(target, base, layout)
        val legacy = JSONObject(file.readText()).put("v", 1)
        legacy.getJSONObject("data").apply {
            getJSONObject("current").remove("dock")
            getJSONObject("previous").remove("dock")
            getJSONObject("current").remove("now")
            getJSONObject("previous").remove("now")
        }
        val bytes = legacy.toString().encodeToByteArray()
        file.writeBytes(bytes)
        val loaded = store.load(target)
        assertEquals(layout, loaded.current)
        assertEquals(prior, loaded.previous)
        assertEquals(loaded, store.save(target, loaded, loaded.current))
        assertArrayEquals(bytes, file.readBytes())
        val changed = store.save(target, loaded, loaded.current.copy(dock = true))
        assertEquals(3, JSONObject(file.readText()).getInt("v"))
        assertEquals(layout, changed.previous)
        assertEquals(layout.copy(dock = true), changed.current)
        assertEquals(changed, store.load(target))
        val restored = store.save(target, changed, changed.previous!!)
        assertEquals(layout, restored.current)
        assertEquals(changed.current, store.load(target).previous)
    }

    @Test fun versionTwoKeepsTheDockInBothSnapshotsAndOnlyUpgradesOnEdit() = runBlocking {
        val prior = StudioLayout(dock = true)
        val current = layout.copy(dock = true)
        val base = store.save(target, StudioRecord(), prior)
        store.save(target, base, current)
        val legacy = JSONObject(file.readText()).put("v", 2)
        legacy.getJSONObject("data").apply {
            getJSONObject("current").remove("now")
            getJSONObject("previous").remove("now")
        }
        val bytes = legacy.toString().encodeToByteArray()
        file.writeBytes(bytes)
        val loaded = store.load(target)
        assertEquals(current, loaded.current)
        assertEquals(prior, loaded.previous)
        assertEquals(loaded, store.save(target, loaded, current))
        assertArrayEquals(bytes, file.readBytes())
        val enabled = store.save(target, loaded, current.copy(now = true))
        assertEquals(3, JSONObject(file.readText()).getInt("v"))
        assertEquals(current, enabled.previous)
        assertEquals(current.copy(now = true), store.load(target).current)
        val restored = store.save(target, enabled, enabled.previous!!)
        assertEquals(current, restored.current)
        assertEquals(enabled.current, store.load(target).previous)
    }

    @Test fun nowWithoutPinsOrDockPersistsOnlyOnTheChosenScreenAndFace() = runBlocking {
        val nowOnly = StudioLayout(now = true)
        val saved = store.save(target, StudioRecord(), nowOnly)
        assertEquals(nowOnly, store.load(target).current)
        assertFalse(store.load(target.copy(screen = Screen.COVER)).current.now)
        assertFalse(store.load(target.copy(file = "other.owl")).current.now)
        val disabled = store.save(target, saved, StudioLayout())
        assertEquals(nowOnly, disabled.previous)
        assertEquals(disabled, store.load(target))
    }

    @Test fun dockWithoutPinsPersistsOnlyOnTheChosenScreenAndFace() = runBlocking {
        val dockOnly = StudioLayout(dock = true)
        val enabled = store.save(target, StudioRecord(), dockOnly)
        assertEquals(dockOnly, store.load(target).current)
        assertFalse(store.load(target.copy(screen = Screen.COVER)).current.dock)
        assertFalse(store.load(target.copy(file = "other.owl")).current.dock)
        val off = store.save(target, enabled, StudioLayout())
        assertEquals(dockOnly, off.previous)
        assertEquals(off, store.load(target))
    }

    @Test fun concurrentEditorsCannotReplaceEachOthersChanges() = runBlocking {
        val initial = store.load(target)
        val results = listOf(layout, layout.copy(snap = false)).map {
            async { runCatching { store.save(target, initial, it) } }
        }.awaitAll()
        assertEquals(1, results.count { it.exceptionOrNull() is StudioConflict })
        assertEquals(results.single { it.isSuccess }.getOrThrow(), store.load(target))
    }

    @Test fun allSupportedPinKindsFitWithMaximumLengthAndOneBackup() = runBlocking {
        val full = StudioLayout(List(MAX_STUDIO_PINS) { i ->
            StudioPin("${"alos"[i % 4]}:$i".padEnd(2048, '\u0001'), 0f, 1f, 24)
        })
        val original = store.save(target, StudioRecord(), full)
        val next = store.save(target, original, full.copy(snap = true))
        assertEquals(next, store.load(target))
        assertEquals(full, next.previous)
    }

    @Test fun invalidChangesNeverReplaceSavedData() = runBlocking {
        val original = store.save(target, StudioRecord(), layout)
        val invalid = listOf(
            pin.copy(key = "x:invalid"), pin.copy(key = "a:"), pin.copy(key = "s:" + "x".repeat(2047)),
            pin.copy(x = Float.NaN), pin.copy(y = Float.POSITIVE_INFINITY), pin.copy(x = -0.01f), pin.copy(y = 1.01f),
            pin.copy(size = 23), pin.copy(size = 57), pin.copy(opacity = 39), pin.copy(opacity = 101),
        ).map { listOf(it) } + listOf(listOf(pin, pin.copy(x = 0f)), List(MAX_STUDIO_PINS + 1) { pin.copy(key = "l:$it") })
        for (pins in invalid) {
            assertThrows(IOException::class.java) { runBlocking { store.save(target, original, StudioLayout(pins)) } }
        }
        assertEquals(original, store.load(target))
    }

    @Test fun rejectsSubstitutionCorruptionAndNewerVersionsWithoutResettingTheFile() = runBlocking {
        val original = store.save(target, StudioRecord(), layout)
        val text = file.readText()
        val malformed = JSONObject(text).apply {
            getJSONObject("data").getJSONObject("current").getJSONArray("pins").getJSONObject(0).put("size", "40")
        }
        val invalidDock = JSONObject(text).apply {
            getJSONObject("data").getJSONObject("previous").put("dock", "true")
        }
        val invalidNow = JSONObject(text).apply {
            getJSONObject("data").getJSONObject("previous").put("now", "true")
        }
        val missingNow = JSONObject(text).apply {
            getJSONObject("data").getJSONObject("current").remove("now")
        }
        for (bad in listOf("", "{", JSONObject(text).put("v", 4).toString(), malformed.toString(), invalidDock.toString(),
            invalidNow.toString(), missingNow.toString(),
            text.replace(target.file, "other.owl"), text.replace("main", "cover"))) {
            file.writeText(bad)
            assertThrows(IOException::class.java) { runBlocking { store.load(target) } }
            assertThrows(IOException::class.java) { runBlocking { store.save(target, original, StudioLayout()) } }
            assertEquals(bad, file.readText())
        }
    }

    @Test fun rejectsLinksAndDetectsReplacedOrDeletedFiles() = runBlocking {
        val initial = store.save(target, StudioRecord(), layout)
        val destination = file
        destination.appendText(" ")
        assertThrows(StudioConflict::class.java) { runBlocking { store.save(target, initial, StudioLayout()) } }
        val other = folder.newFile()
        destination.copyTo(other, overwrite = true)
        assertTrue(destination.delete())
        assertThrows(StudioConflict::class.java) { runBlocking { store.save(target, initial, StudioLayout()) } }
        Files.createSymbolicLink(destination.toPath(), other.toPath())
        assertThrows(IOException::class.java) { runBlocking { store.save(target, initial, StudioLayout()) } }
        assertTrue(Files.isSymbolicLink(destination.toPath()))
        assertTrue(other.readText().endsWith(" "))
    }

    @Test fun aLinkedStagingFileCannotRedirectTheAtomicWrite() = runBlocking {
        val initial = store.save(target, StudioRecord(), layout)
        val other = folder.newFile().apply { writeText("unchanged") }
        Files.createSymbolicLink(File(dir, ".${file.name}.tmp").toPath(), other.toPath())
        assertThrows(IOException::class.java) { runBlocking { store.save(target, initial, StudioLayout()) } }
        assertEquals("unchanged", other.readText())
        assertEquals(initial, store.load(target))
    }
}
