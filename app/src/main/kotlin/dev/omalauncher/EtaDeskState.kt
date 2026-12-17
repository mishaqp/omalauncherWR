package dev.omalauncher

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalDensity
import dev.omalauncher.androidwindow.AndroidTile
import dev.omalauncher.eta.DeskAddress
import dev.omalauncher.eta.DeskState
import dev.omalauncher.eta.EtaPrivacyWindows
import dev.omalauncher.ui.LinuxTile
import dev.omalauncher.ui.home.TerminalTiles
import dev.omalauncher.ui.home.WindowPlan
import dev.omalauncher.ui.home.hasWindowBar
import dev.omalauncher.ui.home.windowPlan
import dev.omalauncher.widgets.*
import dev.omalauncher.widgets.lang.OwlKind
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

internal data class DeskGuest(val android: AndroidTile? = null, val linux: LinuxTile? = null, val returning: Boolean = false)

internal data class DeskViewport(val width: Int, val height: Int, val density: Float, val scale: Float) {
    fun plan(scene: HyprLayout) = windowPlan(scene, width, height, density, scale)
}

private class ActiveDeskViewport(
    val runtime: Runtime,
    val scene: HyprLayout,
    val area: DeskViewport,
)

private var activeViewport: ActiveDeskViewport? = null

@Composable
internal fun EtaDeskViewport(
    runtime: Runtime, scene: HyprLayout, active: Boolean, w: Int, h: Int, keyboard: Boolean, plan: WindowPlan,
) {
    if (!active || keyboard || w < 1 || h < 1 || scene.visible.isNotEmpty() && plan.tiles.isEmpty()) return
    val density = LocalDensity.current
    DisposableEffect(runtime, scene.id, scene.barVisible, scene.dock, scene.style.bar, scene.style.outerGap, w, h, density) {
        val display = ActiveDeskViewport(runtime, scene, DeskViewport(w, h, density.density, density.fontScale))
        activeViewport = display
        onDispose { if (display === activeViewport) activeViewport = null }
    }
}

internal fun Runtime.deskViewport(scene: HyprLayout): DeskViewport {
    val display = activeViewport?.takeIf { it.runtime === this }
    val live = display?.scene
    if (live != null && scene.id == live.id && scene.hasWindowBar() == live.hasWindowBar() && scene.dock == live.dock &&
        scene.style.bar == live.style.bar && scene.style.outerGap == live.style.outerGap) return display.area
    val resources = context.resources
    val metrics = resources.displayMetrics
    val (width, height) = widgets.layout.pagePx(metrics)
    val style = scene.style
    val density = metrics.density
    val margin = style.bar.margin + if (style.bar.floating) style.outerGap else 0
    val bar = if (scene.hasWindowBar()) style.bar.height + margin else 0
    val dock = if (scene.dock) ((width / density - 28f) / 6f).coerceIn(1f, 54f) + 8f else 0f
    return DeskViewport(
        (width - (2 * style.outerGap * density).roundToInt()).coerceAtLeast(1),
        (height - ((2 * style.outerGap + bar + dock) * density).roundToInt()).coerceAtLeast(1),
        density, resources.configuration.fontScale,
    )
}

private fun Float.compact() = (this * 1000).roundToInt() / 1000.0

private fun JSONObject.position(cell: Cell?) = apply {
    if (cell != null) put("x", cell.x).put("y", cell.y).put("w", cell.w).put("h", cell.h)
}

private fun Shortcut.entry() = JSONObject().apply {
    when {
        profile != null -> put("kind", "profile")
        androidShortcut != null -> put("kind", "shortcut").putOpt("value", component?.flattenToString())
        component != null -> put("kind", "app").put("value", component.flattenToString())
        owl != null -> put("kind", "owl").put("value", owl)
        linux != null -> put("kind", "linux")
        key.startsWith("eta:") -> put("kind", "eta")
        else -> put("kind", "launcher")
    }
}

private fun DeskState.oml(page: Int) = JSONObject().apply {
    put("kind", if (widgets.values.any { it.page == page && it.kind == OwlKind.Face }) "face" else "oml")
    grid?.let { put("grid", JSONArray(listOf(it.first, it.second))) }
    put("icons", JSONArray(apps.filter { it.page == page && it.folder == null }.map { it.entry().position(cells[it.key]) }))
    put("folders", JSONArray(folders.filter { it.page == page }.map { folder ->
        JSONObject().put("id", folder.key).putOpt("name", folder.name).position(cells[folder.key])
            .put("apps", JSONArray(apps.filter { it.folder == folder.key }.map { it.entry() }))
    }))
    put("widgets", JSONArray(widgets.filterValues { it.kind != OwlKind.App && it.page == page }.map { (file, widget) ->
        JSONObject().put("value", file).position(cells[file]).put("available", widget.available)
    }))
}

private fun DeskState.hyprland(runtime: Runtime, scene: HyprLayout, measured: Boolean) = JSONObject().apply {
    val viewport = runtime.deskViewport(scene)
    val layout = viewport.plan(scene)
    put("kind", "hyprland")
    put("layout", scene.mode.name.lowercase())
    putOpt("focus", scene.focus?.ordinal)
    putOpt("zoom", scene.zoom?.ordinal)
    if (layout.switcher) put("switcher", true)
    put("icons", JSONArray(scene.icons.map { JSONObject().put("value", it.component).put("x", it.x.compact()).put("y", it.y.compact()) }))
    put("bar", scene.barVisible)
    put("dockVisible", scene.dock)
    put("dock", JSONArray(scene.dockApps))
    val style = scene.style
    put("style", JSONObject().put("gap", style.gap).put("border", style.border).put("radius", style.radius)
        .put("decorated", style.decorated).put("opacity", style.opacity).put("accent", style.accent))
    put("dividers", JSONArray(layout.handles.map {
        JSONObject().put("divider", it.index).put("ratio", it.ratio(0f).compact()).put("horizontal", it.horizontal)
    }))
    put("windows", JSONArray(scene.order.map { slot ->
        val tile = scene.spec(slot)
        val owner = guests[DeskAddress(scene.id, slot)]
        JSONObject().apply {
            put("slot", slot.ordinal)
            put("kind", tile.content.name.lowercase())
            if (slot == scene.focus) put("active", true)
            if (slot in scene.hidden) put("hidden", true)
            if (tile.floating != null) put("floating", true)
            when (tile.content) {
                TileContent.Web -> put("host", tile.value.substringAfter("://").substringBefore('/').substringBefore('?')
                    .substringBefore('#').substringAfterLast('@').take(255))
                TileContent.Terminal -> put("running", runtime.windowSessions.isLive(tile.sessionKey))
                TileContent.Android, TileContent.Shortcut, TileContent.Owl, TileContent.OwlApp, TileContent.Folder ->
                    if (tile.value.isNotEmpty()) put("value", tile.value)
                else -> Unit
            }
            owner?.android?.let {
                put("android", it.component.flattenToString()).put("live", it.live).putOpt("task", it.recent?.taskId)
                if (owner.returning) put("returning", true)
                if (it.error != null) put("error", true)
            }
            owner?.linux?.let { put("linux", true).putOpt("handle", runtime.wm.handleOf(it.window)) }
            layout.tiles[slot]?.let { box ->
                val w = viewport.width.toFloat()
                val h = viewport.height.toFloat()
                put("x", (box.x / w).compact()).put("y", (box.y / h).compact())
                put("w", (box.width / w).compact()).put("h", (box.height / h).compact())
            }
            if (measured) EtaPrivacyWindows.bounds(runtime, scene, slot)?.let {
                put("boundsPx", JSONArray(listOf(it.left, it.top, it.width(), it.height())))
            }
        }
    }))
}

internal fun DeskState.describe(runtime: Runtime, selected: Set<Int>, measured: Boolean = false) = JSONObject().apply {
    val activePage = runtime.widgets.activePage
    put("page", activePage)
    put("screen", screen.key)
    put("pages", JSONArray(pages.filter { it in selected }.map { id ->
        val scene = desktops[id]?.takeIf { it.enabled }
        (if (scene != null) hyprland(runtime, scene, measured) else oml(id)).put("page", id)
    }))
    val builtIn = HyprTheme.entries.map { it.name.lowercase() }
    put("presets", JSONArray((builtIn + presets.styles.keys + presets.layouts.keys).distinct()))
    put("layouts", JSONArray(TileMode.entries.map { it.name.lowercase() }))
    if (measured) {
        put("terminal", runtime.terminals.active != null)
        val desktop = desktops[activePage]?.takeIf { it.enabled && activePage in selected }
        putOpt("active", desktop?.focus?.ordinal)
        val tasks = JSONArray()
        for (window in runtime.wm.appWindows) {
            if (window.surface.destroyed || window.appId.startsWith(TerminalTiles.APP_ID_PREFIX)) continue
            val handle = runtime.wm.handleOf(window) ?: continue
            tasks.put(JSONObject().put("kind", "linux").put("handle", handle).put("app", window.appId.take(96)))
        }
        for ((page, scene) in desktops) {
            if (page !in selected || !scene.enabled) continue
            for (slot in scene.order) {
                val owner = guests[DeskAddress(scene.id, slot)]?.android ?: continue
                tasks.put(JSONObject().put("kind", "android").put("page", page).put("slot", slot.ordinal)
                    .put("app", owner.component.packageName).put("live", owner.live).putOpt("task", owner.recent?.taskId))
            }
        }
        put("tasks", tasks)
    }
}
