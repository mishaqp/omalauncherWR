package dev.omalauncher.widgets


sealed interface Tile {
    val cell: Cell?
}

data class WidgetTile(
    val file: String,
    override val cell: Cell? = null,
) : Tile

data class AppTile(
    val app: String,
    override val cell: Cell? = null,
) : Tile

data class AndroidTile(
    val provider: String,
    val id: Int,
    override val cell: Cell? = null,
    val frame: FaceFrame? = null,
) : Tile

data class FolderTile(
    val name: String?,
    val apps: List<String>,
    override val cell: Cell? = null,
) : Tile

sealed interface PageEntry

data class FacePage(
    val file: String,
    val overlays: List<AndroidTile> = emptyList(),
) : PageEntry

data class TilePage(
    val tiles: List<Tile>,
) : PageEntry

data class HomeLayout(
    val columns: Int,
    val pages: List<PageEntry>,
)

/** Agents and the user edit layout.toml too: keys it doesn't know at the top are kept, as in style.toml. */
object HomeFile {
    const val VERSION = 1
    private const val VERSION_KEY = "version"
    private const val COLUMNS = "columns"
    private const val PAGE = "page"

    private fun columnsKey(screen: Screen) = if (screen == Screen.MAIN) COLUMNS else "${screen.key}.$COLUMNS"

    private fun pageKey(screen: Screen) = if (screen == Screen.MAIN) PAGE else "${screen.key}.$PAGE"

    private val OWN = listOf(VERSION_KEY) + Screen.entries.flatMap { listOf(columnsKey(it), pageKey(it)) }

    /** Wider than [dev.omalauncher.theme.Style.COLUMNS] takes: a newer launcher's file may say more. */
    private val COLUMN_RANGE = 1..20

    val HEADER =
        """
        |# Home's pages, left to right: a face, or tiles on a grid of `columns` columns (home.columns in
        |# ../style/style.toml sets the grid). Moving things on the phone rewrites this file, and home
        |# follows edits to it. A tile is { widget = "file.owl" }, { app = "…" } or { folder = "name", apps = [...] },
        |# at x, y (cells from the top left) and w, h wide and tall; without x and y it takes the first free spot.
        |# A widget file left out stays where it is, and a new one goes by its own page:, order: and size:;
        |# an app left out comes off home. An app is a package, "pkg/activity" (with "@profile" for a work
        |# profile's), "linux:<desktop id>" or "owl:<file>".
        |# An Android widget added on the phone uses { android = "pkg/provider", id = 42 }. Keep its
        |# provider and id when moving it. Leaving one out keeps it on home.
        |# A face can have `overlays` with Android widget ids placed by the KWGT bridge. Their cells
        |# are relative to that face's full-width grid; keep the `face` and `overlays` in the same page.
        |# A free overlay uses frame = ["80%", "88dp", "center", "bottom-16dp"] instead of x, y, w and h.
        |# When editing around a free overlay, keep that home screen visible so overlap can be checked.
        |# When a narrow window makes overlays overlap, Home tries to move free overlays temporarily.
        |# It never changes these frames. If there is no room, free overlays draw above grid overlays.
        |# In the same mode, a larger Android widget id is on top.
        |# A foldable's cover screen has pages of its own under [cover], as [[cover.page]]; without them it
        |# starts from the pages above. With home.unfolded-layout, a Fold's inner screen has its own under
        |# [unfolded] (its columns home.unfolded-columns), starting from the pages above side by side.
        |# What couldn't be read is in errors.txt next to this file.
        |
        """.trimMargin()

    data class Decoded(
        val layout: HomeLayout,
        val screens: Map<Screen, HomeLayout>,
        val problems: List<String>,
    )

    /**
     * Page numbers for [pages] in order, as [WidgetEngine.arrangePages] numbers them: the first page of tiles is
     * page 1, where home opens, the ones before it 0, -1, ... and the rest 2, 3, ....
     */
    fun numbers(pages: List<PageEntry>): List<Int> {
        val first = pages.indexOfFirst { it is TilePage }.let { if (it < 0) pages.size else it }
        return pages.indices.map { it - first + 1 }
    }

    fun encode(
        table: Map<String, Any>,
        layout: HomeLayout,
        screens: Map<Screen, HomeLayout> = emptyMap(),
    ): LinkedHashMap<String, Any> {
        val out = LinkedHashMap<String, Any>()
        out[VERSION_KEY] = VERSION.toDouble()
        out[COLUMNS] = layout.columns.toDouble()
        for ((k, v) in table) if (k !in OWN) out[k] = v
        out[PAGE] = encodePages(layout)
        for ((screen, l) in screens) {
            if (screen == Screen.MAIN) continue
            out[columnsKey(screen)] = l.columns.toDouble()
            out[pageKey(screen)] = encodePages(l)
        }
        return out
    }

    private fun encodePages(layout: HomeLayout) =
        layout.pages.map { page ->
            when (page) {
                is FacePage -> linkedMapOf<String, Any>("face" to page.file).apply {
                    if (page.overlays.isNotEmpty()) put("overlays", page.overlays.map(::encodeTile))
                }
                is TilePage -> linkedMapOf<String, Any>("tiles" to page.tiles.map(::encodeTile))
            }
        }

    private fun encodeTile(tile: Tile): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        when (tile) {
            is WidgetTile -> out["widget"] = tile.file
            is AppTile -> out["app"] = tile.app
            is AndroidTile -> {
                out["android"] = tile.provider
                out["id"] = tile.id.toDouble()
                tile.frame?.let { out["frame"] = it.words }
            }
            is FolderTile -> out["folder"] = tile.name.orEmpty()
        }
        tile.cell?.let { c ->
            out["x"] = c.x.toDouble()
            out["y"] = c.y.toDouble()
            if (tile is WidgetTile || tile is AndroidTile) {
                out["w"] = c.w.toDouble()
                out["h"] = c.h.toDouble()
            }
        }
        if (tile is FolderTile) out["apps"] = tile.apps
        return out
    }

    fun decode(
        table: Map<String, Any>,
        columns: Int,
        columnsOf: (Screen) -> Int = { columns },
    ): Decoded {
        val problems = ArrayList<String>()
        val screens = LinkedHashMap<Screen, HomeLayout>()
        for (screen in Screen.entries) {
            if (screen != Screen.MAIN && pageKey(screen) !in table && columnsKey(screen) !in table) continue
            screens[screen] = decodeScreen(table, screen, columnsOf(screen), problems)
        }
        return Decoded(screens.getValue(Screen.MAIN), screens, problems)
    }

    private fun decodeScreen(
        table: Map<String, Any>,
        screen: Screen,
        columns: Int,
        problems: MutableList<String>,
    ): HomeLayout {
        val prefix = if (screen == Screen.MAIN) "" else "${screen.key}."
        val pageKey = pageKey(screen)
        val cols =
            when (val v = table[columnsKey(screen)]) {
                null -> columns
                else -> whole(v)?.takeIf { it in COLUMN_RANGE } ?: columns.also { problems += "$prefix$COLUMNS: takes a whole number of columns; reading the cells as on $columns" }
            }
        val raw =
            when (val v = table[pageKey]) {
                null -> emptyList()
                is List<*> -> v
                else -> emptyList<Any>().also { problems += "$pageKey: write each page as [[$pageKey]]" }
            }
        val pages = ArrayList<PageEntry>()
        raw.forEachIndexed { i, p ->
            val where = "$prefix${PAGE} ${i + 1}"
            if (p !is Map<*, *>) {
                problems += "$where: write each page as [[$pageKey]]"
                return@forEachIndexed
            }
            for (k in p.keys) if (k != "face" && k != "tiles" && k != "overlays") problems += "$where: $k isn't a page's; a page has a face or tiles"
            val face = p["face"]
            val overlays = when (val value = p["overlays"]) {
                null -> emptyList()
                is List<*> -> value.mapIndexedNotNull { j, raw ->
                    val at = "$where, overlay ${j + 1}"
                    when (val decoded = tile(raw, at, problems, overlay = true)) {
                        is AndroidTile -> decoded
                        null -> null
                        else -> null.also { problems += "$at: an overlay takes an Android widget id" }
                    }
                }
                else -> emptyList<AndroidTile>().also { problems += "$where: overlays takes a list of Android widgets" }
            }
            if (face != null) {
                if (face is String && face.isNotBlank()) pages += FacePage(face, overlays) else problems += "$where: face takes a widget file name in quotes"
            } else if (p["overlays"] != null) problems += "$where: overlays must be attached to a face"
            val tiles = p["tiles"]
            if (tiles != null) {
                if (face != null) problems += "$where: a face fills its page; its tiles went on the next"
                if (tiles !is List<*>) {
                    problems += "$where: tiles takes a list, [ { widget = \"…\" }, … ]"
                } else {
                    val decoded = tiles.mapIndexedNotNull { j, t -> tile(t, "$where, tile ${j + 1}", problems) }
                    if (decoded.isNotEmpty()) pages += TilePage(decoded)
                }
            }
        }
        return HomeLayout(cols, pages)
    }

    private fun tile(
        t: Any?,
        where: String,
        problems: MutableList<String>,
        overlay: Boolean = false,
    ): Tile? {
        if (t !is Map<*, *>) {
            problems += "$where: write a tile as { widget = \"…\" }, { app = \"…\" }, { folder = \"…\", apps = [...] } or { android = \"…\", id = 42 }"
            return null
        }
        val kinds = listOf("widget", "app", "folder", "android").filter { it in t }
        if (kinds.size != 1) {
            problems += "$where: a tile is one of widget, app, folder or android"
            return null
        }
        val kind = kinds[0]
        val known = setOf(kind, "x", "y", "w", "h") + when (kind) {
            "folder" -> setOf("apps")
            "android" -> if (overlay) setOf("id", "frame") else setOf("id")
            else -> emptySet()
        }
        for (k in t.keys) if (k !in known) problems += "$where: $k isn't a $kind tile's"
        val name = t[kind] as? String
        if (name == null || (kind != "folder" && name.isBlank())) {
            problems += "$where: $kind takes a name in quotes"
            return null
        }
        val cell = cell(t, kind == "widget" || kind == "android", where, problems)
        return when (kind) {
            "widget" -> WidgetTile(name, cell)
            "app" -> AppTile(name, cell)
            "android" -> {
                val id = (t["id"] as? Double)
                    ?.takeIf { it == Math.rint(it) && it >= Int.MIN_VALUE && it <= Int.MAX_VALUE && it != 0.0 }
                    ?.toInt()
                if (id == null) {
                    problems += "$where: id takes the Android widget's nonzero integer id from this phone"
                    null
                } else {
                    val rawFrame = t["frame"].takeIf { overlay }
                    val frame = (rawFrame as? List<*>)?.takeIf { it.size == 4 && it.all { word -> word is String } }
                        ?.filterIsInstance<String>()?.let(FaceFrame::parse)
                    if (rawFrame != null && (frame == null || setOf("x", "y", "w", "h").any(t::containsKey))) {
                        problems += "$where: frame takes four measures in quotes and replaces x, y, w and h"
                        return null
                    }
                    AndroidTile(name, id, cell, frame)
                }
            }
            else -> {
                val apps = (t["apps"] as? List<*>)?.filterIsInstance<String>()?.filter { it.isNotBlank() }.orEmpty()
                if (t["apps"] !is List<*> || apps.size != (t["apps"] as List<*>).size) problems += "$where: apps takes a list of apps in quotes"
                FolderTile(name.trim().ifEmpty { null }, apps, cell)
            }
        }
    }

    private fun cell(
        t: Map<*, *>,
        sized: Boolean,
        where: String,
        problems: MutableList<String>,
    ): Cell? {
        fun get(
            key: String,
            min: Int,
        ): Int? {
            val v = t[key] ?: return null
            return whole(v)?.takeIf { it >= min } ?: null.also { problems += "$where: $key takes a whole number from $min" }
        }
        val x = get("x", 0)
        val y = get("y", 0)
        val w = if (sized) get("w", 1) else null
        val h = if (sized) get("h", 1) else null
        if (x == null || y == null) {
            if ("x" in t || "y" in t || w != null || h != null) problems += "$where: x and y place it, both or neither; it took the first free spot"
            return null
        }
        if ((w == null) != (h == null)) problems += "$where: w and h size it, both or neither"
        return Cell(x, y, if (w != null && h != null) w else 0, if (w != null && h != null) h else 0)
    }

    private fun whole(v: Any) = (v as? Double)?.takeIf { it == Math.rint(it) && kotlin.math.abs(it) < 1e6 }?.toInt()
}
