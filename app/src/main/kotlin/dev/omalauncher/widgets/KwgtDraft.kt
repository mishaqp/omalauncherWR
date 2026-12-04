package dev.omalauncher.widgets

import org.json.JSONArray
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
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal fun kwgtStudioFacePage(occupied: Iterable<Int>): Int? {
    val used = occupied.filter { it in -1000..FACE_PAGE }.toSet()
    val next = (used.minOrNull() ?: (FACE_PAGE + 1)) - 1
    return if (next >= -1000) next else (FACE_PAGE downTo -1000).firstOrNull { it !in used }
}

internal object KwgtDraft {
    const val GUEST_DIR = ".config/omalauncher/kwgt"
    const val FLOW_FORMAT = 13
    val SUPPORTED_FORMATS = 11..17
    data class Design(val title: String, val format: Int, val layers: Int, val actions: Int, val flows: Int)

    private const val JSON_LIMIT = 1024 * 1024
    private const val ASSET_LIMIT = 8 * 1024 * 1024
    private const val TOTAL_LIMIT = 16 * 1024 * 1024
    private val suffixes = mapOf("bitmaps" to setOf("png", "jpg", "jpeg", "webp", "svg"), "fonts" to setOf("ttf", "otf"), "icons" to setOf("ttf", "json"))
    private val assetName = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,99}")

    fun pack(root: File, relative: Path, output: OutputStream, revision: String? = null): Design {
        require(!relative.isAbsolute && relative.none { it.toString() in setOf("", ".", "..") })
        return Files.newDirectoryStream(root.toPath()).use { opened ->
            val base = opened as? SecureDirectoryStream<Path> ?: throw IOException("secure KWGT draft access is not available")
            openDraft(base, relative.toList(), output, revision)
        }
    }

    fun designFromArchive(archive: File): JSONObject = ZipFile(archive).use { editablePreset(it, archive.name) }

    fun packNative(archive: File?, preset: ByteArray, output: OutputStream, revision: String?): Design {
        require(preset.size in 1..256 * 1024) { "The native KWGT design exceeds the 256 KiB limit." }
        val (design, published) = publish(preset, revision)
        ZipOutputStream(output).use { writer ->
            writer.add("preset.json", published)
            if (archive != null) ZipFile(archive).use { original -> original.copyAssets(published.size) { name, bytes -> writer.add(name, bytes) } }
        }
        return design
    }

    fun archiveTitle(archive: File): String = ZipFile(archive).use { zip -> preset(zip).getJSONObject("preset_info").getString("title") }

    fun archiveDesign(archive: File): Design = design(designFromArchive(archive))

    fun sameContent(first: File, second: File): Boolean = ZipFile(first).use { a ->
        ZipFile(second).use { b ->
            val entries = a.entries().toList().associateBy { it.name }
            val other = b.entries().toList().associateBy { it.name }
            entries.keys == other.keys && sameJson(editablePreset(a, first.name), editablePreset(b, second.name)) &&
                entries.all { (name, entry) ->
                    name == "preset.json" || other.getValue(name).let { candidate ->
                        entry.size == candidate.size && a.read(entry, ASSET_LIMIT).contentEquals(b.read(candidate, ASSET_LIMIT))
                    }
                }
        }
    }

    fun seed(archive: File, dir: File) {
        ZipFile(archive).use { zip ->
            val preset = editablePreset(zip, archive.name)
            design(preset)
            val json = preset.toString().toByteArray()
            File(dir, "preset.json").writeBytes(json)
            zip.copyAssets(json.size) { name, data ->
                File(dir, name).apply { parentFile?.mkdirs(); writeBytes(data) }
            }
        }
    }

    private fun ZipFile.copyAssets(jsonSize: Int, add: (String, ByteArray) -> Unit) {
        var left = TOTAL_LIMIT - jsonSize
        var count = 0
        for (entry in entries()) {
            if (entry.name == "preset.json") continue
            val parts = entry.name.split('/')
            if (parts.size != 2 || !validAsset(parts[0], parts[1]) || ++count > 32) throw IOException("Invalid KWGT archive entry")
            val data = read(entry, minOf(assetLimit(parts[1]), left))
            validateAsset(parts[1], data)
            left -= data.size
            add(entry.name, data)
        }
    }

    private fun editablePreset(zip: ZipFile, name: String) = preset(zip).apply {
        val info = getJSONObject("preset_info")
        info.put("title", displayTitle(info.getString("title"), name))
    }

    private fun sameJson(a: Any?, b: Any?): Boolean = when {
        a is JSONObject && b is JSONObject -> {
            val keys = a.keys().asSequence().toSet()
            keys == b.keys().asSequence().toSet() && keys.all { sameJson(a.get(it), b.get(it)) }
        }
        a is JSONArray && b is JSONArray -> a.length() == b.length() && (0 until a.length()).all { sameJson(a.get(it), b.get(it)) }
        else -> a == b
    }

    private fun preset(zip: ZipFile): JSONObject {
        val entry = zip.getEntry("preset.json") ?: throw IOException("KWGT archive has no preset.json")
        return JSONObject(zip.read(entry, JSON_LIMIT + 160).toString(Charsets.UTF_8))
    }

    private fun ZipFile.read(entry: ZipEntry, limit: Int): ByteArray {
        if (entry.isDirectory || entry.size !in 0..limit.toLong()) throw IOException("KWGT archive entry exceeds its size limit")
        val data = ByteArray(entry.size.toInt())
        DataInputStream(getInputStream(entry)).use { input ->
            input.readFully(data)
            if (input.read() != -1) throw IOException("Invalid KWGT archive entry size")
        }
        return data
    }

    private fun openDraft(current: SecureDirectoryStream<Path>, parts: List<Path>, output: OutputStream, revision: String?): Design =
        if (parts.isEmpty()) packDirectory(current, output, revision)
        else current.newDirectoryStream(parts.first(), NOFOLLOW_LINKS).use { openDraft(it, parts.drop(1), output, revision) }

    private fun packDirectory(draft: SecureDirectoryStream<Path>, output: OutputStream, revision: String?): Design {
        val json = read(draft, File("preset.json").toPath(), JSON_LIMIT)
        val (design, published) = publish(json, revision)
        var left = TOTAL_LIMIT - published.size
        var count = 0
        ZipOutputStream(output).use { zip ->
            zip.add("preset.json", published)
            for (folder in suffixes.keys) {
                val dir = try {
                    draft.newDirectoryStream(File(folder).toPath(), NOFOLLOW_LINKS)
                } catch (_: NoSuchFileException) {
                    continue
                }
                dir.use { assets ->
                    for (path in assets) {
                        val file = path.fileName.toString()
                        if (!validAsset(folder, file)) {
                            throw IOException("Unsupported KWGT asset: $folder/$file")
                        }
                        if (++count > 32) throw IOException("Use no more than 32 KWGT assets")
                        val data = read(assets, path.fileName, minOf(assetLimit(file), left))
                        validateAsset(file, data)
                        left -= data.size
                        zip.add("$folder/$file", data)
                    }
                }
            }
        }
        return design
    }

    private fun publish(json: ByteArray, revision: String?): Pair<Design, ByteArray> {
        val preset = try {
            JSONObject(json.toString(Charsets.UTF_8))
        } catch (_: JSONException) {
            throw IOException("Invalid preset.json; use the KWGT template's preset_info and preset_root structure")
        }
        val design = design(preset)
        if (design.flows > 0 && design.format < FLOW_FORMAT) {
            throw IOException("Kustom drops Flow declarations below preset format $FLOW_FORMAT. Keep the structure of a Flow-capable preset and use its supported format.")
        }
        val published = if (revision == null) json else preset.apply {
            getJSONObject("preset_info").put("title", revisionTitle(design.title, revision))
        }.toString().toByteArray()
        if (published.size > JSON_LIMIT + 160) throw IOException("preset.json exceeds the KWGT preset size limit")
        return design to published
    }

    fun revisionTitle(title: String, archiveName: String): String = title + revisionSuffix(archiveName)

    fun displayTitle(title: String, archiveName: String): String = title.removeSuffix(revisionSuffix(archiveName))

    private fun revisionSuffix(archiveName: String): String {
        require(kwgtArchiveOwner(archiveName) != null)
        return " [O-${archiveName.removeSuffix(".kwgt").takeLast(12)}]"
    }

    private fun validAsset(folder: String, file: String) = assetName.matches(file) && file.substringAfterLast('.').lowercase() in suffixes[folder].orEmpty()

    private fun isSvg(file: String) = file.endsWith(".svg", ignoreCase = true)

    private fun assetLimit(file: String) = if (isSvg(file)) KwgtSvg.LIMIT else ASSET_LIMIT

    private fun validateAsset(file: String, data: ByteArray) {
        if (isSvg(file) && !KwgtSvg.accepts(data)) {
            throw IOException("Unsupported KWGT SVG: $file. Use simple self-contained SVG shapes, or export a PNG.")
        }
    }

    private fun design(preset: JSONObject): Design {
        try {
            val info = preset.getJSONObject("preset_info")
            val root = preset.getJSONObject("preset_root")
            val title = info.getString("title")
            if (title.isBlank() || title != title.trim() || title.length > 80 || title.any(Char::isISOControl)) {
                throw IOException("Use a preset title from 1 to 80 characters without spare spaces or control characters")
            }
            if (info.optBoolean("locked") || info.optInt("pflags", 0) != 0) {
                throw IOException("Use an unlocked KWGT preset with pflags: 0")
            }
            val rawFormat = info.opt("version")
            val format = when (rawFormat) {
                is Number -> rawFormat.toDouble().let { n -> n.toInt().takeIf { it.toDouble() == n } }
                is String -> rawFormat.toIntOrNull()
                else -> null
            }
            if (format == null || format !in SUPPORTED_FORMATS) {
                throw IOException("Unsupported KWGT preset format. Use a whole number from ${SUPPORTED_FORMATS.first} to ${SUPPORTED_FORMATS.last}.")
            }
            if (info.getInt("width") !in 1..8192 || info.getInt("height") !in 1..8192 ||
                root.getString("internal_type") != "RootLayerModule" || root.getJSONArray("viewgroup_items").length() == 0
            ) throw IOException("Set the KWGT canvas dimensions and include at least one layer in the root")
            return describe(title, format, root)
        } catch (_: JSONException) {
            throw IOException("Invalid preset.json; use the KWGT template's preset_info and preset_root structure")
        }
    }

    private fun describe(title: String, format: Int, root: JSONObject): Design {
        val pending = ArrayDeque(listOf(root))
        var layers = 0
        var actions = 0
        var flows = 0
        while (pending.isNotEmpty()) {
            val layer = pending.removeLast()
            if (layer !== root) layers++
            actions += layer.optJSONArray("internal_events")?.length() ?: 0
            flows += layer.optJSONArray("internal_flows")?.length() ?: 0
            layer.optJSONArray("viewgroup_items")?.let { children ->
                for (i in 0 until children.length()) children.optJSONObject(i)?.let { pending.addLast(it) }
            }
        }
        return Design(title, format, layers, actions, flows)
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

internal fun activeKwgtArchive(archives: List<File>, id: Int, state: KwgtWidgetState?): File? {
    if (state?.configured != true || state.title.isNullOrBlank()) return null
    return archives.singleOrNull { file ->
        kwgtArchiveOwner(file.name) == id && runCatching { KwgtDraft.archiveTitle(file) }.getOrNull() == state.title
    }
}

internal fun kwgtLaunchTap(intent: String) = JSONObject().put("type", "SINGLE_TAP").put("action", "LAUNCH_APP").put("intent", intent)

internal data class KwgtWidgetState(val configured: Boolean, val title: String?) {
    fun matches(expected: String) = configured && title == expected
}

internal data class KwgtPlacedFrame(val page: Int, val frame: FaceFrame)

internal suspend fun confirmsKwgtFreeReplay(
    original: KwgtPlacedFrame?,
    requested: FaceFrame,
    current: () -> KwgtPlacedFrame?,
    samePreset: suspend () -> Boolean,
): Boolean = original != null && original.frame == requested && current() == original && samePreset() && current() == original

internal fun kwgtFreeCell(cols: Int, rows: Int, width: Int, height: Int, occupied: List<Cell>, origin: Pair<Int, Int>? = null, fits: (Cell) -> Boolean = { true }): Cell? {
    if (width !in 1..cols || height !in 1..rows) return null
    origin?.let { (x, y) ->
        if (x !in 0..cols - width || y !in 0..rows - height) return null
        return Cell(x, y, width, height).takeIf { cell -> occupied.none(cell::overlaps) && fits(cell) }
    }
    for (y in 0..rows - height) for (x in 0..cols - width) {
        val cell = Cell(x, y, width, height)
        if (occupied.none(cell::overlaps) && fits(cell)) return cell
    }
    return null
}
