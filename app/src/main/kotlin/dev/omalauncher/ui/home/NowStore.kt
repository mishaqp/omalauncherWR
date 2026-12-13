package dev.omalauncher.ui.home

import dev.omalauncher.system.readUpTo
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.writeAtomically
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener

internal data class NowOptions(
    val home: Boolean = false,
    val date: Boolean = true,
    val battery: Boolean = true,
    val alarm: Boolean = true,
    val calendar: Boolean = false,
    val privateTitles: Boolean = true,
    val weather: Boolean = false,
    val city: NowCity? = null,
) {
    val valid get() = (date || battery || alarm || calendar || weather) && (!weather || city != null) &&
        (city == null || city.latitude in -90.0..90.0 && city.longitude in -180.0..180.0 &&
            city.name.isNotBlank() && city.name.length <= 160 && city.name.none(Char::isISOControl))
}

internal class NowConflict : IOException()

internal class NowStore(private val directory: File) {
    private val file = File(directory, "now.json")

    suspend fun load(): NowOptions = access { read() }

    suspend fun save(base: NowOptions, next: NowOptions): NowOptions = access {
        if (read() != base) throw NowConflict()
        require(next.valid)
        if (base == next) return@access base
        val data = JSONObject()
            .put("home", next.home).put("date", next.date).put("battery", next.battery)
            .put("alarm", next.alarm).put("calendar", next.calendar)
            .put("privateTitles", next.privateTitles).put("weather", next.weather)
        next.city?.let {
            data.put("city", JSONObject().put("name", it.name).put("latitude", it.latitude).put("longitude", it.longitude))
        }
        val bytes = Versioned.write(VERSION, data).encodeToByteArray(throwOnInvalidSequence = true)
        require(bytes.size <= MAX_BYTES)
        val tmp = File(directory, ".now.json.tmp").toPath()
        if (!Files.notExists(tmp, NOFOLLOW_LINKS)) {
            require(Files.isRegularFile(tmp, NOFOLLOW_LINKS))
            Files.delete(tmp)
        }
        writeAtomically(file, bytes)
        next
    }

    private suspend fun access(block: () -> NowOptions) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            try {
                val dir = directory.toPath()
                require(Files.notExists(dir, NOFOLLOW_LINKS) || Files.isDirectory(dir, NOFOLLOW_LINKS))
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException(e)
            }
        }
    }

    private fun read(): NowOptions {
        val path = file.toPath()
        if (Files.notExists(path, NOFOLLOW_LINKS)) return NowOptions()
        require(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readUpTo(MAX_BYTES + 1) }
        require(bytes.size <= MAX_BYTES)
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        val reader = JSONTokener(text)
        require((reader.nextValue() as JSONObject).opt("v") == VERSION && reader.nextClean() == '\u0000')
        val data = Versioned.read(text, VERSION) as JSONObject
        val city = if (!data.has("city")) null else data.getJSONObject("city").let {
            NowCity(it.get("name") as String, (it.get("latitude") as Number).toDouble(), (it.get("longitude") as Number).toDouble())
        }
        return NowOptions(
            home = data.get("home") as Boolean, date = data.get("date") as Boolean,
            battery = data.get("battery") as Boolean, alarm = data.get("alarm") as Boolean,
            calendar = data.get("calendar") as Boolean, privateTitles = data.get("privateTitles") as Boolean,
            weather = data.get("weather") as Boolean, city = city,
        ).also { require(it.valid) }
    }

    private companion object {
        const val VERSION = 1
        const val MAX_BYTES = 8192
        val lock = Any()
    }
}
