package dev.omalauncher.widgets

import android.content.ComponentName
import android.content.Context
import androidx.annotation.MainThread
import androidx.core.content.edit
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.SyncedFile
import java.io.File

/** [WidgetLayout] and [Shortcuts] keep their own saved copies for a launcher before layout.toml; the file wins when they differ. */
@MainThread
class HomeStore(
    context: Context,
    private val engine: WidgetEngine,
    private val runtime: Runtime,
) {
    private val dir = LauncherData.homeDir(context)
    private val layout get() = engine.layout
    private val shortcuts get() = engine.shortcuts
    private val androidWidgets get() = engine.androidWidgets

    /** Keys this launcher doesn't know are written back as they were. */
    private var table: Map<String, Any> = emptyMap()

    private val synced =
        SyncedFile(File(dir, FILE), File(dir, ERRORS), "home's layout") {
            table = HomeFile.encode(table, snapshot(Screen.MAIN), Screen.entries.filter { it != Screen.MAIN && layout.has(it) }.associateWith(::snapshot))
            Toml.write(table, HomeFile.HEADER)
        }

    val errors get() = synced.errors

    private val prefs = LauncherData.prefs(context)

    init {
        synced.onWritten = { text -> prefs.edit { putString(WRITTEN, hash(text)) } }
    }

    private var ready = false

    private var applying = false

    internal val acceptsPlacements get() = ready && !applying && synced.readable

    fun changed() {
        if (ready && !applying) synced.save()
    }

    fun loaded() {
        if (ready) return
        val text = synced.open()
        if (!runtime.canSaveHomeLayout) {
            synced.report("$FILE: couldn't preserve the previous layout; no changes will be saved here until the next launch")
            return
        }
        ready = true
        when {
            text == null -> synced.create()
            // Unedited since the launcher wrote it: the saved layout may be newer (a launcher before this file ran in between).
            hash(text) == prefs.getString(WRITTEN, null) -> {
                table = runCatching { Toml.parse(text) }.getOrDefault(emptyMap())
                synced.setProblems(emptyList())
                synced.save()
            }
            else -> read(text, atStart = true)
        }
        synced.start { read(it, atStart = false) }
    }

    private fun read(
        text: String,
        atStart: Boolean,
    ) {
        if (text.isBlank()) {
            synced.readable = true
            synced.setProblems(emptyList())
            table = emptyMap()
            synced.save()
            return
        }
        val parsed =
            try {
                Toml.parse(text)
            } catch (e: Toml.Error) {
                synced.readable = false
                synced.setProblems(listOf("$FILE ${e.message}; nothing in it was applied, and moving things on home won't save it until it's fixed"))
                return
            }
        synced.readable = true
        table = parsed
        // Says nothing about pages, as a file of only `version`: nothing to move, and apps left out mustn't all come off.
        if ("page" !in parsed) {
            synced.setProblems(listOf("$FILE: no [[page]]; home stays as it is"))
            return
        }
        val decoded = HomeFile.decode(parsed, layout.columnsOf(Screen.MAIN), layout::columnsOf)
        val problems = ArrayList(decoded.problems)
        val gone: Boolean?
        var accepted = true
        applying = true
        try {
            gone = apply(decoded.layout, problems)
            if (gone != null) for (screen in Screen.entries) {
                if (screen == Screen.MAIN) continue
                val section = decoded.screens[screen]
                if (section != null) {
                    if (!applyOn(screen, section, problems)) accepted = false
                } else if (layout.has(screen)) {
                    androidWidgets.resetLayerVisibility(screen)
                    layout.reset(screen)
                }
            }
        } finally {
            applying = false
        }
        if (atStart && gone == true) problems.removeAll { it.endsWith(MISSING) }
        synced.setProblems(problems)
        synced.readable = gone != null && accepted
        if ((atStart && gone == true) || decoded.screens.any { (screen, l) -> l.columns != layout.columnsOf(screen) }) synced.save()
    }

    private fun snapshot(screen: Screen): HomeLayout {
        val pages = ArrayList<PageEntry>()
        val byPage = engine.itemsByPageOn(screen)
        for (page in byPage.keys.sorted()) {
            val items = byPage.getValue(page)
            val owner = layout.owner(items, screen)
            val overlays = if (owner == null) emptyList() else items.filterIsInstance<AndroidWidget>().filter { it.faceLayer }
            for (item in items) if (item is WidgetItem && item.isFace) {
                pages += FacePage(item.key, if (item.key == owner?.key) overlays.map { AndroidTile(it.provider.flattenToShortString(), it.id, layout.cell(it.key, screen), layout.faceFrame(it.key, screen)) } else emptyList())
            }
            val tiles =
                items
                    .filterNot { it.isFace || (owner != null && it.isFaceLayer) }
                    .sortedWith(compareBy({ layout.cell(it.key, screen)?.y ?: Int.MAX_VALUE }, { layout.cell(it.key, screen)?.x ?: Int.MAX_VALUE }))
                    .map { item ->
                        val cell = layout.cell(item.key, screen)
                        when (item) {
                            is WidgetItem -> WidgetTile(item.key, cell)
                            is Shortcut -> AppTile(fileKey(item.key), cell)
                            is AndroidWidget -> AndroidTile(item.provider.flattenToShortString(), item.id, cell)
                            is Folder -> FolderTile(item.name, item.apps.map { fileKey(it.key) }, cell)
                        }
                    }
            if (tiles.isNotEmpty()) pages += TilePage(tiles)
        }
        return HomeLayout(layout.columnsOf(screen), pages)
    }

    private fun applyOn(
        screen: Screen,
        section: HomeLayout,
        problems: MutableList<String>,
    ): Boolean {
        val numbers = HomeFile.numbers(section.pages)
        val cols = layout.columnsOf(screen)
        val onHome = engine.itemsByPageOn(Screen.MAIN).values.flatten().associateBy { it.key }
        val specs = engine.specs.filter(engine::onHome).associateBy { it.file.name }
        val placed = HashSet<String>()
        val moves = ArrayList<Pair<HomeItem, Int>>()
        val positions = LinkedHashMap<String, HomePlacement>()
        val prefix = "${screen.key}."

        fun item(
            tile: Tile,
            where: String,
        ): HomeItem? {
            val key =
                when (tile) {
                    is WidgetTile -> tile.file
                    is AppTile -> shortcutKey(tile.app)
                    is AndroidTile -> AndroidWidget.keyOf(tile.id)
                    is FolderTile -> tile.apps.firstNotNullOfOrNull(::shortcutKey)?.let { first -> shortcuts.items.firstOrNull { it.key == first }?.folder }
                }
            val item = key?.let(onHome::get)
            return when {
                item == null -> {
                    val name = when (tile) {
                        is WidgetTile -> tile.file
                        is AppTile -> tile.app
                        is AndroidTile -> "Android widget ${tile.id}"
                        is FolderTile -> tile.name ?: "the folder"
                    }
                    problems += "$where: $name isn't on home; the pages at the top put things on home"
                    null
                }
                tile is AndroidTile && (item !is AndroidWidget || !tile.matches(item)) -> null.also {
                    problems += "$where: Android widget ${tile.id} belongs to a different provider"
                }
                !placed.add(item.key) -> null.also { problems += "$where: ${item.key} is on this screen already; left out here" }
                else -> item
            }
        }

        section.pages.forEachIndexed { i, entry ->
            val page = numbers[i]
            val where = "${prefix}page ${i + 1}"
            val tiles = when (entry) {
                is FacePage -> {
                    val item = item(WidgetTile(entry.file), where) ?: return@forEachIndexed
                    if (!item.isFace) {
                        problems += "$where: ${entry.file} isn't a face; write it as a tile"
                        return@forEachIndexed
                    }
                    moves += item to page
                    entry.overlays
                }
                is TilePage -> entry.tiles
            }
            val taken = ArrayList<Cell>()
            tiles.forEachIndexed { j, tile ->
                val at = "$where, tile ${j + 1}"
                val item = item(tile, at) ?: return@forEachIndexed
                if (item.isFace) {
                    problems += "$at: ${item.key} is a face; write it as a page, face = \"${item.key}\""
                    return@forEachIndexed
                }
                if (entry is FacePage && !item.isFaceLayer) {
                    problems += "$at: ${item.key} was not created as a KWGT layer"
                    return@forEachIndexed
                }
                moves += item to page
                if (entry is FacePage && tile is AndroidTile && tile.frame != null) {
                    positions[item.key] = HomePlacement(item.key, page, frame = tile.frame)
                    return@forEachIndexed
                }
                val size = if (item is AndroidWidget) sizeOf(item, screen) else sizeOf(item.key, screen, specs, cols)
                positions[item.key] = HomePlacement(item.key, page, cell(tile.cell, size, section.columns, cols, item.resizable, taken, at, problems))
            }
        }

        if (!checkPositions(screen, positions.values.toList(), problems)) return false
        for ((item, page) in moves) if (layout.page(item.key, screen) != page || (item is AndroidWidget && screen in item.hiddenLayerScreens)) {
            engine.moveToPage(item, page, screen)
        }
        savePositions(screen, positions.values)
        return true
    }

    private fun apply(
        file: HomeLayout,
        problems: MutableList<String>,
    ): Boolean? {
        val numbers = HomeFile.numbers(file.pages)
        val specs = engine.specs.filter(engine::onHome).associateBy { it.file.name }
        val cols = layout.columnsOf(Screen.MAIN)
        var gone = false
        val placed = HashSet<String>()
        val widgets = ArrayList<Pair<WidgetSpec, Int>>()
        val androids = ArrayList<Pair<AndroidWidget, Int>>()
        val apps = ArrayList<Shortcut>()
        val folders = ArrayList<FolderEntry>()
        val positions = LinkedHashMap<String, HomePlacement>()
        val known = shortcuts.items.associateBy { it.key }
        val savedWidgets = androidWidgets.items.associateBy { it.id }

        fun widget(
            name: String,
            page: Int,
            face: Boolean,
            where: String,
        ): Boolean {
            val spec = specs[name]
            when {
                spec == null -> {
                    gone = true
                    problems += "$where: $name$MISSING"
                }
                spec.isFace != face -> problems += if (face) "$where: $name isn't a face; write it as a tile" else "$where: $name is a face; write it as a page, face = \"$name\""
                !placed.add(name) -> problems += "$where: $name is on home already; left out here"
                else -> {
                    widgets += spec to page
                    return true
                }
            }
            return false
        }

        fun app(
            name: String,
            page: Int,
            folder: String?,
            where: String,
        ): Shortcut? {
            val key = shortcutKey(name)
            val app = key?.let { known[it] ?: newShortcut(it) }
            return when {
                app == null -> null.also { problems += "$where: $name isn't an app on this phone; see the drawer" }
                !placed.add(app.key) -> null.also { problems += "$where: $name is on home already; left out here" }
                else -> app.copy(page = page, folder = folder).also { apps += it }
            }
        }

        file.pages.forEachIndexed { i, entry ->
            val page = numbers[i]
            val where = "page ${i + 1}"
            val tiles = when (entry) {
                is FacePage -> if (widget(entry.file, page, face = true, where)) entry.overlays else emptyList()
                is TilePage -> entry.tiles
            }
            val taken = ArrayList<Cell>()
            tiles.forEachIndexed { j, tile ->
                val at = "$where, tile ${j + 1}"
                val key: String
                val size: Pair<Int, Int>
                when (tile) {
                    is WidgetTile -> {
                        if (!widget(tile.file, page, face = false, at)) return@forEachIndexed
                        key = tile.file
                        size = sizeOf(key, Screen.MAIN, specs, cols)
                    }
                    is AppTile -> {
                        key = app(tile.app, page, null, at)?.key ?: return@forEachIndexed
                        size = 1 to 1
                    }
                    is AndroidTile -> {
                        val widget = savedWidgets[tile.id]
                        if (widget == null) {
                            problems += "$at: Android widget ${tile.id} isn't on this phone; add it from the Android widgets menu"
                            return@forEachIndexed
                        }
                        if (entry is FacePage && !widget.faceLayer) {
                            problems += "$at: Android widget ${tile.id} was not created as a KWGT layer"
                            return@forEachIndexed
                        }
                        if (!tile.matches(widget)) {
                            problems += "$at: Android widget ${tile.id} belongs to a different provider"
                            return@forEachIndexed
                        }
                        if (!placed.add(widget.key)) {
                            problems += "$at: Android widget ${tile.id} is on home already; left out here"
                            return@forEachIndexed
                        }
                        androids += widget to page
                        key = widget.key
                        size = sizeOf(widget, Screen.MAIN)
                    }
                    is FolderTile -> {
                        val first = tile.apps.firstNotNullOfOrNull(::shortcutKey)
                        val folder = first?.let { known[it] }?.folder ?: ("folder:" + System.currentTimeMillis().toString(36) + "-$i-$j")
                        val members = tile.apps.mapNotNull { app(it, page, folder, at) }
                        if (members.isEmpty()) return@forEachIndexed
                        folders += FolderEntry(folder, page, tile.name)
                        key = folder
                        size = 1 to 1
                    }
                }
                if (key in positions) return@forEachIndexed
                if (entry is FacePage && tile is AndroidTile && tile.frame != null) {
                    positions[key] = HomePlacement(key, page, frame = tile.frame)
                    return@forEachIndexed
                }
                positions[key] = HomePlacement(key, page, cell(tile.cell, size, file.columns, cols, tile is WidgetTile || tile is AndroidTile, taken, at, problems))
            }
        }

        if (!checkPositions(Screen.MAIN, positions.values.toList(), problems) { item -> item.key in positions || item !is Shortcut && item !is Folder }) return null
        for ((spec, page) in widgets) if (layout.page(spec.file.name, Screen.MAIN) != page) engine.moveToPage(WidgetItem(spec), page, Screen.MAIN)
        for ((widget, page) in androids) if (widget.page != page) androidWidgets.move(widget.key, page, Screen.MAIN)
        shortcuts.replace(apps, folders)
        savePositions(Screen.MAIN, positions.values)
        return gone
    }

    private fun checkPositions(
        screen: Screen,
        requested: List<HomePlacement>,
        problems: MutableList<String>,
        retain: (HomeItem) -> Boolean = { true },
    ): Boolean {
        val current = engine.itemsByPageOn(screen).values.flatten()
        val saved = current.filterNot(HomeItem::isFace).map { item ->
            val cell = layout.cell(item.key, screen)?.let { if (item.resizable) it else it.copy(w = 1, h = 1) }
            HomePlacement(item.key, item.page, cell, layout.faceFrame(item.key, screen))
        }
        val removed = current.filterNot(retain).mapTo(HashSet()) { it.key }
        val fixedUsedRows = current.filter(HomeItem::isFace).maxOfOrNull { item -> layout.cell(item.key, screen)?.let { it.y + 1 } ?: 0 } ?: 0
        val metrics = layout.measured(face = true)?.takeIf { it.screen == screen }
        val conflicts = homePlacementConflicts(saved, requested, metrics, removed, fixedUsedRows)
        for ((key, other, needsMeasurement, fromRowChange) in conflicts) {
            val reason = when {
                needsMeasurement -> "open the ${screen.key} home screen, then save an edit to layout.toml to check $key against $other"
                fromRowChange -> "changing the number of grid rows makes $key overlap $other"
                else -> "$key overlaps $other"
            }
            problems += "${screen.key}: $reason; the saved positions for this screen were kept"
        }
        return conflicts.isEmpty()
    }

    private fun savePositions(screen: Screen, positions: Collection<HomePlacement>) {
        for ((key, _, cell, frame) in positions) when {
            frame != null -> layout.setFaceFrame(key, frame, screen)
            cell != null -> layout.set(key, cell, screen)
            else -> {
                layout.setFaceFrame(key, null, screen)
                layout.clearCell(key, screen)
            }
        }
        layout.save()
    }

    private fun sizeOf(
        widget: AndroidWidget,
        screen: Screen,
    ): Pair<Int, Int> = layout.cell(widget.key, screen)?.let { it.w to it.h } ?: widget.size

    private fun AndroidTile.matches(widget: AndroidWidget) =
        ComponentName.unflattenFromString(provider) == widget.provider

    private fun sizeOf(
        key: String,
        screen: Screen,
        specs: Map<String, WidgetSpec>,
        cols: Int,
    ): Pair<Int, Int> = layout.cell(key, screen)?.let { it.w to it.h } ?: specs[key]?.size ?: (cols / 2 to 3)

    private fun cell(
        cell: Cell?,
        size: Pair<Int, Int>,
        from: Int,
        to: Int,
        resizable: Boolean,
        taken: MutableList<Cell>,
        at: String,
        problems: MutableList<String>,
    ): Cell? {
        val c = cell?.let { rescaled(it, size, from, to, resizable) }
        return when {
            c == null -> null
            c.x + c.w > to -> null.also { problems += "$at: off the grid's $to columns; it took the first free spot" }
            taken.any { it.overlaps(c) } -> null.also { problems += "$at: overlaps a tile before it; it took the first free spot" }
            else -> c.also { taken += it }
        }
    }

    private fun rescaled(
        c: Cell,
        size: Pair<Int, Int>,
        from: Int,
        to: Int,
        resizable: Boolean,
    ): Cell {
        val sized = if (!resizable) c.copy(w = 1, h = 1) else if (c.w <= 0 || c.h <= 0) c.copy(w = size.first, h = size.second) else c
        return sized.rescaled(from, to)
    }

    private fun fileKey(key: String): String {
        if (!key.startsWith(APP)) return key
        val app = key.removePrefix(APP)
        if ('@' in app) return app
        val pkg = app.substringBefore('/')
        val drawer = runtime.androidApps.apps.filter { it.profile == null && it.component.packageName == pkg }
        return if (drawer.size == 1 && drawer[0].key == app) pkg else app
    }

    private fun shortcutKey(name: String): String? {
        val n = name.trim()
        if (PREFIXES.any { n.startsWith(it) }) return n
        if ('/' in n) return APP + n
        runtime.androidApps.apps.firstOrNull { it.profile == null && it.component.packageName == n }?.let { return APP + it.key }
        return shortcuts.items.firstOrNull { it.key.startsWith(APP) && it.profile == null && it.component?.packageName == n }?.key
    }

    private fun newShortcut(key: String): Shortcut? =
        when {
            key.startsWith(APP) -> runtime.androidApps.apps.firstOrNull { APP + it.key == key }?.let { Shortcut(key, 1, it.label, component = it.component, profile = it.profile) }
            key.startsWith(LINUX) -> runtime.linuxApps.apps.firstOrNull { LINUX + it.id == key }?.let { Shortcut(key, 1, it.name, linux = it) }
            key.startsWith(OWL) -> engine.specs.app(key.removePrefix(OWL))?.let { Shortcut(key, 1, it.name, owl = it.file.name) }
            key.startsWith(SHORTCUT) ->
                runtime.androidApps.shortcuts.firstOrNull { SHORTCUT + it.key == key }?.let {
                    Shortcut(key, 1, it.label, profile = it.profile, androidShortcut = it.ref)
                }
            else -> null
        }

    companion object {
        const val FILE = "layout.toml"
        const val ERRORS = "errors.txt"

        const val GUEST_DIR = ".config/omalauncher/home"

        private const val WRITTEN = "home_layout_written"
        private const val MISSING = " isn't in widgets/; left out"
        private const val APP = "app:"
        private const val LINUX = "linux:"
        private const val OWL = "owl:"
        private const val SHORTCUT = "shortcut:"
        private val PREFIXES = listOf(APP, LINUX, OWL, SHORTCUT)
    }

    private fun hash(text: String) = sha256Hex(text.toByteArray())
}
