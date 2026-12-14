package dev.omalauncher.ui.home

import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.Tile
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.lang.STORE_APP
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.shortcutTarget
import dev.omalauncher.widgets.validWidgetSlot
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

internal object PageWallpapers {
    const val DIR = "oml-pages"
    private const val MAX_BYTES = 6 * 1024 * 1024
    private val digest = Regex("[0-9a-f]{64}")

    fun tokens(designs: Map<String, Any>) =
        designs.values.map { PageDesign.parse(it).wallpaper }.filter(String::isNotEmpty).toSet()

    fun referenced(style: Style) = tokens(style[Style.PAGE_DESIGNS]).associateBy(::path)

    fun prune(files: File, keep: Set<String>, now: Long = System.currentTimeMillis()) {
        val directory = files.resolve(DIR).toPath()
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) return
        val cutoff = now - 24 * 60 * 60 * 1000L
        Files.newDirectoryStream(directory).use { entries ->
            for (file in entries) {
                val name = file.fileName.toString()
                val token = name.removeSuffix(".jpg")
                if (name == token || !digest.matches(token) || token in keep) continue
                if (Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.getLastModifiedTime(file, NOFOLLOW_LINKS).toMillis() < cutoff) {
                    Files.deleteIfExists(file)
                }
            }
        }
    }

    fun path(token: String): String {
        require(digest.matches(token))
        return "$DIR/$token.jpg"
    }

    private fun jpeg(file: File): ByteArray {
        require(Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS))
        val bytes = Files.newByteChannel(file.toPath(), READ, NOFOLLOW_LINKS).use { channel ->
            val size = channel.size()
            require(size in 12L..MAX_BYTES.toLong())
            val buffer = ByteBuffer.allocate(size.toInt())
            while (buffer.hasRemaining()) require(channel.read(buffer) > 0)
            require(channel.size() == size)
            buffer.array()
        }
        require(bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte())
        require(bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte())
        return bytes
    }

    fun read(files: File, token: String): ByteArray {
        require(Files.isDirectory(files.resolve(DIR).toPath(), NOFOLLOW_LINKS))
        return jpeg(files.resolve(path(token))).also { require(sha256Hex(it) == token) }
    }

    fun save(files: File, write: (OutputStream) -> Unit): String {
        val dir = files.resolve(DIR)
        require(dir.mkdir() || Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS))
        val temporary = Files.createTempFile(dir.toPath(), ".wallpaper-", ".tmp")
        try {
            Files.newOutputStream(temporary, WRITE, NOFOLLOW_LINKS).use(write)
            val token = sha256Hex(jpeg(temporary.toFile()))
            Files.move(temporary, files.resolve(path(token)).toPath(), ATOMIC_MOVE)
            return token
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
}

internal class PageArchive(
    private val page: Int,
    private val design: PageDesign,
    private val tiles: TilePage,
    private val columns: Int,
    private val rows: Int,
) {
    fun write(files: File, output: OutputStream) {
        require(columns in Style.COLUMNS.range && (rows == 0 || rows in Style.ROWS.range))
        require(page > 0 && tiles.tiles.size <= 512 && PageDesign.parse(design.table()) == design)
        val layout = JSONArray()
        var apps = 0
        for (tile in tiles.tiles) {
            apps += when (tile) {
                is AppTile -> 1
                is FolderTile -> tile.apps.size.also { require(it in 1..512) }
                else -> 0
            }
            require(apps <= 2048)
            layout.put(encode(tile))
        }
        val data = JSONObject().put("format", "oml-page").put("page", page)
            .put("columns", columns).put("rows", rows).put("style", JSONObject(design.table())).put("tiles", layout)
        val manifest = Versioned.write(1, data).encodeToByteArray(throwOnInvalidSequence = true)
        require(manifest.size <= 1024 * 1024)
        val wallpaper = design.wallpaper.takeIf(String::isNotEmpty)?.let { PageWallpapers.read(files, it) }
        ZipOutputStream(output.buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("page.json"))
            zip.write(manifest)
            if (wallpaper != null) {
                zip.putNextEntry(ZipEntry("wallpaper.jpg"))
                zip.write(wallpaper)
            }
        }
    }

    private fun encode(tile: Tile): JSONObject {
        val out = JSONObject()
        when (tile) {
            is AndroidWidgetTile -> {
                require(validWidgetSlot(tile.key, tile.provider, tile.profile))
                out.put("provider", tile.provider)
            }
            is AppTile -> out.put("app", app(tile.app))
            is FolderTile -> {
                val name = tile.name.orEmpty()
                require(name.length <= 1024 && name.none(Char::isISOControl))
                out.put("folder", name).put("apps", JSONArray(tile.apps.map(::app)))
            }
            is WidgetTile -> out.put("widget", file(tile.file, ".owl"))
        }
        tile.cell?.let { cell ->
            require(cell.x in 0 until columns && cell.w in 1..columns - cell.x)
            require(cell.y in 0..4095 && cell.h in 1..4096 - cell.y)
            out.put("x", cell.x).put("y", cell.y).put("w", cell.w).put("h", cell.h)
        }
        return out
    }

    private fun file(name: String, suffix: String): String {
        require(name.length in 1..255 && !name.startsWith('.') && name.endsWith(suffix))
        require(name.none { it.isISOControl() || it in "/\\:" })
        return name
    }

    private fun app(key: String): String {
        require(key.length in 1..2048)
        val target = shortcutTarget(key)
        if (target == STORE_APP) return STORE_APP
        val id = target.substringAfter(':', "")
        return when (target.substringBefore(':')) {
            "app" -> "app:" + id.substringBefore('@').also { require(component.matches(it)) }
            "shortcut" -> "shortcut:" + id.substringBefore('/').also { require(packageName.matches(it)) }
            "owl" -> "owl:" + file(id, ".owl")
            "linux" -> "linux:" + file(id, "")
            else -> throw IllegalArgumentException()
        }
    }

    private companion object {
        val packageName = Regex("[a-zA-Z][a-zA-Z0-9_.]*")
        val component = Regex("""[a-zA-Z][a-zA-Z0-9_.]*/\.?[\p{L}_$][\p{L}\p{N}_$.]*""")
    }
}
