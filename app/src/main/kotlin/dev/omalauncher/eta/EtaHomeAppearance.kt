package dev.omalauncher.eta

import androidx.annotation.MainThread
import dev.omalauncher.Runtime
import dev.omalauncher.theme.DockAppearance
import dev.omalauncher.theme.hasDockOverride
import dev.omalauncher.theme.Style
import dev.omalauncher.widgets.HomePanels
import org.json.JSONObject

private val homeStyleKeys = with(Style) { listOf(GAPS_IN, GAPS_OUT, MONOCHROME_ICONS, SHORTCUT_GRADIENT) }
private val iconGroups = with(Style) { listOf(HOME_ICONS, DOCK_ICONS, STUDIO_ICONS) }

private val homeOptionalKeys = with(Style) {
    listOf(GRID_GAP_X, GRID_GAP_Y, HOME_ICON_DP, HOME_ICON_PAD, SHOW_HOME_PROMPT, APP_TILES, TILE_OPACITY, TILE_FROST, TILE_BORDER_WIDTH, TILE_BORDER, TILE_BORDER_FOCUSED,
        GRADIENT_TOP, GRADIENT_BOTTOM, CORNER_SCALE, PROMPT_BACKGROUND, PROMPT_OPACITY, PROMPT_FOREGROUND,
        PROMPT_MUTED, PROMPT_ACCENT, PROMPT_BORDER, PROMPT_BORDER_FOCUSED, PROMPT_BORDER_WIDTH, PROMPT_RADIUS)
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
) {
    private val gridPage get() = kind == "grid"
    private val rows get() = if (live.screen.ownColumns) 0 else style[Style.ROWS]
    private val enabled get() = style[Style.CUSTOM_BARS]

    private fun selectedBars(): Map<String, String> {
        if (!gridPage) return emptyMap()
        if (enabled && bars.combined && bars.dock != null) return mapOf("combined" to bars.dock)
        val dock = bars.dock?.takeIf { enabled } ?: when {
            favorites == true -> "favorites"
            favorites == null -> "unknown"
            style[Style.RECENT_APPS] -> "recent"
            else -> "hidden"
        }
        val now = bars.now?.takeIf { enabled } ?: when (nativeNow) {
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
        if (gridPage) data.putOpt("adjacentPage", adjacentPage).putOpt("actualRows", measuredRows)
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
    val kind = etaHomePageKind(page, layout.owner(engine.itemsOn(page)) != null)
    val bars = engine.customBars
    val now = bars.now?.let { active -> engine.specs.firstOrNull { engine.instance(it) === active }?.file?.name }
    val dock = bars.dock?.let { active -> engine.specs.firstOrNull { engine.instance(it) === active }?.file?.name }
    return EtaHomeAppearance(
        EtaLocalHomePageKey(layout.screen, page), runtime.style.style, layout.columns, kind,
        HomePanels(now, dock, bars.combined), runtime.dockRecord?.current?.active, runtime.nowOptions?.home,
        runtime.androidApps.customIconFileCount, engine.adjacentPage,
        runtime.measuredGrids[layout.screen]?.takeIf { it.columns == layout.columns }?.rows,
    )
}
