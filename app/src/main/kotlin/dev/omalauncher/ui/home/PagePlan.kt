package dev.omalauncher.ui.home

import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.withPageDesign
import dev.omalauncher.widgets.GridLimit
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.Tile
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.gridIdentity
import dev.omalauncher.widgets.hasSameGridItems
import dev.omalauncher.widgets.reflowGrid

internal fun GridSnapshot.tilesOn(page: Int): TilePage? {
    if (page <= 0) return null
    val index = pageIds[Screen.MAIN]?.indexOf(page) ?: return null
    val pages = screens[Screen.MAIN]?.pages ?: return null
    if (page == 1 && pages.isEmpty()) return TilePage(emptyList())
    return pages.getOrNull(index) as? TilePage
}

internal fun GridSnapshot.editPage(page: Int, design: PageDesign, tiles: TilePage, home: Int): GridSnapshot? {
    if (tilesOn(page) == null || home !in Style.HOME_PAGE.range || !PageDesign.validName(design.name)) return null
    val index = pageIds.getValue(Screen.MAIN).indexOf(page)
    val main = screens.getValue(Screen.MAIN)
    val ordered = TilePage(tiles.tiles.sortedWith(compareBy({ it.cell?.y ?: Int.MAX_VALUE }, { it.cell?.x ?: Int.MAX_VALUE })))
    val next = if (index >= 0) main.copy(pages = main.pages.toMutableList().apply { set(index, ordered) })
    else if (tiles.tiles.isEmpty()) main else return null
    val updated = try {
        Style().with(Style.PAGE_DESIGNS, designs).withPageDesign(page, design)
    } catch (_: IllegalArgumentException) {
        return null
    }
    return copy(screens = screens + (Screen.MAIN to next), designs = updated[Style.PAGE_DESIGNS], homePage = home)
        .takeIf { hasSameGridItems(it) }
}

internal fun GridSnapshot.onlyPageChanged(other: GridSnapshot, page: Int): Boolean {
    val tiles = other.tilesOn(page) ?: return false
    return this != other && editPage(page, other.design(page), tiles, other.homePage) == other
}

internal data class PagePlan(
    val tiles: TilePage,
    val columns: Int,
    val rows: Int,
    val limits: Map<Tile, GridLimit>,
)

internal fun planPage(
    before: GridSnapshot, page: Int, design: PageDesign, tiles: TilePage, bounds: GridBounds,
    minimums: Map<String, Pair<Int, Int>>, dimensions: Map<String, WidgetDimensions>,
): PagePlan? {
    if (before.tilesOn(page) == null || bounds.width <= 0 || bounds.height <= 0) return null
    val columns = design.columns ?: before.columns
    val rows = design.rows ?: before.rows
    val previous = before.design(page)
    val sameGrid = previous.columns == design.columns && previous.rows == design.rows
    val used = if (rows == 0 || sameGrid) tiles.tiles.maxOfOrNull { it.cell?.bottom ?: 0 } ?: 0 else 0
    val grid = bounds.grid(columns, rows, used)
    val limits = grid.limits(tiles.tiles, minimums, dimensions) ?: return null
    val source = HomeLayout(previous.columns ?: before.columns, listOf(tiles))
    val packed = reflowGrid(source, columns, grid.rows, limits)?.pages?.singleOrNull() as? TilePage ?: return null
    return PagePlan(packed, columns, grid.rows, limits.mapKeys { it.key.gridIdentity() })
}
