package dev.omalauncher.widgets

import dev.omalauncher.system.readUpTo
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.PageDesigns
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal data class GridSnapshot(
    val screens: Map<Screen, HomeLayout>,
    val rows: Int,
    val pageIds: Map<Screen, List<Int>> = screens.mapValues { HomeFile.numbers(it.value.pages) },
    val implicit: Map<Screen, Set<String>> = emptyMap(),
    val designs: Map<String, Any> = emptyMap(),
    val homePage: Int = 1,
) {
    fun design(page: Int, screen: Screen = Screen.MAIN): PageDesign =
        if (screen == Screen.MAIN) PageDesign.parse(designs[page.toString()]) else PageDesign()

    val columns get() = screens.getValue(Screen.MAIN).columns
}

internal class GridUndoStore(private val file: File) {
    @Synchronized
    fun save(before: GridSnapshot, after: GridSnapshot) {
        try {
            require(before.hasSameGridItems(after))
            val original = before.encode()
            val target = after.encode()
            require(decode(original) == before && decode(target) == after)
            val body = "$VERSION\n${hash(target)}\n$original"
            val bytes = "${hash(body)}\n$body".encodeToByteArray(throwOnInvalidSequence = true)
            require(bytes.size <= MAX_RECORD)
            require(!Files.isSymbolicLink(File(file.parentFile, ".${file.name}.tmp").toPath()))
            writeAtomically(file, bytes)
        } catch (e: Exception) {
            throw IOException("Cannot save the previous grid", e)
        }
    }

    @Synchronized
    fun load(current: GridSnapshot): GridSnapshot? {
        return try {
            val path = file.toPath()
            if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
            val bytes = Files.newInputStream(path, NOFOLLOW_LINKS).use { it.readUpTo(MAX_RECORD + 1) }
            if (bytes.size !in 1..MAX_RECORD) return null
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            val body = text.substringAfter('\n')
            if (text.substringBefore('\n') != hash(body)) return null
            val prefix = "$VERSION\n${hash(current.encode())}\n"
            if (!body.startsWith(prefix)) return null
            val original = body.removePrefix(prefix)
            decode(original).takeIf { it.encode() == original && it.hasSameGridItems(current) }
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun clear() {
        Files.deleteIfExists(file.toPath())
    }

    private fun hash(text: String) = sha256Hex(text.encodeToByteArray(throwOnInvalidSequence = true))

    private fun GridSnapshot.encode(): String {
        require(rows == 0 || rows in Style.ROWS.range)
        require(pageIds.keys == screens.keys && screens.keys.containsAll(implicit.keys))
        val metadata = linkedMapOf<String, Any>("rows" to rows)
        if (designs.isNotEmpty()) metadata["page-styles"] = designs.toSortedMap()
        if (homePage != 1) metadata["home-page"] = homePage
        val ordered = Screen.entries.filter { it in screens }.associateWith(screens::getValue)
        for ((screen, layout) in ordered) {
            val range = if (screen.ownColumns) Style.UNFOLDED_COLUMNS.range else Style.COLUMNS.range
            require(layout.columns in range && layout.pages.size <= 128)
            val ids = pageIds.getValue(screen)
            require(ids.size == layout.pages.size && ids.zipWithNext().all { (left, right) -> left < right })
            metadata["${screen.key}-ids"] = ids
            implicit[screen]?.let { names ->
                val files = layout.pages.filterIsInstance<FacePage>().mapTo(mutableSetOf()) { it.file }
                layout.gridTiles().filterIsInstance<WidgetTile>().mapTo(files) { it.file }
                require(names.isNotEmpty() && files.containsAll(names))
                metadata["${screen.key}-implicit"] = names.sorted()
            }
            for ((i, page) in layout.pages.withIndex()) {
                if (page !is TilePage) continue
                val width = design(ids[i], screen).columns ?: layout.columns
                require(page.tiles.size <= 512)
                for (tile in page.tiles) {
                    if (tile is FolderTile) require(tile.apps.size in 2..512)
                    val c = tile.cell ?: continue
                    require(c.x in 0 until width && c.w in 1..width - c.x)
                    require(c.y in 0..4095 && c.h in 1..4096 - c.y)
                    if (tile is AppTile || tile is FolderTile) require(c.w == 1 && c.h == 1)
                }
            }
        }
        val table = HomeFile.encode(metadata, ordered.getValue(Screen.MAIN), ordered)
        return Toml.write(table).also { require(it.encodeToByteArray().size <= MAX_GRID) }
    }

    private fun decode(text: String): GridSnapshot {
        val table = Toml.parse(text)
        val decoded = HomeFile.decode(table, CLASSIC_COLUMNS)
        require(decoded.problems.isEmpty())
        val screens = decoded.screens.mapValues { (screen, layout) ->
            val pages = layout.pages.iterator()
            val key = if (screen == Screen.MAIN) "page" else "${screen.key}.page"
            val restored = (table.getValue(key) as List<*>).map { raw ->
                if ((raw as Map<*, *>)["tiles"] == emptyList<Tile>()) TilePage(emptyList())
                else pages.next().withIconSizes()
            }
            layout.copy(pages = restored)
        }
        val pageIds = screens.keys.associateWith { screen ->
            (table.getValue("${screen.key}-ids") as List<*>).map { (it as Double).toInt() }
        }
        val implicit = mutableMapOf<Screen, Set<String>>()
        for (screen in screens.keys) {
            val names = table["${screen.key}-implicit"] ?: continue
            implicit[screen] = (names as List<*>).mapTo(mutableSetOf()) { it as String }
        }
        val designs = table["page-styles"]?.let(PageDesigns::decode).orEmpty()
        val home = table["home-page"]?.let(Style.HOME_PAGE::decode) ?: 1
        return GridSnapshot(screens, (table.getValue("rows") as Double).toInt(), pageIds, implicit, designs, home)
    }

    private fun PageEntry.withIconSizes(): PageEntry = when (this) {
        is FacePage -> this
        is TilePage -> TilePage(tiles.map { tile ->
            when (tile) {
                is AppTile -> tile.copy(cell = tile.cell?.copy(w = 1, h = 1))
                is FolderTile -> tile.copy(cell = tile.cell?.copy(w = 1, h = 1))
                is AndroidWidgetTile, is WidgetTile -> tile
            }
        })
    }

    private companion object {
        const val VERSION = "OML-grid-undo-v1"
        const val MAX_GRID = 1024 * 1024
        const val MAX_RECORD = MAX_GRID + 256
    }
}
