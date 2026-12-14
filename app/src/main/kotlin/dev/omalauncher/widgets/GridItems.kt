package dev.omalauncher.widgets

internal fun Tile.gridIdentity(): Tile = when (this) {
    is AndroidWidgetTile -> copy(cell = null)
    is AppTile -> copy(cell = null)
    is FolderTile -> copy(cell = null)
    is WidgetTile -> copy(cell = null)
}

internal fun HomeLayout.gridTiles() = pages.filterIsInstance<TilePage>().flatMap { it.tiles }

internal fun GridSnapshot.hasSameGridItems(other: GridSnapshot): Boolean =
    screens.keys == other.screens.keys && screens.all { (screen, before) ->
        val after = other.screens.getValue(screen)
        val ids = pageIds.getValue(screen)
        val nextIds = other.pageIds.getValue(screen)
        val n = minOf(ids.size, nextIds.size)
        if (ids.take(n) != nextIds.take(n)) return@all false
        if (screen.ownColumns) return@all before == after
        fun HomeLayout.faces() = pages.withIndex().filter { it.value is FacePage }
        fun HomeLayout.items() = gridTiles().groupingBy { it.gridIdentity() }.eachCount()
        before.faces() == after.faces() && before.items() == after.items()
    }

internal fun GridSnapshot.project(screens: Map<Screen, HomeLayout>, rows: Int): GridSnapshot? {
    val result = mutableMapOf<Screen, List<Int>>()
    val unpinned = mutableMapOf<Screen, Set<String>>()
    val mainMoved = mutableSetOf<String>()
    for (screen in Screen.entries) {
        val previous = this.screens[screen] ?: continue
        val next = screens[screen] ?: return null
        val ids = pageIds.getValue(screen)
        val added = next.pages.size - previous.pages.size
        val last = ids.lastOrNull() ?: 0
        if (added < 0 || last > Int.MAX_VALUE - added) return null
        result[screen] = ids + List(added) { last + it + 1 }
        val overflow = next.pages.drop(ids.size).filterIsInstance<TilePage>()
            .flatMap { it.tiles }.filterIsInstance<WidgetTile>().map { it.file }
        if (screen == Screen.MAIN) mainMoved += overflow
        val inherited = implicit[screen].orEmpty() - overflow - mainMoved
        if (inherited.isNotEmpty()) unpinned[screen] = inherited
    }
    return copy(screens = screens, rows = rows, pageIds = result, implicit = unpinned).takeIf { hasSameGridItems(it) }
}

internal data class GridPosition(val page: Int, val cell: Cell?, val inherit: Boolean)

internal fun GridSnapshot.positions(
    folderKeys: Map<List<String>, String>,
    widgetPages: Map<String, Int>,
): Map<Screen, Map<String, GridPosition>> =
    screens.mapValues { (screen, layout) ->
        val ids = pageIds.getValue(screen)
        buildMap {
            for ((i, page) in layout.pages.withIndex()) {
                if (page !is TilePage) continue
                for (tile in page.tiles) {
                    val key = when (tile) {
                        is WidgetTile -> tile.file
                        is AndroidWidgetTile -> tile.key
                        is AppTile -> tile.app
                        is FolderTile -> folderKeys.getValue(tile.apps)
                    }
                    val inherited = tile is WidgetTile && key in implicit[screen].orEmpty() &&
                        (screen != Screen.MAIN || widgetPages[key] == ids[i])
                    require(put(key, GridPosition(ids[i], tile.cell, inherited)) == null)
                }
            }
        }
    }
