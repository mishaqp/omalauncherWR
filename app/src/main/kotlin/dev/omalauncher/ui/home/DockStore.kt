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

internal class DockConflict : IOException()

internal data class DockRecord(
    val current: DockLayout = DockLayout(),
    val previous: DockLayout? = null,
    val revision: String? = null,
)

internal class DockStore(private val directory: File) {
    suspend fun load(): DockRecord = access(::read)

    suspend fun save(base: DockRecord, layout: DockLayout): DockRecord = access { file ->
        val saved = read(file)
        if (saved != base) throw DockConflict()
        if (saved.current == layout) return@access saved
        val next = layout.copy(items = layout.items.map { it.copy(keys = it.keys.toList()) })
        next.validate()
        val data = JSONObject().put("current", encode(next)).put("previous", encode(saved.current))
        val bytes = Versioned.write(VERSION, data).encodeToByteArray(throwOnInvalidSequence = true)
        require(bytes.size <= MAX_BYTES)
        val tmp = File(directory, ".${file.name}.tmp").toPath()
        if (!Files.notExists(tmp, NOFOLLOW_LINKS)) {
            require(Files.isRegularFile(tmp, NOFOLLOW_LINKS))
            Files.delete(tmp)
        }
        writeAtomically(file, bytes)
        DockRecord(next, saved.current, sha256Hex(bytes))
    }

    private suspend fun access(block: (File) -> DockRecord) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            try {
                val dir = directory.toPath()
                require(Files.notExists(dir, NOFOLLOW_LINKS) || Files.isDirectory(dir, NOFOLLOW_LINKS))
                block(File(directory, "dock.json"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                throw IOException(e)
            }
        }
    }

    private fun read(file: File): DockRecord {
        val path = file.toPath()
        if (Files.notExists(path, NOFOLLOW_LINKS)) return DockRecord()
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
        require((reader.nextValue() as JSONObject).opt("v") == VERSION && reader.nextClean() == '\u0000')
        val data = Versioned.read(text, VERSION) as JSONObject
        return DockRecord(decode(data.getJSONObject("current")), decode(data.getJSONObject("previous")), sha256Hex(bytes))
    }

    companion object {
        private const val VERSION = 1
        private const val MAX_BYTES = 6 * 1024 * 1024
        private val lock = Any()

        fun encode(layout: DockLayout): JSONObject {
            layout.validate()
            val items = JSONArray()
            for (item in layout.items) {
                items.put(JSONObject().put("title", item.title).put("keys", JSONArray(item.keys)))
            }
            return JSONObject().put("enabled", layout.enabled).put("items", items)
        }

        fun decode(data: JSONObject): DockLayout {
            val array = data.getJSONArray("items")
            require(array.length() <= MAX_DOCK_ITEMS)
            val items = List(array.length()) { i ->
                val item = array.getJSONObject(i)
                val keys = item.getJSONArray("keys")
                require(keys.length() <= MAX_FOLDER_APPS)
                DockItem(item.get("title") as String, List(keys.length()) { keys.get(it) as String })
            }
            return DockLayout(data.get("enabled") as Boolean, items).also { it.validate() }
        }
    }
}
