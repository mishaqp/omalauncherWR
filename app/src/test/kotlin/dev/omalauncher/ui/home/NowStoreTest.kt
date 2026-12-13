package dev.omalauncher.ui.home

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NowStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val dir get() = File(folder.root, "now")
    private val store get() = NowStore(dir)
    private val city = NowCity("Томск", 56.4846, 84.9482)

    @Test fun noWritesNetworkOrCalendarByDefault() = runBlocking {
        val options = store.load()
        assertTrue(options.valid)
        assertFalse(options.home || options.calendar || options.weather)
        assertTrue(options.privateTitles)
        assertNull(options.city)
        assertEquals(options, store.save(options, options))
        assertFalse(dir.exists())
    }

    @Test fun cityAndPrivacyRoundTripAndRespectConflictingChanges() = runBlocking {
        val base = store.load()
        val saved = base.copy(home = true, calendar = true, privateTitles = false, weather = true, city = city)
        assertEquals(saved, store.save(base, saved))
        assertEquals(saved, store.load())
        assertThrows(NowConflict::class.java) { runBlocking { store.save(base, base.copy(home = true)) } }
        assertEquals(saved, store.load())
        val removed = saved.copy(weather = false, city = null)
        store.save(saved, removed)
        assertEquals(removed, store.load())
        assertFalse(dir.listFiles()!!.single().readText().contains(city.name))
    }

    @Test fun invalidSettingsCannotOverwriteTheLastGoodFile() = runBlocking {
        val base = store.save(store.load(), NowOptions(home = true))
        val bad = listOf(
            base.copy(date = false, alarm = false, battery = false),
            base.copy(weather = true),
            base.copy(city = city.copy(latitude = 91.0)),
            base.copy(city = city.copy(longitude = Double.NaN)),
            base.copy(city = city.copy(name = " ")),
            base.copy(city = city.copy(name = "A\nB")),
        )
        for (next in bad) {
            assertFalse(next.valid)
            assertThrows(IOException::class.java) { runBlocking { store.save(base, next) } }
            assertEquals(base, store.load())
        }
    }

    @Test fun unknownFormatsAndBrokenFlagsArePreservedWithoutEnablingSources() = runBlocking {
        val base = store.save(store.load(), NowOptions(home = true))
        val file = dir.listFiles()!!.single()
        val src = file.readText()
        val invalid = JSONObject(src).also { it.getJSONObject("data").put("calendar", "true") }
        for (changed in listOf(JSONObject(src).put("v", 2).toString(), invalid.toString(), src + "x", "x".repeat(9000))) {
            file.writeText(changed)
            assertThrows(IOException::class.java) { runBlocking { store.save(base, base.copy(calendar = true)) } }
            assertEquals(changed, file.readText())
        }
    }

    @Test fun refusesLinksAtBothReadAndWrite() = runBlocking {
        val base = store.save(store.load(), NowOptions(home = true))
        val file = dir.listFiles()!!.single()
        val other = folder.newFile()
        other.writeText(file.readText())
        val tmp = File(dir, "." + file.name + ".tmp")
        Files.createSymbolicLink(tmp.toPath(), other.toPath())
        assertThrows(IOException::class.java) { runBlocking { store.save(base, base.copy(calendar = true)) } }
        assertEquals(file.readText(), other.readText())
        assertTrue(file.delete())
        Files.createSymbolicLink(file.toPath(), other.toPath())
        assertThrows(IOException::class.java) { runBlocking { store.load() } }
        Unit
    }
}
