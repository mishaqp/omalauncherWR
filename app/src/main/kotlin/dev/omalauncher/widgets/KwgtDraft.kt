package dev.omalauncher.widgets

import org.json.JSONException
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SecureDirectoryStream
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributeView
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal object KwgtDraft {
    const val GUEST_DIR = ".config/omalauncher/kwgt"
    private const val JSON_LIMIT = 1024 * 1024
    private const val ASSET_LIMIT = 8 * 1024 * 1024
    private const val TOTAL_LIMIT = 16 * 1024 * 1024
    private val suffixes = mapOf("bitmaps" to setOf("png", "jpg", "jpeg", "webp"), "fonts" to setOf("ttf", "otf"), "icons" to setOf("ttf", "json"))
    private val assetName = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")

    fun pack(root: File, relative: Path, output: OutputStream): String {
        require(!relative.isAbsolute && relative.none { it.toString() in setOf("", ".", "..") })
        return Files.newDirectoryStream(root.toPath()).use { opened ->
            val base = opened as? SecureDirectoryStream<Path> ?: throw IOException("secure KWGT draft access is not available")
            openDraft(base, relative.toList(), output)
        }
    }

    private fun openDraft(current: SecureDirectoryStream<Path>, parts: List<Path>, output: OutputStream): String =
        if (parts.isEmpty()) packDirectory(current, output)
        else current.newDirectoryStream(parts.first(), NOFOLLOW_LINKS).use { openDraft(it, parts.drop(1), output) }

    private fun packDirectory(draft: SecureDirectoryStream<Path>, output: OutputStream): String {
        val json = read(draft, File("preset.json").toPath(), JSON_LIMIT)
        val title = titleOf(json)
        var left = TOTAL_LIMIT - json.size
        var count = 0
        ZipOutputStream(output).use { zip ->
            zip.add("preset.json", json)
            for ((folder, extensions) in suffixes) {
                val dir = try {
                    draft.newDirectoryStream(File(folder).toPath(), NOFOLLOW_LINKS)
                } catch (_: NoSuchFileException) {
                    continue
                }
                dir.use { assets ->
                    for (path in assets) {
                        val file = path.fileName.toString()
                        if (!assetName.matches(file) || file.substringAfterLast('.').lowercase() !in extensions) {
                            throw IOException("Unsupported KWGT asset: $folder/$file")
                        }
                        if (++count > 32) throw IOException("Use no more than 32 KWGT assets")
                        val data = read(assets, path.fileName, minOf(ASSET_LIMIT, left))
                        left -= data.size
                        zip.add("$folder/$file", data)
                    }
                }
            }
        }
        return title
    }

    private fun titleOf(json: ByteArray): String {
        try {
            val preset = JSONObject(json.toString(Charsets.UTF_8))
            val info = preset.getJSONObject("preset_info")
            val root = preset.getJSONObject("preset_root")
            val title = info.getString("title")
            if (title.isBlank() || title != title.trim() || title.length > 80 || title.any(Char::isISOControl)) {
                throw IOException("Use a preset title from 1 to 80 characters without spare spaces or control characters")
            }
            if (info.getInt("version") != 11 || info.optBoolean("locked") || info.optInt("pflags", 0) != 0) {
                throw IOException("Use an unlocked KWGT format 11 preset from the template")
            }
            if (info.getInt("width") !in 1..8192 || info.getInt("height") !in 1..8192 ||
                root.getString("internal_type") != "RootLayerModule" || root.getJSONArray("viewgroup_items").length() == 0
            ) throw IOException("Set the KWGT canvas dimensions and include at least one layer in the root")
            return title
        } catch (_: JSONException) {
            throw IOException("Invalid preset.json; use the KWGT template's preset_info and preset_root structure")
        }
    }

    private fun read(parent: SecureDirectoryStream<Path>, name: Path, limit: Int): ByteArray {
        val attrs = parent.getFileAttributeView(name, BasicFileAttributeView::class.java, NOFOLLOW_LINKS).readAttributes()
        if (!attrs.isRegularFile) throw IOException("$name must be a regular file")
        return parent.newByteChannel(name, setOf(READ, NOFOLLOW_LINKS)).use { channel ->
            val size = channel.size()
            if (size > limit) throw IOException("$name exceeds the KWGT preset size limit")
            val data = ByteArray(size.toInt())
            val input = DataInputStream(Channels.newInputStream(channel))
            input.readFully(data)
            if (input.read() != -1) throw IOException("$name changed while packing; save it and try again")
            data
        }
    }

    private fun ZipOutputStream.add(name: String, data: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(data)
        closeEntry()
    }
}

internal data class KwgtWidgetState(val configured: Boolean, val title: String?) {
    fun matches(expected: String) = configured && title == expected
}

internal fun kwgtFreeCell(cols: Int, rows: Int, width: Int, height: Int, occupied: List<Cell>): Cell? {
    if (width !in 1..cols || height !in 1..rows) return null
    for (y in 0..rows - height) for (x in 0..cols - width) {
        val cell = Cell(x, y, width, height)
        if (occupied.none(cell::overlaps)) return cell
    }
    return null
}
