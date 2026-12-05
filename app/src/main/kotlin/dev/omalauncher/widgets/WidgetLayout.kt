package dev.omalauncher.widgets

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntRect
import androidx.core.content.edit
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapEntries
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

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
    ): Cell {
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

internal data class HomeGridMetrics(
    val screen: Screen,
    val columns: Int,
    val rows: Int,
    val geometry: Triple<Float, Float, Int>,
    val turned: Boolean,
    val viewport: FaceViewport? = null,
    val minimumRows: Int = rows,
) {
    fun withUsedRows(used: Int): HomeGridMetrics {
        val view = viewport ?: return this
        val next = maxOf(minimumRows, used)
        if (next == rows) return this
        val (w, h, gap) = geometry
        val changed = if (turned) Triple((view.width + gap) / next.toFloat(), h, gap) else Triple(w, (view.height + gap) / next.toFloat(), gap)
        return copy(rows = next, geometry = changed)
    }

    fun fitCell(cell: Cell): Cell {
        val w = cell.w.coerceIn(1, columns)
        val h = cell.h.coerceIn(1, rows)
        return Cell(cell.x.coerceIn(0, columns - w), cell.y.coerceIn(0, rows - h), w, h)
    }

    fun gridRect(cell: Cell): androidx.compose.ui.unit.IntRect? {
        val at = viewport ?: return null
        val (w, h, gap) = geometry
        val c = fitCell(cell)
        val x = if (turned) c.y else c.x
        val y = if (turned) c.x else c.y
        val cols = if (turned) c.h else c.w
        val rows = if (turned) c.w else c.h
        return androidx.compose.ui.unit.IntRect(
            (at.left + x * w).roundToInt(), (at.top + y * h).roundToInt(),
            (at.left + (x + cols) * w - gap).roundToInt(), (at.top + (y + rows) * h - gap).roundToInt(),
        )
    }
}

fun seedUnfolded(
    main: List<Triple<String, Int, Cell?>>,
    mainColumns: Int,
    columns: Int,
    faceLayers: Set<String> = emptySet(),
    minWidth: (String) -> Int,
): Map<String, Pair<Int, Cell?>> {
    val kept = HashMap<Int, MutableList<Cell>>()
    return main.associate { (key, page, cell) ->
        val to = Screen.UNFOLDED.fromMain(page)
        val placed =
            cell
                ?.takeIf { page >= 1 || key in faceLayers }
                ?.let { if (key !in faceLayers && page % 2 == 0) it.copy(x = it.x + mainColumns) else it }
                ?.rescaled(if (key in faceLayers) mainColumns else 2 * mainColumns, columns, minWidth(key))
                ?.takeIf { c -> kept[to].orEmpty().none { it.overlaps(c) } }
                ?.also { kept.getOrPut(to) { ArrayList() } += it }
        key to (to to placed)
    }
}

class WidgetLayout(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("widget_grid", Context.MODE_PRIVATE)
    private val framesOf = Screen.entries.associateWith { mutableStateMapOf<String, FaceFrame>() }
    private val cellsOf = Screen.entries.associateWith { mutableStateMapOf<String, Cell>() }
    private val pagesOf = Screen.entries.associateWith { java.util.concurrent.ConcurrentHashMap<String, Int>() }

    var screen: Screen by mutableStateOf(Screen.MAIN)
        private set

    var pageStamp by mutableIntStateOf(0)
        private set

    private val cells get() = cellsOf.getValue(screen)
    private val pages get() = pagesOf.getValue(screen)

    fun has(screen: Screen) = cellsOf.getValue(screen).isNotEmpty() || pagesOf.getValue(screen).isNotEmpty() || framesOf.getValue(screen).isNotEmpty()

    fun show(screen: Screen) {
        if (screen == this.screen) return
        this.screen = screen
        pageStamp++
    }

    fun reset(screen: Screen) {
        cellsOf.getValue(screen).clear()
        framesOf.getValue(screen).clear()
        pagesOf.getValue(screen).clear()
        pageStamp++
        save()
    }

    private val columnsBy = Screen.entries.filter { it.ownColumns }.associateWith { mutableIntStateOf(CLASSIC_COLUMNS) }
    private var mainColumns by mutableIntStateOf(CLASSIC_COLUMNS)

    fun columnsOf(screen: Screen) = columnsBy[screen]?.intValue ?: mainColumns

    val columns get() = columnsOf(screen)

    init {
        (Versioned.read(prefs.getString(LAYOUT, null), VERSION) as? JSONObject)?.let { data ->
            mainColumns = savedColumns(data, Screen.MAIN)
            for ((screen, c) in columnsBy) c.intValue = savedColumns(data, screen)
            load(data)
        }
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
            data.optJSONObject("frames$suffix")?.let { frames ->
                for (key in frames.keys()) {
                    val words = frames.optJSONArray(key) ?: continue
                    FaceFrame.parse(List(words.length().coerceAtMost(5)) { words.optString(it) })?.let { setFaceFrame(key, it, screen) }
                }
            }
            data.optJSONObject("pages$suffix")?.let { p -> for (k in p.keys()) pagesOf.getValue(screen)[k] = p.optInt(k, 1) }
        }
    }

    fun seed(
        screen: Screen,
        seed: Map<String, Pair<Int, Cell?>>,
    ) {
        val pages = pagesOf.getValue(screen)
        for ((key, at) in seed) {
            pages[key] = at.first
            at.second?.let { set(key, it, screen) }
        }
        pageStamp++
        save()
    }

    fun regrid(
        to: Int,
        tiles: List<List<HomeItem>>,
        screen: Screen = Screen.MAIN,
    ) {
        val from = columnsOf(screen)
        if (to == from) return
        val minWidth = tiles.flatten().associate { it.key to it.minSize.first }
        val on = Screen.entries.filter { if (screen.ownColumns) it == screen else !it.ownColumns }
        for (s in on) {
            val screenCells = cellsOf.getValue(s)
            for ((key, c) in screenCells.toMap()) screenCells[key] = c.rescaled(from, to, minWidth[key] ?: 1)
        }
        columnsBy[screen]?.let { it.intValue = to } ?: run { mainColumns = to }
        val cells = cellsOf.getValue(screen)
        for (items in tiles) {
            val kept = ArrayList<Cell>()
            for (item in items) {
                val c = cells[item.key]?.let { if (item.resizable) it else it.copy(w = 1, h = 1) } ?: continue
                if (kept.any { it.overlaps(c) }) cells.remove(item.key) else kept += c
            }
        }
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
        framesOf.getValue(screen).remove(name)
        val cells = cellsOf.getValue(screen)
        if (cells[name] != cell) cells[name] = cell
    }

    fun faceFrame(name: String, screen: Screen = this.screen) = framesOf.getValue(screen)[name]

    fun setFaceFrame(name: String, frame: FaceFrame?, screen: Screen = this.screen) {
        if (frame == null) {
            framesOf.getValue(screen).remove(name)
        } else {
            clearCell(name, screen)
            if (faceFrame(name, screen) != frame) framesOf.getValue(screen)[name] = frame
        }
    }

    fun portraitRows(size: String) = prefs.getInt(PORTRAIT_ROWS + size, 0).takeIf { it > 0 }

    fun setPortraitRows(
        size: String,
        rows: Int,
    ) {
        if (portraitRows(size) != rows) prefs.edit { putInt(PORTRAIT_ROWS + size, rows) }
    }

    var grid: Pair<Int, Int>? = null
        private set

    @Volatile internal var tileMetrics: HomeGridMetrics? = null

    @Volatile internal var faceMetrics: HomeGridMetrics? = null

    internal fun measured(face: Boolean): HomeGridMetrics? =
        (if (face) faceMetrics else tileMetrics)?.takeIf { it.screen == screen && it.columns == columns }

    internal fun displayedFaceFrames(items: List<HomeItem>, metrics: HomeGridMetrics): List<Pair<AndroidWidget, IntRect>> {
        val view = metrics.viewport ?: return emptyList()
        val layers = faceLayersForDrawing(items)
        val frames = layers.mapNotNull { item -> faceFrame(item.key, metrics.screen)?.let { item.id to it } }.toMap()
        if (frames.isEmpty()) return emptyList()
        val fixed = layers.mapNotNull { item -> cell(item.key, metrics.screen)?.let(metrics::gridRect) }
        val visible = resolveFaceFrames(view, fixed, frames)
        return layers.mapNotNull { item -> visible[item.id]?.let { item to it } }
    }

    internal fun faceFrameObstacles(items: List<HomeItem>, metrics: HomeGridMetrics, except: String? = null): List<IntRect> {
        val view = metrics.viewport ?: return emptyList()
        val remaining = if (except == null) items else items.filterNot { it.key == except }
        val anchored = remaining.mapNotNull { faceFrame(it.key, metrics.screen)?.resolve(view, fit = true) }
        val displayed = displayedFaceFrames(remaining, metrics).map { it.second }
        return (anchored + displayed).distinct()
    }

    internal fun usedRows(items: Iterable<HomeItem>, screen: Screen = this.screen): Int =
        items.maxOfOrNull { item -> cell(item.key, screen)?.let { if (item.resizable) it.bottom else it.y + 1 } ?: 0 } ?: 0

    fun owner(items: List<HomeItem>, screen: Screen = this.screen): HomeItem? {
        val pages = pagesOf.getValue(screen)
        val cells = cellsOf.getValue(screen)
        val face = items.filter { it.isFace }.sortedBy { !pages.containsKey(it.key) }.firstOrNull() ?: return null
        return face.takeIf { items.none { !it.isFace && it !is AndroidWidget && cells[it.key] != null } }
    }

    /** Never rewrites saved cells: a page made small for a while (keyboard, rotation) must not destroy the user's layout. */
    fun place(
        items: List<HomeItem>,
        cols: Int,
        rows: Int,
    ): List<HomeItem> {
        grid = cols to rows
        val owner = owner(items)
        val available = if (owner == null) items else items.filter(HomeItem::isFaceLayer)
        val displaced = relocateAndroidWidgets(available)
        var changed = displaced.isNotEmpty()
        val homeless = ArrayList<HomeItem>()
        for (item in items) {
            if (item.key == owner?.key) continue
            if (item.isFace || (owner != null && !item.isFaceLayer) || (owner == null && item.isFaceLayer && isFacePage(item.page))) {
                homeless += item
                continue
            }
            if ((owner != null && faceFrame(item.key) != null) || cells[item.key] != null) continue
            val spot = freeSpot(item, available, cols, rows, displaced[item.key])
            if (spot == null) {
                homeless += item
                continue
            }
            set(item.key, spot)
            changed = true
        }
        if (changed) save()
        return homeless
    }

    private fun relocateAndroidWidgets(items: List<HomeItem>): Map<String, Pair<Int, Int>> {
        val widgets = items.filterIsInstance<AndroidWidget>()
        if (widgets.isEmpty()) return emptyMap()
        val occupied = items.filterNot { it is AndroidWidget }.mapNotNull { item ->
            cells[item.key]?.let { if (item.resizable) it else it.copy(w = 1, h = 1) }
        }.toMutableList()
        val displaced = HashMap<String, Pair<Int, Int>>()
        for (widget in widgets) {
            val cell = cells[widget.key] ?: continue
            if (occupied.any { it.overlaps(cell) }) {
                displaced[widget.key] = cell.w to cell.h
                cells.remove(widget.key)
            } else {
                occupied += cell
            }
        }
        return displaced
    }

    fun claim(
        item: HomeItem,
        others: List<HomeItem>,
    ): Boolean {
        val rest = others.filter { it.key != item.key }
        if (item.isFace) return rest.isEmpty()
        val owner = owner(rest)
        if (rest.any { it.isFace } && (owner == null || !item.isFaceLayer)) return false
        val (cols, rows) = measured(owner != null)?.let { it.columns to it.rows } ?: grid ?: return false
        place(rest, cols, rows)
        val spot = freeSpot(item, if (owner == null) others else others.filter(HomeItem::isFaceLayer), cols, rows) ?: return false
        set(item.key, spot)
        save()
        return true
    }

    private fun freeSpot(
        item: HomeItem,
        items: List<HomeItem>,
        cols: Int,
        rows: Int,
        preferredSize: Pair<Int, Int>? = null,
    ): Cell? {
        // Shortcuts always show as 1x1, whatever an old saved cell says.
        val others = items.mapNotNull { other -> if (other.key == item.key) null else cells[other.key]?.let { if (other.resizable) it else it.copy(w = 1, h = 1) } }
        val (pw, ph) = preferredSize ?: item.size ?: (cols / 2 to 3)
        val w = pw.coerceIn(1, cols)
        val h = ph.coerceIn(1, rows)
        val metrics = measured(face = true)?.takeIf { item.isFaceLayer && it.columns == cols && it.rows == rows }
        val free = metrics?.let { faceFrameObstacles(items, it, except = item.key) }.orEmpty()
        return kwgtFreeCell(cols, rows, w, h, others, fits = { c ->
            val rect = if (free.isEmpty()) null else metrics?.gridRect(c)
            rect == null || free.none(rect::intersectsFrame)
        })
    }

    fun clearCell(
        name: String,
        screen: Screen = this.screen,
    ) {
        cellsOf.getValue(screen).remove(name)
    }

    internal fun copyPlacement(from: String, to: String): Boolean {
        val previous = Screen.entries.associateWith { Triple(cell(to, it), page(to, it), faceFrame(to, it)) }
        for (screen in Screen.entries) {
            cell(from, screen)?.let { set(to, it, screen) }
            faceFrame(from, screen)?.let { setFaceFrame(to, it, screen) }
            page(from, screen)?.let { pagesOf.getValue(screen)[to] = it }
        }
        if (!layoutEditor().commit()) {
            for ((screen, at) in previous) {
                val (cell, page, frame) = at
                setFaceFrame(to, frame, screen)
                if (cell == null) clearCell(to, screen) else set(to, cell, screen)
                val pages = pagesOf.getValue(screen)
                if (page == null) pages.remove(to) else pages[to] = page
            }
            return false
        }
        pageStamp++
        return true
    }

    fun remove(name: String) {
        for (c in cellsOf.values) c.remove(name)
        for (f in framesOf.values) f.remove(name)
        for (p in pagesOf.values) p.remove(name)
        pageStamp++
        save()
    }

    @Volatile var geometry: Triple<Float, Float, Int>? = null

    @Volatile var pageSize: Pair<Int, Int>? = null

    @Volatile var turned = false

    fun tilePx(
        cells: Pair<Int, Int>,
        metrics: android.util.DisplayMetrics,
    ): Pair<Int, Int> {
        val (cellW, cellH, gap) =
            geometry ?: run {
                val gap = Math.round(6 * metrics.density)
                val cell = (metrics.widthPixels - gap) / columns.toFloat()
                Triple(cell, cell, gap)
            }
        val (across, down) = if (turned) cells.second to cells.first else cells
        return (across * cellW).toInt() - gap to (down * cellH).toInt() - gap
    }

    fun pagePx(metrics: android.util.DisplayMetrics) = pageSize ?: (metrics.widthPixels to (metrics.heightPixels * 0.8f).toInt())

    fun save() {
        layoutEditor().apply()
        onSave()
    }

    private fun layoutEditor(): android.content.SharedPreferences.Editor {
        val data = JSONObject().put("columns", mainColumns)
        for ((screen, c) in columnsBy) data.put("columns${suffix(screen)}", c.intValue)
        for (screen in Screen.entries) {
            val suffix = suffix(screen)
            val json = JSONObject()
            for ((name, c) in cellsOf.getValue(screen)) json.put(name, JSONObject().put("x", c.x).put("y", c.y).put("w", c.w).put("h", c.h))
            val frames = JSONObject()
            for ((name, frame) in framesOf.getValue(screen)) frames.put(name, JSONArray(frame.words))
            if (frames.length() > 0) data.put("frames$suffix", frames)
            data.put("cells$suffix", json).put("pages$suffix", JSONObject(pagesOf.getValue(screen) as Map<*, *>))
        }
        return prefs.edit().putString(LAYOUT, Versioned.write(VERSION, data))
    }

    var onSave: () -> Unit = {}

    private companion object {
        const val LAYOUT = "layout"
        const val VERSION = 1
        const val PORTRAIT_ROWS = "portrait_rows_"
    }
}
