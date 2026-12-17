package dev.omalauncher.eta

import android.os.Process
import dev.omalauncher.Runtime
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.widgets.*
import dev.omalauncher.widgets.lang.OwlKind
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private fun invalid(reason: String): Nothing = throw IllegalArgumentException(reason)
private fun JSONObject.present(key: String) = has(key) && !isNull(key)
private fun JSONObject.text(key: String, limit: Int = 512): String {
    val result = (opt(key) as? String)?.trim() ?: invalid("Missing text: $key")
    require(result.isNotEmpty() && result.length <= limit && result.none { it.isISOControl() }) { "Invalid text: $key" }
    return result
}

private fun JSONObject.integer(key: String, range: IntRange): Int {
    val n = opt(key) as? Number ?: invalid("Missing number: $key")
    return n.toInt().also { require(it in range && it.toDouble() == n.toDouble()) { "Invalid number: $key" } }
}

internal fun deskSpace(cells: List<Cell>, grid: Pair<Int, Int>, size: Pair<Int, Int>, minimum: Pair<Int, Int> = 1 to 1): Cell {
    val width = minOf(maxOf(size.first, minimum.first), grid.first)
    val height = minOf(maxOf(size.second, minimum.second), grid.second)
    require(minimum.first in 1..width && minimum.second in 1..height) { "The widget is too large for this desktop." }
    val rows = IntArray(grid.first)
    var best: Cell? = null
    var bestArea = 0
    for (row in 0 until grid.second) {
        for (x in rows.indices) rows[x]++
        for (cell in cells) if (row in cell.y until cell.bottom) {
            for (x in maxOf(0, cell.x) until minOf(grid.first, cell.right)) rows[x] = 0
        }
        for (x in 0..grid.first - minimum.first) {
            var h = height
            for (end in x until minOf(grid.first, x + width)) {
                h = minOf(h, rows[end])
                if (h < minimum.second) break
                val w = end - x + 1
                if (w < minimum.first || h * w <= bestArea) continue
                best = Cell(x, row - h + 1, w, h)
                if (w == width && h == height) return best
                bestArea = h * w
            }
        }
    }
    return best ?: invalid("This desktop does not have enough free space.")
}

internal fun developmentDesk(grid: Pair<Int, Int>): List<Cell> {
    val (width, height) = grid
    require(width >= 2 && height >= if (width >= 4) 3 else 5) { "Not enough cells for the development page." }
    val top = if (width >= 4) (height * 2 / 3).coerceIn(2, height - 1) else (height * 2 / 3).coerceIn(4, height - 1)
    val pair = if (width >= 4) {
        val x = width / 2
        listOf(Cell(0, 0, x, top), Cell(x, 0, width - x, top))
    } else {
        val y = top / 2
        listOf(Cell(0, 0, width, y), Cell(0, y, width, top - y))
    }
    return pair + Cell(0, top, width, height - top)
}

internal fun DeskState.retainPages(previous: List<Int>): DeskState {
    val missing = previous.filter { it > 0 && it !in pages }
    if (missing.isEmpty()) return this
    return copy(pageIds = pageIds + missing.associateWith { UUID.randomUUID().toString() })
}

internal fun deskPosition(action: JSONObject, grid: Pair<Int, Int>): Cell? {
    if (!listOf("x", "y", "w", "h").any(action::has)) return null
    val x = action.integer("x", 0 until grid.first)
    val y = action.integer("y", 0 until grid.second)
    val w = action.integer("w", 1..grid.first - x)
    val h = action.integer("h", 1..grid.second - y)
    return Cell(x, y, w, h)
}

internal class DeskEdit(
    val runtime: Runtime, start: DeskState, private val drafts: Map<String, EtaDeskDraft>,
) {
    val pending = drafts.keys
    var state = start
        private set
    val affected = linkedSetOf<Int>()
    val placedWidgets = mutableSetOf<String>()
    val initialPlacements = mutableMapOf<String, DeskWidget>()
    private val selectedApps = mutableMapOf<String, AndroidApp>()
    private val selectedWidgets = mutableSetOf<String>()
    private var created: Int? = null
    private var implicitPage: Int? = null

    fun prepare(actions: JSONArray) {
        require(actions.length() in 1..16) { "Provide between one and sixteen operations." }
        require(pending.none { it in state.widgets || !EtaOwlFiles.validName(it) }) { "Choose new OWL filenames." }
        for (i in 0 until actions.length()) {
            val a = actions.optJSONObject(i) ?: invalid("Each workspace action must be an object.")
            val op = a.text("op")
            if (op == "create") {
                require(a.only("op", "kind") && (!a.has("kind") || a.text("kind") == "oml")) { "Use kind=oml." }
                val existing = state.pages
                val page = maxOf(0, existing.last()) + 1
                require(page <= 99) { "Desktop limit reached." }
                state = state.copy(pageIds = state.pageIds + (page to UUID.randomUUID().toString())).retainPages(existing)
                created = page
                affected += page
                continue
            }
            val page = if (a.has("page")) a.integer("page", 0..99).takeIf { it > 0 }
                ?: created ?: invalid("Create a desktop before using page 0.") else runtime.widgets.activePage.also { implicitPage = it }
            val previous = state.pages
            require(page > 0 && page in previous && state.widgets.values.none { it.kind == OwlKind.Face && it.page == page }) {
                "Select an existing grid page."
            }
            affected += page
            when (op) {
                "pin" -> {
                    require(a.only("op", "value", "page", "x", "y", "w", "h"))
                    pin(page, a.text("value"), deskPosition(a, grid()))
                }
                "folder" -> {
                    require(a.only("op", "page", "name", "apps", "folder"))
                    folder(page, a)
                }
                "development" -> {
                    require(page == created && drafts.size == 3 && a.only("op", "page", "value", "url"))
                    val terminal = drafts.keys.single { drafts.getValue(it).terminal }
                    val browser = drafts.keys.single { drafts.getValue(it).browser }
                    val monitor = a.text("value")
                    require(monitor in pending && monitor != terminal && monitor != browser)
                    val cells = developmentDesk(grid())
                    pin(page, terminal, cells[0])
                    pin(page, browser, cells[1])
                    pin(page, monitor, cells[2])
                }
                else -> invalid("Unsupported workspace operation. Review a new OML plan.")
            }
            state = state.retainPages(previous)
        }
        require(selectedWidgets.containsAll(pending)) { "Every new OWL file must have a destination." }
    }

    private fun app(id: String): AndroidApp {
        val apps = runtime.androidApps
        val match = apps.byKey[id] ?: apps.apps.singleOrNull { it.profile == null &&
            (it.component.flattenToString() == id || it.component.packageName == id) }
        require(match != null && match.profile == null && match.user == Process.myUserHandle() && !apps.paused(match.profile)) {
            "Use an unambiguous personal-profile app ID from android_list_apps."
        }
        selectedApps[match.key] = match
        return match
    }

    private fun applications(a: JSONObject, minimum: Int, maximum: Int): List<AndroidApp> {
        val ids = a.optJSONArray("apps") ?: invalid("List Android app IDs in apps.")
        require(ids.length() in minimum..maximum) { "Expected $minimum to $maximum apps." }
        return List(ids.length()) { app(ids.opt(it) as? String ?: invalid("Invalid app ID.")) }.also { list ->
            require(list.distinctBy { it.key }.size == list.size) { "Duplicate app." }
        }
    }

    private fun pin(page: Int, value: String, position: Cell?) {
        val item = state.widgets[value] ?: drafts[value]?.let {
            DeskWidget(page, page, 0, it.kind, it.size, it.minSize, true, it.terminal, it.browser)
        }
        if (item == null) {
            val app = app(value)
            pinShortcut(Shortcut("app:" + app.key, page, app.label, app.component), position)
            return
        }
        require(item.available && item.kind in listOf(OwlKind.Widget, OwlKind.App)) { "Check the OWL file and grant its permissions first." }
        selectedWidgets += value
        if (item.kind == OwlKind.App) {
            val label = drafts[value]?.name ?: runtime.widgets.specs.first { it.file.name == value }.name
            pinShortcut(Shortcut("owl:$value", page, label, owl = value), position)
            return
        }
        require(placedWidgets.add(value)) { "Place each widget only once." }
        if (value !in pending) affected += item.page
        val used = occupied(page, setOf(value))
        val cell = position ?: deskSpace(used, grid(), item.size ?: (grid().first / 2 to 3), item.minSize)
        require(cell.w >= item.minSize.first && cell.h >= item.minSize.second && used.none { it.overlaps(cell) }) {
            "The widget is too small or overlaps another item."
        }
        state = state.copy(widgets = state.widgets + (value to item.copy(page = page, override = page)),
            cells = state.cells + (value to cell))
    }

    fun validate(current: DeskState) {
        require(implicitPage == null || implicitPage == runtime.widgets.activePage) { "The active desktop changed." }
        for (entry in selectedApps.values) require(runtime.androidApps.byKey[entry.key] == entry) { "The app list changed. Review the plan." }
        for (name in selectedWidgets) {
            val actual = requireNotNull(current.widgets[name])
            val draft = drafts[name]
            require(actual.available || draft?.terminal == true && runtime.widgets.specs.any {
                it.file.name == name && runtime.widgets.waitsForLinux(it)
            }) { "Waiting for OWL to compile or obtain permission." }
            if (draft != null) {
                require(actual.kind == draft.kind && actual.terminal == draft.terminal && actual.browser == draft.browser) { "Wrong OWL type." }
                require(actual.size == draft.size && actual.minSize == draft.minSize) { "OWL size changed." }
                initialPlacements[name] = actual
            }
        }
    }

    private fun grid() = state.grid ?: (state.columns to 4)

    private fun occupied(page: Int, except: Set<String>): List<Cell> {
        val keys = state.apps.filter { it.folder == null && it.page == page }.map { it.key } +
            state.folders.filter { it.page == page }.map { it.key } +
            state.widgets.filterValues { it.kind == OwlKind.Widget && it.page == page }.keys
        return keys.filterNot { it in except }.map {
            state.cells[it] ?: invalid("Wait for Android to lay out the desktop first.")
        }
    }

    private fun pinShortcut(item: Shortcut, position: Cell?) {
        require(state.screen == Screen.MAIN) { "Open the main screen first." }
        val original = state.apps.firstOrNull { it.key == item.key }
        require(original?.folder == null) { "This app is already in a folder." }
        if (original != null) {
            if (original.page == item.page && position == null) return
            affected += original.page
        }
        val used = occupied(item.page, setOf(item.key))
        val cell = position ?: deskSpace(used, grid(), 1 to 1)
        require(cell.w == 1 && cell.h == 1 && used.none { it.overlaps(cell) }) { "Choose one empty cell for the shortcut." }
        state = state.copy(apps = state.apps.filterNot { it.key == item.key } + item, cells = state.cells + (item.key to cell))
    }

    private fun folder(page: Int, a: JSONObject) {
        require(state.screen == Screen.MAIN) { "Open the main screen first." }
        val old = if (a.present("folder")) {
            val id = a.text("folder")
            state.folders.firstOrNull { it.key == id && it.page == page } ?: invalid("Folder not on this desktop.")
        } else null
        val id = old?.key ?: "folder:" + UUID.randomUUID().toString()
        val name = if (a.present("name")) a.text("name", 64) else old?.name
        val folders = state.folders.filterNot { it.key == id } + FolderEntry(id, page, name)
        if (old != null && !a.present("apps")) {
            require(a.present("name")) { "Provide a new folder name or apps." }
            state = state.copy(folders = folders)
            return
        }
        val entries = applications(a, 2, 24).map { app ->
            val key = "app:" + app.key
            val item = state.apps.firstOrNull { it.key == key }
            require(item?.folder == null || item.folder == id) { "An app is already in another folder." }
            item?.let { affected += it.page }
            (item ?: Shortcut(key, page, app.label, app.component)).copy(folder = id, page = page)
        }
        val keys = entries.mapTo(mutableSetOf()) { it.key }
        val rest = state.apps.filter { it.key !in keys }
        val occupied = occupied(page, keys + id).toMutableList()
        val cells = (state.cells - keys).toMutableMap()
        fun claim(key: String) {
            val cell = deskSpace(occupied, grid(), 1 to 1)
            cells[key] = cell
            occupied += cell
        }
        if (id !in cells) claim(id) else occupied += cells.getValue(id)
        val apps = rest.map { item ->
            if (item.folder != id || !item.key.startsWith("app:") || item.profile != null) item else {
                claim(item.key)
                item.copy(folder = null, page = page)
            }
        } + entries
        state = state.copy(apps = apps, folders = folders, cells = cells)
    }
}
