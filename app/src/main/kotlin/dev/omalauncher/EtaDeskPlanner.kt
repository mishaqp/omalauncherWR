package dev.omalauncher

import android.os.Process
import dev.omalauncher.eta.DeskAddress
import dev.omalauncher.eta.DeskState
import dev.omalauncher.eta.DeskTransfer
import dev.omalauncher.eta.DeskWidget
import dev.omalauncher.eta.EtaDeskDraft
import dev.omalauncher.eta.EtaOwlFiles
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.ui.home.HYPR_FOLDER_LIMIT
import dev.omalauncher.ui.home.SnapSide
import dev.omalauncher.ui.home.SnapTarget
import dev.omalauncher.ui.home.TerminalTiles
import dev.omalauncher.ui.home.addIcon
import dev.omalauncher.ui.home.hyprWebUrl
import dev.omalauncher.ui.home.proposal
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

private fun JSONObject.fraction(key: String, default: Float, minimum: Float = 0f, maximum: Float = 1f): Float {
    if (!present(key)) return default
    val value = (opt(key) as? Number)?.toFloat() ?: invalid("Invalid fraction: $key")
    require(value in minimum..maximum) { "Invalid fraction: $key" }
    return value
}

private fun JSONObject.flag(key: String, default: Boolean) =
    if (!present(key)) default else opt(key) as? Boolean ?: invalid("Invalid switch: $key")

private fun JSONObject.slot(scene: HyprLayout, key: String = "slot"): HyprWindow {
    val slot = HyprWindow.entries[integer(key, HyprWindow.entries.indices)]
    require(slot in scene.order) { "No such window. Refresh the workspace." }
    return slot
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

internal fun developmentDesk(scene: HyprLayout, url: String, widget: String): HyprLayout {
    require(scene.order.isEmpty()) { "Use an empty Hyprland desktop for development." }
    val link = hyprWebUrl(url) ?: invalid("Use an HTTPS browser address.")
    val next = requireNotNull(scene.add(TileSpec(TileContent.Terminal))
        ?.add(TileSpec(TileContent.Web, link))?.add(TileSpec(TileContent.Owl, widget)))
    val (left, right, bottom) = next.order
    return DockNode.Split(
        true,
        DockNode.Split(false, DockNode.Leaf(left), DockNode.Leaf(right)),
        DockNode.Leaf(bottom),
        .62f,
    ).arrange(next.copy(mode = TileMode.Grid, focus = left))
}

internal fun DeskState.moveWindow(page: Int, slot: HyprWindow, destination: Int): Pair<DeskState, DeskTransfer> {
    val source = desktops[page]?.takeIf { it.enabled && slot in it.order } ?: invalid("Select an existing window.")
    val target = desktops[destination]?.takeIf { it.enabled && it.id != source.id }
        ?: invalid("Choose a different Hyprland desktop.")
    val (left, right) = source.transfer(slot, target) ?: invalid("Cannot move this window to the selected desktop.")
    val from = DeskAddress(source.id, slot)
    val to = DeskAddress(right.id, requireNotNull(right.focus))
    val owner = guests[from]
    require(to !in guests && owner?.returning != true) { "A guest is busy." }
    val tile = source.spec(slot)
    val file = widgets[tile.value]?.takeIf { tile.content == TileContent.Owl && it.page == page }
    return copy(
        desktops = desktops + (page to left) + (destination to right),
        widgets = if (file == null) widgets else widgets + (tile.value to file.copy(page = destination, override = destination)),
        guests = if (owner == null) guests else guests - from + (to to owner),
    ) to DeskTransfer(from, to)
}

internal fun DeskState.retainPages(previous: List<Int>): DeskState {
    val dropped = previous.filter { it > 0 && it !in pages }
    if (dropped.isEmpty()) return this
    return copy(desktops = desktops + dropped.associateWith { HyprLayout.empty().copy(enabled = false) })
}

internal class DeskEdit(
    val runtime: Runtime, start: DeskState, val pending: Set<String>, private val draft: EtaDeskDraft?,
) {
    var state = start
        private set
    val affected = linkedSetOf<Int>()
    var simple = false
        private set
    var command: (() -> Unit)? = null
        private set
    var transfer: DeskTransfer? = null
        private set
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
            require(actions.length() == 1 || op !in listOf("move", "open", "return")) { "Handle a live task in a separate plan." }
            simple = actions.length() == 1 && op in setOf("hide", "show", "focus", "zoom")
            if (op == "create") {
                val kind = a.text("kind")
                require(kind == "hyprland" || kind == "oml") { "Use hyprland or oml." }
                val existing = state.pages
                val page = maxOf(0, existing.last()) + 1
                require(page <= 99) { "Desktop limit reached." }
                val desks = state.desktops.toMutableMap()
                if (existing == listOf(1) && state.widgets.values.none { it.page == 1 } && state.apps.isEmpty() && state.folders.isEmpty()) {
                    desks.putIfAbsent(1, HyprLayout.empty().copy(enabled = false))
                }
                desks[page] = HyprLayout.empty().copy(enabled = kind == "hyprland")
                created = page
                affected += page
                state = state.copy(desktops = desks)
                continue
            }
            val page = if (a.present("page")) a.integer("page", 0..99).takeIf { it > 0 }
                ?: created ?: invalid("Create a desktop before using page 0.") else runtime.widgets.activePage.also { implicitPage = it }
            val previous = state.pages
            require(page > 0 && page in previous && state.widgets.values.none { it.kind == OwlKind.Face && it.page == page }) { "Select an existing grid or Hyprland desktop." }
            affected += page
            val scene = state.desktops[page]?.takeIf { it.enabled }
            when (op) {
                "pin" -> pin(page, scene, a)
                "folder" -> folder(page, scene, a)
                else -> {
                    require(scene != null) { "Select a Hyprland desktop." }
                    when (op) {
                        "move" -> move(page, scene, a)
                        "open", "return" -> guest(scene, a, op == "open")
                        "save_preset" -> savePreset(scene, a.text("name", 64))
                        else -> put(page, edit(page, scene, op, a))
                    }
                }
            }
            state = state.retainPages(previous)
        }
        require(selectedWidgets.containsAll(pending)) { "Every new OWL file must have a destination." }
    }

    private fun put(page: Int, scene: HyprLayout) {
        state = state.copy(desktops = state.desktops + (page to scene))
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

    private fun widget(file: String, page: Int, inTile: Boolean): TileSpec {
        val item = state.widgets[file] ?: if (file in pending) {
            DeskWidget(page, page, 0, draft?.kind ?: OwlKind.Widget, draft?.size, draft?.minSize ?: (1 to 1), true)
        } else invalid("Select an installed OWL widget or application.")
        require(item.available && item.kind in listOf(OwlKind.Widget, OwlKind.App)) { "Check the OWL file and grant its permissions first." }
        selectedWidgets += file
        if (item.kind == OwlKind.App) return TileSpec(TileContent.OwlApp, file)
        require(placedWidgets.add(file)) { "Place each widget only once." }
        require(state.desktops.values.none { scene ->
            scene.order.any { slot -> scene.spec(slot).let { it.content == TileContent.Owl && it.value == file } }
        }) { "That widget is already in a window. Move the window instead." }
        if (file !in pending) {
            affected += item.page
        }
        val cells = if (inTile) state.cells - file else {
            val grid = grid()
            val free = deskSpace(occupied(page, setOf(file)), grid, item.size ?: (grid.first / 2 to 3), item.minSize)
            state.cells + (file to free)
        }
        state = state.copy(widgets = state.widgets + (file to item.copy(page = page, override = page)), cells = cells)
        return TileSpec(TileContent.Owl, file)
    }

    fun validate(current: DeskState) {
        require(implicitPage == null || implicitPage == runtime.widgets.activePage) { "The active desktop changed." }
        for (entry in selectedApps.values) require(runtime.androidApps.byKey[entry.key] == entry) { "The app list changed. Review the plan." }
        for (name in selectedWidgets) {
            val actual = current.widgets[name]
            require(actual != null && actual.available) { "Waiting for OWL to compile or obtain permission." }
            if (name in pending) {
                require(actual.kind == (draft?.kind ?: OwlKind.Widget)) { "Wrong OWL type." }
                if (draft != null) {
                    require(actual.size == draft.size && actual.minSize == draft.minSize) { "OWL size changed." }
                }
                state.cells[name]?.let { require(it.w >= actual.minSize.first && it.h >= actual.minSize.second) { "Increase the widget size." } }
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

    private fun pin(page: Int, scene: HyprLayout?, a: JSONObject) {
        val value = a.text("value")
        if (value in pending || value in state.widgets) {
            val tile = widget(value, page, scene != null)
            if (scene != null) put(page, scene.add(tile) ?: invalid("No empty window slot."))
            else if (tile.content == TileContent.OwlApp) {
                val label = if (value in pending) requireNotNull(draft).name else runtime.widgets.specs.first { it.file.name == value }.name
                pinShortcut(Shortcut("owl:$value", page, label, owl = value))
            }
        } else {
            val app = app(value)
            if (scene != null) {
                val icon = app.component.flattenToString()
                val updated = scene.addIcon(icon, a.fraction("x", 0f).takeIf { a.present("x") },
                    a.fraction("y", 0f).takeIf { a.present("y") })
                require(updated.icons.any { it.component == icon }) { "No free wallpaper icon position." }
                put(page, updated)
            } else pinShortcut(Shortcut("app:" + app.key, page, app.label, app.component))
        }
    }

    private fun pinShortcut(item: Shortcut) {
        require(state.screen == Screen.MAIN) { "Open the main screen first." }
        val original = state.apps.firstOrNull { it.key == item.key }
        require(original?.folder == null) { "This app is already in a folder." }
        if (original != null) {
            if (original.page == item.page) return
            affected += original.page
        }
        val cell = deskSpace(occupied(item.page, setOf(item.key)), grid(), 1 to 1)
        state = state.copy(apps = state.apps.filterNot { it.key == item.key } + item, cells = state.cells + (item.key to cell))
    }

    private fun folderComponents(action: JSONObject): String {
        val components = applications(action, 2, HYPR_FOLDER_LIMIT).joinToString(",") { it.component.flattenToString() }
        require(components.length <= 8192) { "The folder is too large." }
        return components
    }

    private fun folder(page: Int, scene: HyprLayout?, a: JSONObject) {
        if (scene != null) {
            val value = folderComponents(a)
            if (a.present("slot")) {
                val slot = a.slot(scene)
                val old = scene.spec(slot)
                require(old.content == TileContent.Folder && !old.value.startsWith("folder:")) { "Edit linked folders on their OML page." }
                put(page, scene.edit(slot, old.copy(value = value)))
            } else put(page, scene.add(TileSpec(TileContent.Folder, value)) ?: invalid("No free window slot."))
            return
        }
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
        val entries = applications(a, 2, HYPR_FOLDER_LIMIT).map { app ->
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

    private fun move(page: Int, scene: HyprLayout, action: JSONObject) {
        val destination = action.integer("to", 1..99)
        val (updated, change) = state.moveWindow(page, action.slot(scene), destination)
        transfer = change
        if (state.widgets != updated.widgets) placedWidgets += scene.spec(change.from.slot).value
        affected += destination
        state = updated
    }

    private fun guest(scene: HyprLayout, action: JSONObject, open: Boolean) {
        val slot = action.slot(scene)
        val owner = state.guests[DeskAddress(scene.id, slot)]
        val windows = runtime.androidWindows
        val wm = runtime.wm
        if (!open) {
            require(owner != null && !owner.returning) { "No available guest in this slot." }
            val android = owner.android
            val linux = owner.linux
            if (android != null) {
                require(android.live) { "Wait for the guest to start." }
                command = {
                    require(android.live && !android.returning) { "The Android guest is busy." }
                    windows.fullscreen(android)
                }
            } else {
                requireNotNull(linux)
                command = { require(wm.restore(linux)) { "Linux window unavailable." } }
            }
            return
        }
        require(owner == null && slot in scene.visible && (scene.zoom == null || scene.zoom == slot)) {
            "The guest slot must be visible and empty."
        }
        val tile = scene.spec(slot)
        when (tile.content) {
            TileContent.Android -> {
                val entry = app(if (action.present("value")) action.text("value") else tile.value)
                require(windows.settings.enabled && windows.supported && entry.component.packageName != runtime.context.packageName) {
                    "Enable Android windows and choose a different app from this launcher."
                }
                command = {
                    require(windows.open(scene.id, slot, entry.component, entry.label)) { "Android window unavailable." }
                    runtime.widgets.saveHyprland(scene.show(slot).edit(slot, tile.copy(value = entry.component.flattenToString())))
                }
            }
            TileContent.Linux -> {
                val handle = action.text("value")
                val window = wm.windowByHandle(handle)
                require(wm.tile == null && window != null && window in wm.appWindows && !window.surface.destroyed &&
                    !window.appId.startsWith(TerminalTiles.APP_ID_PREFIX)) { "Select a free Linux window from tasks." }
                command = {
                    require(wm.windowByHandle(handle) === window && wm.embed(window, scene.id, slot)) { "Linux window unavailable." }
                    runtime.widgets.saveHyprland(scene.show(slot))
                }
            }
            else -> invalid("Open a guest in an Android or Linux slot.")
        }
    }

    private fun savePreset(scene: HyprLayout, name: String) {
        val presets = state.presets
        require(name !in presets.styles && name !in presets.layouts && HyprTheme.entries.none { it.name.equals(name, true) }) {
            "Choose a new preset name."
        }
        state = state.copy(presets = HyprPresets(presets.styles + (name to scene.style),
            presets.layouts + (name to HyprArrangement.from(scene))))
    }

    private fun style(scene: HyprLayout, action: JSONObject): HyprLayout {
        var next = scene
        if (action.present("preset")) {
            val name = action.text("preset", 64)
            val builtIn = HyprTheme.entries.firstOrNull { it.name.equals(name, true) }
            val custom = state.presets.styles[name]
            val layout = state.presets.layouts[name]
            require(builtIn != null || custom != null || layout != null) { "Unknown preset." }
            next = (layout?.apply(scene) ?: scene).copy(style = builtIn?.apply(scene.style) ?: custom ?: scene.style)
        }
        if (action.present("layout")) {
            val name = action.text("layout")
            val mode = TileMode.entries.firstOrNull { it.name.equals(name, true) } ?: invalid("Unknown layout.")
            next = next.copy(mode = mode, docking = "", splits = emptyList())
        }
        fun int(key: String, bounds: IntRange, old: Int) = if (action.present(key)) action.integer(key, bounds) else old
        val style = next.style
        return next.copy(
            style = style.copy(
                border = int("border", HyprStyle.borders, style.border),
                gap = int("gap", HyprStyle.gaps, style.gap),
                radius = int("radius", HyprStyle.radii, style.radius),
                opacity = int("opacity", HyprStyle.opacities, style.opacity),
                decorated = action.flag("decorated", style.decorated),
            ),
            dock = action.flag("dock", next.dock || action.present("apps")),
            barVisible = action.flag("bar", next.barVisible),
            dockApps = if (action.present("apps")) applications(action, 0, 6).map { it.component.flattenToString() } else next.dockApps,
        )
    }

    private fun add(page: Int, scene: HyprLayout, action: JSONObject): HyprLayout {
        fun component() = app(action.text("value")).component.flattenToString()
        val tile = when (action.text("kind")) {
            "terminal" -> TileSpec(TileContent.Terminal)
            "music" -> TileSpec(TileContent.Music)
            "files" -> TileSpec(TileContent.Files)
            "linux" -> TileSpec(TileContent.Linux)
            "eta", "agent" -> TileSpec(TileContent.Agent)
            "app", "shortcut" -> TileSpec(TileContent.Shortcut, component())
            "android" -> TileSpec(TileContent.Android, if (action.present("value")) component() else "")
            "web" -> TileSpec(TileContent.Web, hyprWebUrl(action.text("value", 2048)) ?: invalid("Use an HTTPS address."))
            "owl", "owlapp" -> widget(action.text("value"), page, true)
            "folder" -> TileSpec(TileContent.Folder, folderComponents(action))
            else -> invalid("Unknown window kind.")
        }
        return scene.add(tile) ?: invalid("No empty window slot.")
    }

    private fun edit(page: Int, scene: HyprLayout, op: String, a: JSONObject): HyprLayout {
        when (op) {
            "development" -> {
                val file = a.text("value")
                require(widget(file, page, true).content == TileContent.Owl) { "Choose a resource monitor widget." }
                val url = if (a.present("url")) a.text("url", 2048) else "https://developer.android.com"
                return developmentDesk(scene, url, file)
            }
            "add" -> return add(page, scene, a)
            "style" -> return style(scene, a)
            "resize" -> if (a.present("divider")) {
                val index = a.integer("divider", 0..4)
                val handle = runtime.deskViewport(scene).plan(scene).handles.firstOrNull { it.index == index }
                    ?: invalid("Divider unavailable.")
                require(a.present("ratio")) { "Provide a divider ratio." }
                return handle.resize(scene, a.fraction("ratio", .5f, .1f, .9f))
            }
        }
        val slot = a.slot(scene)
        val spec = scene.spec(slot)
        return when (op) {
            "hide" -> scene.hide(slot)
            "show", "focus" -> scene.show(slot)
            "zoom" -> scene.toggle(slot)
            "swap" -> scene.swap(slot, a.slot(scene, "target"))
            "tile" -> scene.show(slot).copy(zoom = null).edit(slot, spec.copy(floating = null))
            "float", "resize" -> {
                val old = spec.floating
                require(op == "float" || old != null) { "Resize a tiled window using its divider." }
                val rect = FloatRect(
                    a.fraction("x", old?.x ?: .1f),
                    a.fraction("y", old?.y ?: .1f),
                    a.fraction("w", old?.width ?: .8f, .1f),
                    a.fraction("h", old?.height ?: .5f, .1f),
                ).bounded()
                scene.show(slot).copy(zoom = null).edit(slot, spec.copy(floating = rect))
            }
            "split" -> {
                val neighbor = if (a.present("target")) a.slot(scene, "target") else null
                val side = a.text("side")
                val edge = SnapSide.entries.firstOrNull { it.name.equals(side, true) } ?: invalid("Unknown side.")
                val space = runtime.deskViewport(scene)
                space.plan(scene).proposal(scene, slot, SnapTarget(neighbor, edge), space::plan)?.scene
                    ?: invalid("Cannot fit that split in the available space.")
            }
            else -> invalid("Unknown workspace operation.")
        }
    }
}
