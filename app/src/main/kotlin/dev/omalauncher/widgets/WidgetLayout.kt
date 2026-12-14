package dev.omalauncher.widgets

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import dev.omalauncher.appwidgets.WidgetGrid
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import org.json.JSONObject

data class Cell(
    val x: Int,
    val y: Int,
    val w: Int,
    val h: Int,
) {
    val right get() = x + w
    val bottom get() = y + h

    fun overlaps(o: Cell) = x < o.right && o.x < right && y < o.bottom && o.y < bottom

    fun rescaled(
        from: Int,
        to: Int,
        minWidth: Int = 1,
        resizable: Boolean = true,
    ): Cell {
        if (!resizable) return Cell(if (from == to) x else minOf(x * to / from, to - 1), y, 1, 1)
        if (from == to) return this
        val x = x * to / from
        // A tile in layout.toml can start past its own columns, so x can be at or past the new edge.
        val w = maxOf((w * to / from).coerceIn(1, (to - x).coerceAtLeast(1)), minWidth.coerceAtMost(to))
        return copy(x = x.coerceAtMost(to - w), w = w)
    }
}

const val FACE_PAGE = 0

fun isFacePage(page: Int) = page <= FACE_PAGE

/** A saved layout that doesn't say its columns has this many. */
const val CLASSIC_COLUMNS = 6

/** [key] names it in saved data and in layout.toml's `[cover]` and `[unfolded]` sections. */
enum class Screen(
    val key: String,
    val ownColumns: Boolean = false,
) {
    MAIN("main"),
    COVER("cover"),
    UNFOLDED("unfolded", ownColumns = true),
    ;

    fun fromMain(page: Int) = if (this == UNFOLDED && page >= 1) (page + 1) / 2 else page
}

fun seedUnfolded(
    main: List<Triple<String, Int, Cell?>>,
    mainColumns: Int,
    columns: Int,
    columnsOn: (Int) -> Int = { mainColumns },
    minWidth: (String) -> Int,
): Map<String, Pair<Int, Cell?>> {
    val kept = HashMap<Int, MutableList<Cell>>()
    return main.associate { (key, page, cell) ->
        val to = Screen.UNFOLDED.fromMain(page)
        val source = columnsOn(page)
        val placed =
            cell
                ?.takeIf { page >= 1 }
                ?.let { if (page % 2 == 0) it.copy(x = it.x + source) else it }
                ?.rescaled(2 * source, columns, minWidth(key))
                ?.takeIf { c -> kept[to].orEmpty().none { it.overlaps(c) } }
                ?.also { kept.getOrPut(to) { ArrayList() } += it }
        key to (to to placed)
    }
}

internal fun rescaleCells(
    cells: MutableMap<String, Cell>,
    from: Int,
    to: Int,
    items: List<HomeItem>,
    keep: Set<String> = emptySet(),
) {
    if (cells.isEmpty()) return
    val byKey = buildMap {
        for (item in items) {
            put(item.key, item)
            if (item is Folder) for (app in item.apps) put(app.key, app)
        }
    }
    for ((key, cell) in cells.toMap()) {
        if (key in keep) continue
        val item = byKey[key]
        val scaled = cell.rescaled(from, to, item?.minSize?.first ?: 1, resizable = item !is Shortcut && item !is Folder)
        if (scaled != cell) cells[key] = scaled
    }
}

internal fun regridCells(
    cellsOf: Map<Screen, MutableMap<String, Cell>>,
    screen: Screen,
    from: Int,
    to: Int,
    style: Style = Style(),
    itemsByPageOn: (Screen) -> Map<Int, List<HomeItem>>,
) {
    val affected = Screen.entries.filter { if (screen.ownColumns) it == screen else !it.ownColumns }
    for (target in affected) {
        val cells = cellsOf.getValue(target)
        if (cells.isEmpty()) continue
        val pages = itemsByPageOn(target)
        val independent = pages.keys.filterTo(HashSet()) { style.pageDesign(it, target).columns != null }
        val keep = buildSet {
            for (page in independent) for (item in pages.getValue(page)) {
                add(item.key)
                if (item is Folder) item.apps.mapTo(this) { it.key }
            }
        }
        rescaleCells(cells, from, to, pages.values.flatten(), keep)
        for ((page, items) in pages) {
            if (page in independent) continue
            val kept = ArrayList<Cell>()
            for (item in items) {
                val c = cells[item.key]?.let { if (item.resizable) it else it.copy(w = 1, h = 1) } ?: continue
                if (kept.any { it.overlaps(c) }) cells.remove(item.key) else kept += c
            }
        }
    }
}

private fun freeCellFor(size: Pair<Int, Int>?, others: List<Cell>, cols: Int, rows: Int): Cell? {
    val (pw, ph) = size ?: (cols / 2 to 3)
    val w = pw.coerceIn(1, cols)
    val h = ph.coerceIn(1, rows)
    for (y in 0..rows - h) for (x in 0..cols - w) {
        val c = Cell(x, y, w, h)
        if (others.none { it.overlaps(c) }) return c
    }
    return null
}

internal fun WidgetEngine.tilePageNear(source: Int, size: Pair<Int, Int>?): Int =
    tilePageNear(source, pages, ::itemsOn, size, layout.grid, { layout.cell(it) }, layout::gridForPage)

internal fun tilePageNear(
    source: Int,
    pages: List<Int>,
    itemsOn: (Int) -> List<HomeItem>,
    size: Pair<Int, Int>?,
    grid: Pair<Int, Int>?,
    cell: (String) -> Cell?,
    gridForPage: (Int) -> Pair<Int, Int>? = { grid },
): Int {
    fun accepts(page: Int): Boolean {
        if (isFacePage(page)) return false
        val items = itemsOn(page)
        if (items.any { it.isFace }) return false
        val (cols, rows) = gridForPage(page) ?: return true
        val occupied = items.mapNotNullTo(ArrayList()) { item ->
            cell(item.key)?.let { if (item.resizable) it else it.copy(w = 1, h = 1) }
        }
        for (item in items) {
            if (cell(item.key) == null) occupied.add(freeCellFor(item.size, occupied, cols, rows) ?: return false)
        }
        return freeCellFor(size, occupied, cols, rows) != null
    }
    if (accepts(source)) return source
    val index = pages.indexOf(source)
    for (distance in 1..pages.size) {
        pages.getOrNull(index + distance)?.takeIf(::accepts)?.let { return it }
        pages.getOrNull(index - distance)?.takeIf(::accepts)?.let { return it }
    }
    val last = pages.lastOrNull() ?: 0
    return if (last == Int.MAX_VALUE) (1..last).first { it !in pages } else maxOf(1, last + 1)
}

internal class PageMeasurements(
    private val page: Int,
    val active: WidgetGrid,
    private val pages: Map<Int, WidgetGrid>,
) {
    fun geometry(page: Int) = if (page == this.page) active else pages[page] ?: pages[FACE_PAGE] ?: active
}

class WidgetLayout(
    context: Context,
    private val style: () -> Style = { Style() },
) {
    private val prefs = context.getSharedPreferences("widget_grid", Context.MODE_PRIVATE)
    private val cellsOf = Screen.entries.associateWith { mutableStateMapOf<String, Cell>() }
    private val pagesOf = Screen.entries.associateWith { java.util.concurrent.ConcurrentHashMap<String, Int>() }

    var screen: Screen by mutableStateOf(Screen.MAIN)
        private set

    var pageStamp by mutableIntStateOf(0)
        private set

    private val cells get() = cellsOf.getValue(screen)
    private val pages get() = pagesOf.getValue(screen)

    fun has(screen: Screen) = cellsOf.getValue(screen).isNotEmpty() || pagesOf.getValue(screen).isNotEmpty()

    fun show(screen: Screen) {
        if (screen == this.screen) return
        this.screen = screen
        pageStamp++
    }

    fun reset(screen: Screen) {
        cellsOf.getValue(screen).clear()
        pagesOf.getValue(screen).clear()
        pageStamp++
        save()
    }

    private val columnsBy = Screen.entries.filter { it.ownColumns }.associateWith { mutableIntStateOf(CLASSIC_COLUMNS) }
    private var mainColumns by mutableIntStateOf(CLASSIC_COLUMNS)

    fun columnsOf(screen: Screen) = columnsBy[screen]?.intValue ?: mainColumns

    val columns get() = columnsOf(screen)

    fun columnsForPage(page: Int, screen: Screen = this.screen) = style().pageDesign(page, screen).columns ?: columnsOf(screen)

    internal fun installGrid(columns: Int, positions: Map<Screen, Map<String, GridPosition>>, shortcuts: Set<String>) {
        mainColumns = columns
        for ((target, values) in positions) {
            val pages = pagesOf.getValue(target)
            val cells = cellsOf.getValue(target)
            for ((key, position) in values) {
                if (position.cell == null) cells.remove(key) else cells[key] = position.cell
                if (target == Screen.MAIN && key in shortcuts) continue
                if (position.inherit) pages.remove(key) else pages[key] = position.page
            }
        }
        pageStamp++
        save()
    }

    private var androidWidgets by mutableStateOf(emptyMap<String, AndroidWidgetItem>())
    internal val androidWidgetKeys get() = androidWidgets.keys

    init {
        readWidgetGrid(prefs.getString(LAYOUT, null))?.let { data ->
            androidWidgets = data.androidWidgetSlots()
            mainColumns = savedColumns(data, Screen.MAIN)
            for ((screen, c) in columnsBy) c.intValue = savedColumns(data, screen)
            load(data)
        }
    }

    internal fun androidItems(screen: Screen): List<AndroidWidgetItem> {
        if (androidWidgets.isEmpty()) return emptyList()
        pageStamp
        return androidWidgets.values.map { item ->
            val size = cell(item.key, screen)?.let { it.w to it.h } ?: item.size
            item.copy(page = pageOn(item.key, 1, screen), size = size)
        }
    }

    internal fun putAndroidWidget(item: AndroidWidgetItem, cell: Cell, screen: Screen): Boolean {
        val old = androidWidgets[item.key]
        if (old != null && (old.provider != item.provider || old.profile != item.profile)) return false
        androidWidgets = androidWidgets + (item.key to item.copy(page = 1))
        set(item.key, cell, screen)
        setPage(item.key, item.page, screen)
        return true
    }

    internal fun addAndroidCopies(copies: List<AndroidWidgetItem>) {
        androidWidgets = androidWidgets + copies.associate { it.key to it.copy(page = 1) }
    }

    internal fun replaceAndroidWidgets(items: List<AndroidWidgetItem>) {
        val previous = androidWidgets
        val next = items.associate { item ->
            val old = previous[item.key]?.takeIf { it.provider == item.provider && it.profile == item.profile }
            item.key to item.copy(page = 1, minSize = old?.minSize ?: item.minSize)
        }
        for (key in previous.keys - next.keys) forget(key)
        for (item in items) pagesOf.getValue(Screen.MAIN)[item.key] = item.page
        androidWidgets = next
        if (previous.isNotEmpty() || next.isNotEmpty()) pageStamp++
    }

    private fun suffix(screen: Screen) = if (screen == Screen.MAIN) "" else "_${screen.key}"

    /** One saved before [screen] had its own columns has the main grid's. */
    private fun savedColumns(
        data: JSONObject,
        screen: Screen,
    ): Int {
        val main = data.optInt("columns", CLASSIC_COLUMNS).takeIf { it > 0 } ?: CLASSIC_COLUMNS
        return if (screen.ownColumns) data.optInt("columns${suffix(screen)}", main).takeIf { it > 0 } ?: main else main
    }

    private fun load(data: JSONObject) {
        // The main screen's keys are "cells" and "pages", as saved before there were two screens.
        for (screen in Screen.entries) {
            val suffix = suffix(screen)
            data.optJSONObject("cells$suffix")?.mapEntries { _, c -> Cell(c.getInt("x"), c.getInt("y"), c.getInt("w"), c.getInt("h")) }?.let(cellsOf.getValue(screen)::putAll)
            data.optJSONObject("pages$suffix")?.let { p -> for (k in p.keys()) pagesOf.getValue(screen)[k] = p.optInt(k, 1) }
        }
    }

    fun seed(
        screen: Screen,
        seed: Map<String, Pair<Int, Cell?>>,
    ) {
        val cells = cellsOf.getValue(screen)
        val pages = pagesOf.getValue(screen)
        for ((key, at) in seed) {
            pages[key] = at.first
            at.second?.let { cells[key] = it }
        }
        pageStamp++
        save()
    }

    internal fun restoreShortcutSizes(shortcuts: List<HomeItem>) {
        for ((screen, cells) in cellsOf) {
            val columns = columnsOf(screen)
            rescaleCells(cells, columns, columns, shortcuts)
        }
    }

    fun regrid(
        to: Int,
        itemsByPageOn: (Screen) -> Map<Int, List<HomeItem>>,
        screen: Screen = Screen.MAIN,
    ) {
        val from = columnsOf(screen)
        if (to == from) return
        regridCells(cellsOf, screen, from, to, style(), itemsByPageOn)
        columnsBy[screen]?.let { it.intValue = to } ?: run { mainColumns = to }
        save()
    }

    fun page(
        name: String,
        screen: Screen = this.screen,
    ): Int? = pagesOf.getValue(screen)[name]

    fun chosenPage(
        name: String,
        screen: Screen = this.screen,
    ): Int? = pagesOf.getValue(screen)[name] ?: if (screen == Screen.MAIN) null else pagesOf.getValue(Screen.MAIN)[name]?.let(screen::fromMain)

    fun pageOn(
        name: String,
        filePage: Int,
        screen: Screen = this.screen,
    ): Int = chosenPage(name, screen) ?: screen.fromMain(filePage)

    fun setPage(
        name: String,
        page: Int,
        screen: Screen = this.screen,
    ) {
        pagesOf.getValue(screen)[name] = page
        pageStamp++
        save()
    }

    fun cell(
        name: String,
        screen: Screen = this.screen,
    ) = cellsOf.getValue(screen)[name]

    fun set(
        name: String,
        cell: Cell,
        screen: Screen = this.screen,
    ) {
        val cells = cellsOf.getValue(screen)
        if (cells[name] != cell) cells[name] = cell
    }

    fun portraitRows(size: String) = prefs.getInt(PORTRAIT_ROWS + size, 0).takeIf { it > 0 }

    fun setPortraitRows(
        size: String,
        rows: Int,
    ) {
        if (portraitRows(size) != rows) prefs.edit { putInt(PORTRAIT_ROWS + size, rows) }
    }

    @Volatile private var measurements: PageMeasurements? = null

    internal fun measure(page: Int, grid: WidgetGrid, pages: Map<Int, WidgetGrid>) {
        measurements = PageMeasurements(page, grid, pages)
    }

    internal val geometry get() = measurements?.active
    internal fun geometryForPage(page: Int) = measurements?.geometry(page)
    val grid get() = geometry?.let { it.columns to it.rows }
    fun gridForPage(page: Int) = geometryForPage(page)?.let { it.columns to it.rows }

    fun owner(items: List<HomeItem>): HomeItem? {
        val face = items.filter { it.isFace }.sortedBy { !pages.containsKey(it.key) }.firstOrNull() ?: return null
        return face.takeIf { items.none { !it.isFace && cells[it.key] != null } }
    }

    /** Never rewrites saved cells: a page made small for a while (keyboard, rotation) must not destroy the user's layout. */
    fun place(
        items: List<HomeItem>,
        cols: Int,
        rows: Int,
    ): List<HomeItem> {
        val owner = owner(items)
        if (owner != null) return items.filter { it.key != owner.key }
        var changed = false
        val homeless = ArrayList<HomeItem>()
        for (item in items) {
            if (item.isFace) {
                homeless += item
                continue
            }
            if (cells[item.key] != null) continue
            val spot = freeSpot(item, items, cols, rows)
            if (spot == null) {
                homeless += item
                continue
            }
            cells[item.key] = spot
            changed = true
        }
        if (changed) save()
        return homeless
    }

    fun claim(
        item: HomeItem,
        others: List<HomeItem>,
        page: Int,
    ): Boolean {
        val (cols, rows) = gridForPage(page) ?: return false
        val rest = others.filter { it.key != item.key }
        if (item.isFace) return rest.isEmpty()
        if (rest.any { it.isFace } || item.minSize.first > cols || item.minSize.second > rows) return false
        place(rest, cols, rows)
        cells[item.key] = freeSpot(item, others, cols, rows) ?: return false
        save()
        return true
    }

    private fun freeSpot(
        item: HomeItem,
        items: List<HomeItem>,
        cols: Int,
        rows: Int,
    ): Cell? {
        // Shortcuts always show as 1x1, whatever an old saved cell says.
        val others = items.mapNotNull { other -> if (other.key == item.key) null else cells[other.key]?.let { if (other.resizable) it else it.copy(w = 1, h = 1) } }
        return freeCellFor(item.size, others, cols, rows)
    }

    fun clearCell(
        name: String,
        screen: Screen = this.screen,
    ) {
        cellsOf.getValue(screen).remove(name)
    }

    private fun forget(name: String) {
        for (c in cellsOf.values) c.remove(name)
        for (p in pagesOf.values) p.remove(name)
    }

    fun remove(name: String) {
        if (name in androidWidgets) androidWidgets = androidWidgets - name
        forget(name)
        pageStamp++
        save()
    }

    @Volatile var pageSize: Pair<Int, Int>? = null

    val turned get() = geometry?.turned == true

    fun tilePx(
        cells: Pair<Int, Int>,
        metrics: android.util.DisplayMetrics,
        page: Int? = null,
    ): Pair<Int, Int> {
        (page?.let(::geometryForPage) ?: geometry)?.let { return it.tilePx(cells) }
        val gap = Math.round(6 * metrics.density)
        val cols = if (page == null) columns else columnsForPage(page)
        val cell = (metrics.widthPixels - gap) / cols.toFloat()
        return (cells.first * cell).toInt() - gap to (cells.second * cell).toInt() - gap
    }

    fun pagePx(metrics: android.util.DisplayMetrics) = pageSize ?: (metrics.widthPixels to (metrics.heightPixels * 0.8f).toInt())

    fun save() {
        val data = JSONObject().put("columns", mainColumns)
        for ((screen, c) in columnsBy) data.put("columns${suffix(screen)}", c.intValue)
        for (screen in Screen.entries) {
            val suffix = suffix(screen)
            val json = JSONObject()
            for ((name, c) in cellsOf.getValue(screen)) json.put(name, JSONObject().put("x", c.x).put("y", c.y).put("w", c.w).put("h", c.h))
            data.put("cells$suffix", json).put("pages$suffix", JSONObject(pagesOf.getValue(screen) as Map<*, *>))
        }
        data.putWidgetSlots(androidWidgets.values)
        prefs.edit { putString(LAYOUT, Versioned.write(GRID_VERSION, data)) }
        onSave()
    }

    var onSave: () -> Unit = {}

    private companion object {
        const val LAYOUT = "layout"
        const val PORTRAIT_ROWS = "portrait_rows_"
    }
}
