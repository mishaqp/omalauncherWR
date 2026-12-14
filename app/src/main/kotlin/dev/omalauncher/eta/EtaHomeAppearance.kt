package dev.omalauncher.eta

import androidx.annotation.MainThread
import dev.omalauncher.Runtime
import dev.omalauncher.appwidgets.WidgetGrid
import dev.omalauncher.theme.DockAppearance
import dev.omalauncher.theme.hasDockOverride
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.ui.home.homeBars
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.HomePanels
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import org.json.JSONArray
import org.json.JSONObject

private val homeStyleKeys = with(Style) { listOf(GAPS_IN, GAPS_OUT, MONOCHROME_ICONS, SHORTCUT_GRADIENT) }
private val iconGroups = with(Style) { listOf(HOME_ICONS, DOCK_ICONS, STUDIO_ICONS) }

private val homeOptionalKeys = with(Style) {
    listOf(GRID_GAP_X, GRID_GAP_Y, HOME_ICON_DP, HOME_ICON_PAD, SHOW_HOME_PROMPT, APP_TILES, TILE_OPACITY, TILE_FROST, TILE_BORDER_WIDTH, TILE_BORDER, TILE_BORDER_FOCUSED,
        GRADIENT_TOP, GRADIENT_BOTTOM, CORNER_SCALE, PROMPT_BACKGROUND, PROMPT_OPACITY, PROMPT_FOREGROUND,
        PROMPT_MUTED, PROMPT_ACCENT, PROMPT_BORDER, PROMPT_BORDER_FOCUSED, PROMPT_BORDER_WIDTH, PROMPT_RADIUS)
}

private const val MAX_GRID_TILES = 96

internal class EtaGridSnapshot(
    private val grid: WidgetGrid,
    items: List<HomeItem>,
    cellOf: (String) -> Cell?,
) {
    private val tiles = items.take(MAX_GRID_TILES).mapNotNull { item ->
        val cell = cellOf(item.key) ?: return@mapNotNull null
        val tile = if (item.resizable) cell else cell.copy(w = 1, h = 1)
        if (item.isFace || tile.w !in 1..grid.columns || tile.h !in 1..grid.rows ||
            tile.x !in 0..grid.columns - tile.w || tile.y !in 0..grid.rows - tile.h) return@mapNotNull null
        val kind = when (item) {
            is WidgetItem -> "owl"
            is AndroidWidgetItem -> "android"
            is Folder -> "folder"
            is Shortcut -> "shortcut"
        }
        kind to tile
    }
    private val partial = items.size != tiles.size

    fun json(): JSONObject {
        fun Pair<Int, Int>.pixels() = JSONArray().put(first).put(second)
        val occupied = JSONArray()
        for ((kind, cell) in tiles) {
            val row = JSONArray().put(kind).put(cell.x).put(cell.y).put(cell.w).put(cell.h)
            if (kind == "owl" || kind == "android") {
                val (width, height) = grid.tilePx(cell.w to cell.h)
                row.put(width).put(height)
            }
            occupied.put(row)
        }
        return JSONObject().put("turned", grid.turned)
            .put("areaPx", grid.tilePx(grid.columns to grid.rows).pixels())
            .put("cellPx", grid.tilePx(1 to 1).pixels())
            .put("gapPx", JSONArray().put(grid.gapX).put(grid.gapY))
            .put("occupied", occupied).put("partial", partial)
    }
}

internal data class EtaHomeAppearance(
    val live: EtaLocalHomePageKey,
    val style: Style,
    val columns: Int,
    val kind: String,
    val bars: HomePanels<String>,
    val favorites: Boolean?,
    val nativeNow: Boolean?,
    val pngCount: Int,
    val adjacentPage: Int? = null,
    val measuredRows: Int? = null,
    val hasFavorites: Boolean? = favorites,
    val grid: EtaGridSnapshot? = null,
) {
    private val gridPage get() = kind == "grid"
    private val design = if (gridPage) style.pageDesign(live.page, live.screen) else null
    private val rows get() = if (live.screen.ownColumns) 0 else design?.rows ?: style[Style.ROWS]
    private val enabled get() = style[Style.CUSTOM_BARS]

    private fun selectedBars(): Map<String, String> {
        if (!gridPage) return emptyMap()
        val active = style.homeBars(live.screen, live.page, false, bars, favorites, nativeNow, hasFavorites)
        val custom = active.custom
        if (custom.combined && custom.dock != null) return mapOf("combined" to custom.dock)
        val dock = custom.dock ?: when {
            active.favorites == true -> "favorites"
            active.favorites == null -> "unknown"
            active.recent -> "recent"
            else -> "hidden"
        }
        val now = custom.now ?: when (active.nativeNow) {
            true -> "native"
            false -> "hidden"
            null -> "unknown"
        }
        return mapOf("dock" to dock, "now" to now)
    }

    private fun settings() = homeStyleKeys + homeOptionalKeys.filter { style[it] != it.default }

    fun json(): JSONObject {
        val fields = JSONObject()
        for (setting in settings()) fields.put(setting.key, style[setting])
        for (group in iconGroups) for (key in group.all) fields.put(key.key, style[key])
        val data = live.json().put("kind", kind).put("gridPage", gridPage).put("columns", columns)
            .put("requestedRows", rows).put("pageTurn", style[Style.PAGE_TURN])
            .put("customPanels", enabled).put("pngCount", pngCount).put("style", fields)
        if (gridPage) data.putOpt("adjacentPage", adjacentPage).putOpt("actualRows", measuredRows).putOpt("grid", grid?.json())
        design?.let { data.put("panels", it.panels) }
        design?.prompt?.let { data.put("pagePrompt", it) }
        val active = selectedBars()
        for ((key, value) in active) data.put(key, value)
        if (active["dock"] == "favorites") {
            val dock = DockAppearance.from(style, live.page)
            data.put("dockDesign", JSONObject(dock.table()).put("preset", dock.preset))
                .put("pageDock", style.hasDockOverride(live.page))
        }
        return data
    }

    fun note() = buildString {
        append("OML ").append(live.screen.key).append(" #").append(live.page)
        if (gridPage && adjacentPage != null) append(" + #").append(adjacentPage)
        if (!gridPage) append(" (").append(kind).append(')')
        append(" · ").append(columns).append('×').append(if (rows == 0) "auto" else rows.toString())
        if (gridPage && measuredRows != null && rows != measuredRows) append(" · actualRows=").append(measuredRows)
        append(" · ").append(style[Style.PAGE_TURN])
        if (!enabled) append(" · home.custom-panels=false")
        design?.takeIf { it.panels != "auto" }?.let { append(" · panels=").append(it.panels) }
        design?.prompt?.let { append(" · pagePrompt=").append(it) }
        val active = selectedBars()
        for ((slot, value) in active) append(" · ").append(slot).append('=').append(value)
        if (active["dock"] == "favorites") {
            val dock = DockAppearance.from(style, live.page)
            if (dock != DockAppearance() || style.hasDockOverride(live.page)) {
                append(" · ").append(if (style.hasDockOverride(live.page)) "pageDock=" else "dockDesign=")
                append(dock.preset).append("/gap=").append(dock.gap)
                for ((key, value) in dock.table()) {
                    if (key != "preset" && key != "gap") append('/').append(key).append('=').append(value)
                }
            }
        }
        for (group in iconGroups) {
            append(" · ").append(group.scale.key.removeSuffix("-scale")).append('=')
            append(style[group.scale]).append("%/").append(style[group.labels]).append('/').append(style[group.shape])
        }
        for (key in settings()) {
            append(" · ").append(key.key).append('=').append(style[key])
        }
        if (pngCount > 0) append(" · PNG×").append(pngCount)
    }
}

@MainThread
internal fun captureEtaHomeAppearance(runtime: Runtime): EtaHomeAppearance? {
    val engine = runtime.widgets
    if (!engine.loaded) return null
    val page = engine.activePage
    val layout = engine.layout
    val items = engine.itemsOn(page)
    val kind = etaHomePageKind(page, layout.owner(items) != null)
    val bars = engine.customBars
    val now = bars.now?.let { active -> engine.specs.firstOrNull { engine.instance(it) === active }?.file?.name }
    val dock = bars.dock?.let { active -> engine.specs.firstOrNull { engine.instance(it) === active }?.file?.name }
    val style = runtime.style.style
    val grid = if (kind == "grid") layout.geometryForPage(page) else null
    val columns = grid?.columns ?: if (kind == "grid") layout.columnsForPage(page) else layout.columns
    return EtaHomeAppearance(
        EtaLocalHomePageKey(layout.screen, page), style, columns, kind,
        HomePanels(now, dock, bars.combined), runtime.dockRecord?.current?.active, runtime.nowOptions?.home,
        runtime.androidApps.customIconFileCount, engine.adjacentPage,
        grid?.rows,
        runtime.dockRecord?.current?.items?.isNotEmpty(),
        grid?.let { EtaGridSnapshot(it, items) { key -> layout.cell(key) } },
    )
}
