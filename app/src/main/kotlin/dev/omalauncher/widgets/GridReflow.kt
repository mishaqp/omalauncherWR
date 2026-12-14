package dev.omalauncher.widgets

internal typealias GridLimit = dev.omalauncher.appwidgets.WidgetSpans

private const val MAX_PAGES = 128
private val iconSize = 1 to 1
private val iconLimit = GridLimit(iconSize, iconSize, iconSize)

internal fun reflowGrid(
    source: HomeLayout,
    columns: Int,
    rows: Int,
    limits: Map<Tile, GridLimit>,
): HomeLayout? {
    if (source.columns !in 1..20 || columns !in 4..12 || rows !in 1..48 || source.pages.size > MAX_PAGES) return null
    val pages = ArrayList<PageEntry>()
    val overflow = ArrayList<TilePage>()
    val keys = HashSet<String>()
    fun claim(key: String) = key.isNotBlank() && keys.add(key)
    for (page in source.pages) {
        when (page) {
            is FacePage -> {
                if (!claim(page.file)) return null
                pages += page
            }
            is TilePage -> {
                val budget = 1 + MAX_PAGES - source.pages.size - overflow.size
                if (page.tiles.size > minOf(512, budget * columns * rows)) return null
                val items = page.tiles.map { tile ->
                    val valid = when (tile) {
                        is AppTile -> claim(tile.app)
                        is FolderTile -> tile.apps.size in 2..512 && tile.apps.all(::claim)
                        is WidgetTile -> claim(tile.file)
                        is AndroidWidgetTile -> claim(tile.key)
                    }
                    if (!valid) return null
                    val limit = if (tile is AppTile || tile is FolderTile) iconLimit else limits[tile] ?: return null
                    request(tile, limit, columns, rows) ?: return null
                }
                val packed = packPage(items, columns, rows, budget) ?: return null
                pages += packed.first()
                overflow += packed.drop(1)
            }
        }
    }
    return HomeLayout(columns, pages + overflow)
}

private data class Request(val tile: Tile, val anchor: Cell?, val desired: Pair<Int, Int>, val minimum: Pair<Int, Int>)

private fun request(tile: Tile, limit: GridLimit, columns: Int, rows: Int): Request? {
    val min = limit.minimum
    val maxW = minOf(columns, limit.maximum.first)
    val maxH = minOf(rows, limit.maximum.second)
    if (min.first !in 1..maxW || min.second !in 1..maxH) return null
    val sized = tile.cell?.let { if (tile is AppTile || tile is FolderTile) it.copy(w = 1, h = 1) else it }
        ?.takeIf { it.w in min.first..maxW && it.h in min.second..maxH }
    val anchor = sized?.takeIf { it.x in 0..columns - it.w && it.y in 0..rows - it.h }
    val desired = if (sized != null) sized.w to sized.h else
        limit.preferred.first.coerceIn(min.first, maxW) to limit.preferred.second.coerceIn(min.second, maxH)
    return Request(tile, anchor, desired, min)
}

private val Pair<Int, Int>.area get() = first * second

private fun packPage(items: List<Request>, columns: Int, rows: Int, budget: Int): List<TilePage>? {
    fun pack(order: List<Request>, pin: Boolean = false, shrink: Boolean = false): List<Sheet>? {
        val sheets = mutableListOf(Sheet(columns, rows))
        val pinned = HashSet<Request>()
        if (pin) for (item in items) {
            val cell = item.anchor ?: continue
            if (sheets.first().place(item, cell)) pinned += item
        }
        for (item in order) {
            if (item in pinned) continue
            val size = if (shrink) item.minimum else item.desired
            if (sheets.any { it.insert(item, size) }) continue
            if (sheets.size == budget) return null
            val next = Sheet(columns, rows)
            if (!next.insert(item, size)) return null
            sheets += next
        }
        return sheets
    }

    val lowerBound = maxOf(1, (items.sumOf { it.minimum.area } + columns * rows - 1) / (columns * rows))
    if (lowerBound > budget) return null
    val largest = items.sortedByDescending { it.desired.area }
    var best = pack(largest, pin = true)
    if (best == null || best.size > lowerBound) {
        val compact = pack(largest)
        if (compact != null && (best == null || compact.size < best.size)) best = compact
    }
    if (best == null || best.size > lowerBound) {
        val orders = listOf(
            compareByDescending<Request> { it.minimum.area },
            compareByDescending<Request> { it.minimum.second }.thenByDescending { it.minimum.first },
            compareByDescending<Request> { it.minimum.first }.thenByDescending { it.minimum.second },
        )
        for (order in orders) {
            val small = pack(items.sortedWith(order), shrink = true) ?: continue
            if (best != null && small.size >= best.size) continue
            for (sheet in small) sheet.expand()
            best = small
            if (small.size == lowerBound) break
        }
    }
    if (lowerBound == 1 && best?.size != 1) {
        val single = Sheet(columns, rows)
        if (single.fitTogether(items)) return listOf(single.page())
    }
    return best?.map { it.page() }
}

private class Sheet(private val columns: Int, private val rows: Int) {
    private val occupied = IntArray(rows)
    private val placed = LinkedHashMap<Request, Cell>()
    private var free = columns * rows

    private fun fits(x: Int, y: Int, w: Int, h: Int): Boolean {
        val bits = ((1 shl w) - 1) shl x
        for (i in y until y + h) if (occupied[i] and bits != 0) return false
        return true
    }

    private fun find(w: Int, h: Int): Cell? {
        if (free < w * h) return null
        for (y in 0..rows - h) for (x in 0..columns - w) if (fits(x, y, w, h)) return Cell(x, y, w, h)
        return null
    }

    fun place(item: Request, cell: Cell): Boolean {
        if (!fits(cell.x, cell.y, cell.w, cell.h)) return false
        val bits = ((1 shl cell.w) - 1) shl cell.x
        for (y in cell.y until cell.bottom) occupied[y] = occupied[y] or bits
        free -= cell.w * cell.h
        placed[item] = cell
        return true
    }

    fun insert(item: Request, size: Pair<Int, Int>): Boolean {
        val cell = find(size.first, size.second) ?: return false
        return place(item, cell)
    }

    private fun remove(item: Request): Cell {
        val cell = checkNotNull(placed.remove(item))
        val bits = ((1 shl cell.w) - 1) shl cell.x
        for (y in cell.y until cell.bottom) occupied[y] = occupied[y] and bits.inv()
        free += cell.w * cell.h
        return cell
    }

    fun fitTogether(items: List<Request>): Boolean {
        val large = items.filter { it.minimum.area > 1 }.sortedByDescending { it.minimum.area }
        if (large.size > 16) return false
        var candidates = 16_384
        fun placeNext(index: Int): Boolean {
            if (index == large.size) return true
            val item = large[index]
            val (w, h) = item.minimum
            for (y in 0..rows - h) for (x in 0..columns - w) {
                if (--candidates < 0) return false
                if (!fits(x, y, w, h)) continue
                place(item, Cell(x, y, w, h))
                if (placeNext(index + 1)) return true
                remove(item)
            }
            return false
        }
        if (!placeNext(0)) return false
        for (item in items) if (item.minimum.area == 1 && !insert(item, iconSize)) return false
        expand()
        return true
    }

    fun expand() {
        val icons = placed.keys.filter { it.tile is AppTile || it.tile is FolderTile }
        for (icon in icons) remove(icon)
        for (item in placed.keys.filter { it.minimum != it.desired }) {
            var best = remove(item)
            for (w in item.desired.first downTo item.minimum.first) {
                val height = minOf(item.desired.second, (free - icons.size) / w)
                for (h in height downTo item.minimum.second) {
                    if (w * h <= best.w * best.h) break
                    best = find(w, h) ?: continue
                }
            }
            check(place(item, best))
        }
        for (icon in icons) check(insert(icon, iconSize))
    }

    fun page() = TilePage(placed.entries.sortedWith(compareBy({ it.value.y }, { it.value.x })).map { (item, cell) ->
        when (val tile = item.tile) {
            is AppTile -> tile.copy(cell = cell)
            is FolderTile -> tile.copy(cell = cell)
            is WidgetTile -> tile.copy(cell = cell)
            is AndroidWidgetTile -> tile.copy(cell = cell)
        }
    })
}
