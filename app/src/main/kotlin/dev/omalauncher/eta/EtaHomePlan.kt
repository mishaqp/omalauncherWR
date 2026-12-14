package dev.omalauncher.eta

import dev.omalauncher.appwidgets.WidgetDimensions
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.home.GridBounds
import dev.omalauncher.ui.home.editPage
import dev.omalauncher.ui.home.planPage
import dev.omalauncher.ui.home.tilesOn
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.GridSnapshot
import dev.omalauncher.widgets.Tile
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.gridIdentity
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.gridInt(key: String): Int =
    opt(key) as? Int ?: throw IllegalArgumentException("$key must be an integer.")

internal fun etaPageDesign(initial: PageDesign, args: JSONObject, imageTokens: List<String> = emptyList()): PageDesign {
    require(args.only("action", "revision", "columns", "rows", "prompt", "dock", "now", "panels", "moves", "wallpaper_image")) {
        "Only grid size, bar visibility, wallpaper, panels and tile moves can be changed."
    }
    require(args.has("columns") == args.has("rows")) { "Set columns and rows together." }
    val table = initial.table().toMutableMap()
    if (args.has("columns")) {
        val columns = args.gridInt("columns")
        val rows = args.gridInt("rows")
        require(columns in Style.COLUMNS.range) { "Use ${Style.COLUMNS.range} columns." }
        require(rows == 0 || rows in Style.ROWS.range) { "Use ${Style.ROWS.range} rows or 0 for automatic." }
        table["columns"] = columns
        table["rows"] = rows
    }
    for (flag in listOf("prompt", "dock", "now")) {
        if (args.has(flag)) table[flag] = args.opt(flag) as? Boolean ?: throw IllegalArgumentException("$flag must be a boolean.")
    }
    if (args.has("panels")) {
        val mode = args.opt("panels")
        require(mode is String && mode in PageDesign.panelModes) { "Choose one of ${PageDesign.panelModes}." }
        table["panels"] = mode
    }
    val design = PageDesign.parse(table)
    if (!args.has("wallpaper_image")) return design
    val index = args.gridInt("wallpaper_image")
    require(index in 0..imageTokens.size) { "Select a current attachment image (1-based), or 0 to reset." }
    return design.copy(wallpaper = if (index == 0) "" else imageTokens[index - 1])
}

private fun Tile.moved(cell: Cell): Tile = when (this) {
    is AppTile -> copy(cell = cell)
    is FolderTile -> copy(cell = cell)
    is WidgetTile -> copy(cell = cell)
    is AndroidWidgetTile -> copy(cell = cell)
}

internal fun etaPlanHomePage(
    before: GridSnapshot, page: Int, design: PageDesign, args: JSONObject, bounds: GridBounds,
    minimums: Map<String, Pair<Int, Int>>, dimensions: Map<String, WidgetDimensions>,
): GridSnapshot {
    val tiles = requireNotNull(before.tilesOn(page)) { "Select a main grid page." }.tiles
    val previous = before.design(page)
    val columns = design.columns ?: before.columns
    val rows = design.rows ?: before.rows
    val reflow = columns != (previous.columns ?: before.columns) || rows != (previous.rows ?: before.rows)
    val height = if (rows != 0) rows else bounds.grid(columns, 0, tiles.maxOfOrNull { it.cell?.bottom ?: 0 } ?: 0).rows
    val moves = if (args.has("moves")) requireNotNull(args.optJSONArray("moves")) { "moves must be an array." } else JSONArray()
    require(moves.length() <= tiles.size) { "Use at most one move per tile." }
    val proposed = tiles.toMutableList()
    val moved = mutableSetOf<Int>()
    for (index in 0 until moves.length()) {
        val move = requireNotNull(moves.optJSONObject(index)) { "Move $index must be an object." }
        require(move.only("id", "x", "y", "w", "h")) { "Use only id, x, y and optional w, h." }
        val id = move.gridInt("id")
        require(id in tiles.indices && moved.add(id)) { "Unknown or repeated tile $id." }
        val tile = tiles[id]
        val old = requireNotNull(tile.cell) { "Tile $id is unplaced. Open Home and inspect again." }
        val cell = Cell(move.gridInt("x"), move.gridInt("y"),
            if (move.has("w")) move.gridInt("w") else old.w, if (move.has("h")) move.gridInt("h") else old.h)
        require(cell.w in 1..columns && cell.h in 1..height && cell.x in 0..columns - cell.w && cell.y in 0..height - cell.h) {
            "Tile $id must fit the $columns x $height grid."
        }
        if (tile is AppTile || tile is FolderTile) require(cell.w == 1 && cell.h == 1) { "Shortcuts and folders must be 1 x 1." }
        if (tile is AndroidWidgetTile && (old.w != cell.w || old.h != cell.h)) {
            val info = requireNotNull(dimensions[tile.key]) { "Android widget $id has no known resize limits." }
            val horizontal = if (bounds.turned) info.vertical else info.horizontal
            val vertical = if (bounds.turned) info.horizontal else info.vertical
            require((old.w == cell.w || horizontal) && (old.h == cell.h || vertical)) { "Android widget $id has a fixed axis." }
        }
        proposed[id] = tile.moved(cell)
    }
    val order = if (reflow) proposed.indices.sortedByDescending { it in moved }.map(proposed::get) else proposed
    val result = requireNotNull(planPage(before, page, design, TilePage(order), bounds, minimums, dimensions)) {
        "Tiles cannot fit on one page. Check widget sizes and grid space."
    }
    val placed = result.tiles.tiles.associate { it.gridIdentity() to it.cell }
    for ((id, tile) in proposed.withIndex()) {
        val cell = requireNotNull(placed[tile.gridIdentity()]) { "Tile $id could not be placed." }
        require(rows == 0 || cell.bottom <= rows) { "Tile $id extends past the last row." }
        if (tile.cell != null && (!reflow || id in moved)) {
            require(cell == tile.cell) { "Tile $id conflicts with another tile or a widget size limit." }
        }
    }
    return requireNotNull(before.editPage(page, design, result.tiles, before.homePage)) { "The page items could not be preserved." }
}

internal fun GridSnapshot.etaPageInfo(page: Int): JSONObject {
    val design = design(page)
    val tiles = requireNotNull(tilesOn(page)) { "Select a main grid page." }.tiles
    val entries = JSONArray()
    for ((id, tile) in tiles.withIndex()) {
        val kind = when (tile) {
            is AndroidWidgetTile -> "android"
            is WidgetTile -> "owl"
            is AppTile -> "app"
            is FolderTile -> "folder"
        }
        val cell = tile.cell
        entries.put(JSONObject().put("id", id).put("kind", kind).putOpt("file", (tile as? WidgetTile)?.file)
            .put("x", cell?.x ?: JSONObject.NULL).put("y", cell?.y ?: JSONObject.NULL)
            .put("w", cell?.w ?: JSONObject.NULL).put("h", cell?.h ?: JSONObject.NULL))
    }
    return JSONObject().put("page", page).put("inherited", design.columns == null).put("hasWallpaper", design.wallpaper.isNotEmpty())
        .put("columns", design.columns ?: columns).put("rows", design.rows ?: rows)
        .put("prompt", design.prompt ?: JSONObject.NULL).put("dock", design.dock ?: JSONObject.NULL)
        .put("now", design.now ?: JSONObject.NULL).put("panels", design.panels).put("tiles", entries)
}
