package dev.omalauncher.ui.home

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.READ
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal class StudioConflict : IOException()

internal data class StudioRecord(
    val current: StudioLayout = StudioLayout(),
    val previous: StudioLayout? = null,
    val revision: String? = null,
)

internal class StudioStore(private val directory: File) {
    suspend fun load(target: StudioTarget): StudioRecord = access(target) { file -> read(target, file) }

    suspend fun save(target: StudioTarget, base: StudioRecord, layout: StudioLayout): StudioRecord = access(target) { file ->
        val saved = read(target, file)
        if (saved != base) throw StudioConflict()
        if (saved.current == layout) return@access saved
        val next = layout.copy(pins = layout.pins.toList())
        val data = JSONObject().put("file", target.file).put("screen", target.screen.key)
            .put("current", encode(next)).put("previous", encode(saved.current))
        val bytes = Versioned.write(VERSION, data).encodeToByteArray(throwOnInvalidSequence = true)
        require(bytes.size <= MAX_BYTES)
        val tmp = File(directory, ".${file.name}.tmp").toPath()
        if (!Files.notExists(tmp, NOFOLLOW_LINKS)) {
            require(Files.isRegularFile(tmp, NOFOLLOW_LINKS))
            Files.delete(tmp)
        }
        writeAtomically(file, bytes)
        StudioRecord(next, saved.current, sha256Hex(bytes))
    }

    private suspend fun access(target: StudioTarget, block: (File) -> StudioRecord) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            try {
                require(target.file.isNotBlank() && File(target.file).name == target.file)
                val dir = directory.toPath()
                require(Files.notExists(dir, NOFOLLOW_LINKS) || Files.isDirectory(dir, NOFOLLOW_LINKS))
                val key = sha256Hex(target.file.encodeToByteArray(throwOnInvalidSequence = true))
                block(File(directory, "${target.screen.key}-$key.json"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException(e)
            }
        }
    }

    private fun read(target: StudioTarget, file: File): StudioRecord {
        val path = file.toPath()
        if (Files.notExists(path, NOFOLLOW_LINKS)) return StudioRecord()
        require(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val bytes = Files.newByteChannel(path, READ, NOFOLLOW_LINKS).use { channel ->
            val size = channel.size()
            require(size in 1L..MAX_BYTES.toLong())
            val buffer = ByteBuffer.allocate(size.toInt())
            while (buffer.hasRemaining()) require(channel.read(buffer) > 0)
            require(channel.size() == size)
            buffer.array()
        }
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        val reader = JSONTokener(text)
        val version = (reader.nextValue() as JSONObject).get("v") as Int
        require(version in 1..VERSION && reader.nextClean() == '\u0000')
        val data = Versioned.read(text, VERSION) { from, raw ->
            val field = when (from) {
                1 -> "dock"
                2 -> "now"
                else -> error("Unknown Studio version $from")
            }
            (raw as JSONObject).apply {
                getJSONObject("current").put(field, false)
                getJSONObject("previous").put(field, false)
            }
        } as JSONObject
        require(data.opt("file") == target.file && data.opt("screen") == target.screen.key)
        return StudioRecord(decode(data.getJSONObject("current")), decode(data.getJSONObject("previous")), sha256Hex(bytes))
    }

    companion object {
        private const val VERSION = 3
        private const val MAX_BYTES = 1024 * 1024
        private val lock = Any()

        private fun validate(layout: StudioLayout) {
            require(layout.pins.size <= MAX_STUDIO_PINS)
            val keys = HashSet<String>()
            for (pin in layout.pins) {
                require(pin.key.length in 3..2048 && pin.key[0] in "alos" && pin.key[1] == ':' && keys.add(pin.key))
                require(pin.x in 0f..1f && pin.y in 0f..1f && pin.size in 24..56 && pin.opacity in 40..100)
            }
        }

        fun encode(layout: StudioLayout): JSONObject {
            validate(layout)
            val pins = JSONArray()
            for (pin in layout.pins) {
                pins.put(JSONObject().put("key", pin.key).put("x", pin.x.toDouble()).put("y", pin.y.toDouble())
                    .put("size", pin.size).put("opacity", pin.opacity).put("mono", pin.mono))
            }
            return JSONObject().put("snap", layout.snap).put("pins", pins).put("dock", layout.dock).put("now", layout.now)
        }

        fun decode(data: JSONObject): StudioLayout {
            val array = data.getJSONArray("pins")
            require(array.length() <= MAX_STUDIO_PINS)
            val pins = List(array.length()) { i ->
                val pin = array.getJSONObject(i)
                StudioPin(pin.get("key") as String, (pin.get("x") as Number).toFloat(), (pin.get("y") as Number).toFloat(),
                    pin.get("size") as Int, pin.get("opacity") as Int, pin.get("mono") as Boolean)
            }
            return StudioLayout(pins, data.get("snap") as Boolean, data.get("dock") as Boolean, data.get("now") as Boolean).also(::validate)
        }
    }
}
