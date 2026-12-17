package dev.omalauncher

import dev.omalauncher.eta.DeskState
import dev.omalauncher.ui.home.TerminalTiles
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.lang.OwlKind
import org.json.JSONArray
import org.json.JSONObject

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
        val kind = when {
            widget.terminal -> "terminal"
            widget.browser -> "web"
            else -> "owl"
        }
        JSONObject().put("kind", kind).put("value", file).position(cells[file]).put("available", widget.available)
    }))
}

internal fun DeskState.describe(runtime: Runtime, selected: Set<Int>, measured: Boolean = false) = JSONObject().apply {
    put("page", runtime.widgets.activePage)
    put("screen", screen.key)
    put("pages", JSONArray(pages.filter { it in selected }.map { id -> oml(id).put("page", id) }))
    if (measured) {
        put("terminal", runtime.terminals.active != null)
        val tasks = JSONArray()
        for (window in runtime.wm.appWindows) {
            if (window.surface.destroyed || window.appId.startsWith(TerminalTiles.APP_ID_PREFIX)) continue
            val handle = runtime.wm.handleOf(window) ?: continue
            if (window === runtime.wm.focused) put("active", handle)
            tasks.put(JSONObject().put("kind", "linux").put("handle", handle).put("app", window.appId.take(96)))
        }
        put("tasks", tasks)
    }
}
