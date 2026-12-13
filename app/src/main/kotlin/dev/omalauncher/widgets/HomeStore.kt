package dev.omalauncher.widgets

import android.content.Context
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.STORE_APP
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.theme.reorderPageStyles
import dev.omalauncher.upgrade.SyncedFile
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal fun Cell.imported(size: Pair<Int, Int>, from: Int, to: Int, resizable: Boolean): Cell {
    val sized = if (resizable && (w <= 0 || h <= 0)) copy(w = size.first, h = size.second) else this
    return sized.rescaled(from, to, resizable = resizable)
}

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
        layout.restoreShortcutSizes(shortcuts.onGrid(Screen.MAIN))
        synced.onWritten = { text -> prefs.edit { putString(WRITTEN, hash(text)) } }
    }

    internal var ready by mutableStateOf(false)
        private set

    private var applying = false

    fun changed() {
        if (ready && !applying) synced.save()
    }

    suspend fun settle() = synced.settle()

    fun loaded(scope: CoroutineScope) {
        val transfer = prefs.getBoolean(TRANSFER, false)
        if (transfer && !runtime.appsListed) {
            scope.launch {
                snapshotFlow { runtime.appsListed }.first { it }
                open(transfer)
            }
        } else open(transfer)
    }

    private fun open(transfer: Boolean) {
        if (ready) return
        val text = synced.open()
        ready = true
        when {
            text == null -> synced.create()
            // Unedited since the launcher wrote it: the saved layout may be newer (a launcher before this file ran in between).
            hash(text) == prefs.getString(WRITTEN, null) -> {
                table = runCatching { Toml.parse(text) }.getOrDefault(emptyMap())
                synced.setProblems(emptyList())
                synced.save()
            }
            else -> read(text, atStart = true, transfer = transfer)
        }
        if (transfer) prefs.edit { remove(TRANSFER) }
        synced.start { read(it, atStart = false) }
    }

    private fun read(
        text: String,
        atStart: Boolean,
        transfer: Boolean = false,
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
        if (decoded.problems.isNotEmpty() && (engine.androidWidgetKeys.isNotEmpty() || "android_widget" in text)) {
            synced.readable = false
            synced.setProblems(decoded.problems)
            return
        }
        val problems = ArrayList(decoded.problems)
        val screens = if (transfer) {
            val available = HashMap<String, Boolean>()
            fun installed(name: String) = available.getOrPut(name) { shortcutKey(name)?.let(::newShortcut) != null }
            decoded.screens.mapValues { (screen, layout) ->
                if (screen != Screen.MAIN) layout.withInstalledApps(::installed)
                else {
                    val (pages, style) = layout.transferred(runtime.style.style, ::installed)
                    runtime.style.update { style }
                    pages
                }
            }
        } else decoded.screens
        val gone = apply(screens.getValue(Screen.MAIN), problems)
        for (screen in Screen.entries) {
            if (screen == Screen.MAIN) continue
            val section = screens[screen]
            if (section != null) applyOn(screen, section, problems) else if (layout.has(screen)) layout.reset(screen)
        }
        if (atStart && gone) problems.removeAll { it.endsWith(MISSING) }
        synced.setProblems(problems)
        if (transfer || (atStart && gone) || decoded.screens.any { (screen, l) -> l.columns != layout.columnsOf(screen) }) synced.save()
    }

    internal fun capture(): Map<Screen, HomeLayout>? {
        if (!ready || !synced.readable || errors.isNotEmpty() || !runtime.appsListed) return null
        return Screen.entries.filter { it == Screen.MAIN || layout.has(it) }.associateWith { snapshot(it, fullKeys = true) }
    }

    private val gridUndo = GridUndoStore(File(context.noBackupFilesDir, "oml-previous-grid"))
    private val gridLock = Mutex()

    internal fun gridSnapshot(): GridSnapshot? {
        val style = runtime.style
        if (style.errors.isNotEmpty() || layout.columnsOf(Screen.MAIN) != style.style[Style.COLUMNS]) return null
        if (engine.specs.any { spec ->
                engine.onHome(spec) && spec.program == null &&
                    layout.pageOn(spec.file.name, if (spec.isFace) FACE_PAGE else 1) != spec.page
            }) return null
        val screens = capture() ?: return null
        val ids = screens.mapValues { (screen, contents) ->
            val pages = engine.itemsByPageOn(screen).keys.sorted()
            if (pages.size != contents.pages.size) return null
            pages
        }
        val inherited = screens.keys.associateWith { screen ->
            engine.specs.filter { engine.onHome(it) && layout.page(it.file.name, screen) == null }
                .mapTo(mutableSetOf()) { it.file.name }
        }.filterValues { it.isNotEmpty() }
        return GridSnapshot(screens, style.style[Style.ROWS], ids, inherited, style.style[Style.PAGE_DESIGNS], style.style[Style.HOME_PAGE])
    }

    internal suspend fun previousGrid(current: GridSnapshot) = withContext(Dispatchers.IO) { gridUndo.load(current) }

    internal suspend fun commitGrid(
        before: GridSnapshot,
        after: GridSnapshot,
        undo: Boolean,
        valid: () -> Boolean,
    ): Boolean {
        if (before == after || !before.hasSameGridItems(after) || !gridLock.tryLock()) return false
        try {
            settle()
            fun widgetPages() = engine.specs.filter { engine.onHome(it) && !it.isFace }
                .associate { it.file.name to (it.program?.page ?: 1) }
            val defaults = widgetPages()
            fun current() = valid() && gridSnapshot() == before && widgetPages() == defaults
            if (!current()) return false
            val original = table
            val entries = HomeFile.encode(original, after.screens.getValue(Screen.MAIN), after.screens)
            val text = Toml.write(entries, HomeFile.HEADER)
            val icons = shortcuts.onGrid(Screen.MAIN)
            val folders = icons.filterIsInstance<Folder>().associate { folder -> folder.apps.map { it.key } to folder.key }
            val positions = after.positions(folders, defaults)
            val iconKeys = icons.mapTo(mutableSetOf()) { it.key }
            val main = positions.getValue(Screen.MAIN)
            if (!main.keys.containsAll(iconKeys) || text.toByteArray().size > 1024 * 1024) return false
            val decoded = HomeFile.decode(Toml.parse(text), after.columns)
            if (decoded.problems.isNotEmpty() || decoded.screens.keys != after.screens.keys) return false
            val previous = previousGrid(before)
            if (undo && previous != after) return false
            return withContext(NonCancellable) {
                if (!undo) withContext(Dispatchers.IO) { gridUndo.save(before, after) }
                var replaced = false
                try {
                    replaced = runtime.style.replaceGrid(synced, text, after, {
                        original == table && current()
                    }) {
                        applying = true
                        try {
                            table = entries
                            shortcuts.installGrid(main)
                            layout.installGrid(after.columns, positions, iconKeys)
                            engine.repage()
                        } finally {
                            applying = false
                        }
                    }
                    replaced
                } finally {
                    if (undo && replaced) withContext(Dispatchers.IO) { gridUndo.clear() }
                    if (!undo && !replaced) withContext(Dispatchers.IO) {
                        if (previous != null) gridUndo.save(previous, before) else gridUndo.clear()
                    }
                }
            }
        } finally {
            gridLock.unlock()
        }
    }

    internal fun compatible(screens: Map<Screen, HomeLayout>, apps: Set<String>): Boolean {
        if (screens.any { (screen, value) -> layout.columnsOf(screen) != value.columns }) return false
        val known = shortcuts.items.mapTo(HashSet()) { it.key }
        return (apps - known + (known - apps)).all { newShortcut(it) != null }
    }

    internal suspend fun restore(
        base: Map<Screen, HomeLayout>,
        next: Map<Screen, HomeLayout>,
        apps: Set<String>,
    ): Boolean {
        val original = table
        val text = Toml.write(HomeFile.encode(original, next.getValue(Screen.MAIN), next), HomeFile.HEADER)
        if (text.toByteArray().size > 1024 * 1024) return false
        val parsed = Toml.parse(text)
        val decoded = HomeFile.decode(parsed, layout.columnsOf(Screen.MAIN), layout::columnsOf)
        if (decoded.problems.isNotEmpty() || decoded.screens.keys != next.keys) return false
        return synced.replace(text, { table == original && capture() == base && compatible(next, apps) }) {
            read(text, atStart = false)
        }
    }

    private fun snapshot(screen: Screen, fullKeys: Boolean = false): HomeLayout {
        fun appKey(key: String) = if (fullKeys) key else fileKey(key)
        val pages = ArrayList<PageEntry>()
        val byPage = engine.itemsByPageOn(screen)
        for (page in byPage.keys.sorted()) {
            val items = byPage.getValue(page)
            for (item in items) if (item is WidgetItem && item.isFace) pages += FacePage(item.key)
            val tiles =
                items
                    .filterNot { it.isFace }
                    .sortedWith(compareBy({ layout.cell(it.key, screen)?.y ?: Int.MAX_VALUE }, { layout.cell(it.key, screen)?.x ?: Int.MAX_VALUE }))
                    .map { item ->
                        val cell = layout.cell(item.key, screen)
                        when (item) {
                            is WidgetItem -> WidgetTile(item.key, cell)
                            is AndroidWidgetItem -> AndroidWidgetTile(item.key, item.provider, item.profile, cell)
                            is Shortcut -> AppTile(appKey(item.key), cell)
                            is Folder -> FolderTile(item.name, item.apps.map { appKey(it.key) }, cell)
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
    ) {
        val numbers = HomeFile.numbers(section.pages)
        val cols = layout.columnsOf(screen)
        val onHome = engine.itemsByPageOn(Screen.MAIN).values.flatten().associateBy { it.key }
        val specs = engine.specs.filter(engine::onHome).associateBy { it.file.name }
        val placed = HashSet<String>()
        val moves = ArrayList<Pair<HomeItem, Int>>()
        val cells = HashMap<String, Cell?>()
        val prefix = "${screen.key}."

        fun item(
            tile: Tile,
            where: String,
        ): HomeItem? {
            val key =
                when (tile) {
                    is WidgetTile -> tile.file
                    is AndroidWidgetTile -> tile.key
                    is AppTile -> shortcutKey(tile.app)
                    is FolderTile -> tile.apps.firstNotNullOfOrNull(::shortcutKey)?.let { first -> shortcuts.items.firstOrNull { it.key == first }?.folder }
                }
            val item = key?.let(onHome::get)
            return when {
                item == null -> null.also { problems += "$where: ${(tile as? WidgetTile)?.file ?: (tile as? AppTile)?.app ?: "the folder"} isn't on home; the pages at the top put things on home" }
                !placed.add(item.key) -> null.also { problems += "$where: ${item.key} is on this screen already; left out here" }
                else -> item
            }
        }

        section.pages.forEachIndexed { i, entry ->
            val page = numbers[i]
            val where = "${prefix}page ${i + 1}"
            when (entry) {
                is FacePage -> {
                    val item = item(WidgetTile(entry.file), where) ?: return@forEachIndexed
                    if (!item.isFace) problems += "$where: ${entry.file} isn't a face; write it as a tile" else moves += item to page
                }
                is TilePage -> {
                    val taken = ArrayList<Cell>()
                    entry.tiles.forEachIndexed { j, tile ->
                        val at = "$where, tile ${j + 1}"
                        val item = item(tile, at) ?: return@forEachIndexed
                        if (item.isFace) {
                            problems += "$at: ${item.key} is a face; write it as a page, face = \"${item.key}\""
                            return@forEachIndexed
                        }
                        moves += item to page
                        cells[item.key] = cell(tile.cell, sizeOf(item.key, screen, specs, cols), section.columns, cols, item.resizable, taken, at, problems)
                    }
                }
            }
        }

        applying = true
        try {
            for ((item, page) in moves) if (layout.page(item.key, screen) != page) engine.moveToPage(item, page, screen)
            for ((key, cell) in cells) if (cell == null) layout.clearCell(key, screen) else layout.set(key, cell, screen)
            layout.save()
        } finally {
            applying = false
        }
    }

    private fun apply(
        file: HomeLayout,
        problems: MutableList<String>,
    ): Boolean {
        val numbers = HomeFile.numbers(file.pages)
        val specs = engine.specs.filter(engine::onHome).associateBy { it.file.name }
        val sharedColumns = layout.columnsOf(Screen.MAIN)
        var gone = false
        val placed = HashSet<String>()
        val widgets = ArrayList<Pair<WidgetSpec, Int>>()
        val native = ArrayList<AndroidWidgetItem>()
        val apps = ArrayList<Shortcut>()
        val folders = ArrayList<FolderEntry>()
        val cells = HashMap<String, Cell?>()
        val known = shortcuts.items.associateBy { it.key }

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
            val local = runtime.style.style.pageDesign(page).columns
            val cols = local ?: sharedColumns
            val where = "page ${i + 1}"
            when (entry) {
                is FacePage -> widget(entry.file, page, face = true, where)
                is TilePage -> {
                    val taken = ArrayList<Cell>()
                    entry.tiles.forEachIndexed { j, tile ->
                        val at = "$where, tile ${j + 1}"
                        val key: String
                        val size: Pair<Int, Int>
                        when (tile) {
                            is WidgetTile -> {
                                if (!widget(tile.file, page, face = false, at)) return@forEachIndexed
                                key = tile.file
                                size = sizeOf(key, Screen.MAIN, specs, cols)
                            }
                            is AndroidWidgetTile -> {
                                key = tile.key
                                if (!placed.add(key)) return@forEachIndexed
                                size = tile.cell?.takeIf { it.w in 1..cols && it.h in 1..4096 }?.let { it.w to it.h }
                                    ?: (minOf(2, cols) to 2)
                                native += AndroidWidgetItem(key, tile.provider, tile.profile, page, size)
                            }
                            is AppTile -> {
                                key = app(tile.app, page, null, at)?.key ?: return@forEachIndexed
                                size = 1 to 1
                            }
                            is FolderTile -> {
                                val first = tile.apps.firstNotNullOfOrNull(::shortcutKey)
                                val folder = first?.let { known[it] }?.folder?.takeUnless { id -> folders.any { it.key == id } }
                                    ?: ("folder:" + System.currentTimeMillis().toString(36) + "-$i-$j")
                                val members = tile.apps.mapNotNull { app(it, page, folder, at) }
                                if (members.isEmpty()) return@forEachIndexed
                                folders += FolderEntry(folder, page, tile.name)
                                key = folder
                                size = 1 to 1
                            }
                        }
                        if (key in cells) return@forEachIndexed
                        cells[key] = cell(tile.cell, size, local ?: file.columns, cols, tile is WidgetTile || tile is AndroidWidgetTile, taken, at, problems)
                    }
                }
            }
        }

        applying = true
        try {
            for ((spec, page) in widgets) if (layout.page(spec.file.name, Screen.MAIN) != page) engine.moveToPage(WidgetItem(spec), page, Screen.MAIN)
            shortcuts.replace(apps, folders)
            layout.replaceAndroidWidgets(native)
            for ((key, cell) in cells) if (cell == null) layout.clearCell(key, Screen.MAIN) else layout.set(key, cell, Screen.MAIN)
            layout.save()
        } finally {
            applying = false
        }
        return gone
    }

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
        val c = cell?.imported(size, from, to, resizable)
        return when {
            c == null -> null
            c.x + c.w > to -> null.also { problems += "$at: off the grid's $to columns; it took the first free spot" }
            taken.any { it.overlaps(c) } -> null.also { problems += "$at: overlaps a tile before it; it took the first free spot" }
            else -> c.also { taken += it }
        }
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
        val target = shortcutTarget(n)
        if (target == STORE_APP || PREFIXES.any { target.startsWith(it) }) return n
        if ('/' in n) return APP + n
        runtime.androidApps.apps.firstOrNull { it.profile == null && it.component.packageName == n }?.let { return APP + it.key }
        return shortcuts.items.firstOrNull { it.key.startsWith(APP) && it.profile == null && it.component?.packageName == n }?.key
    }

    private fun newShortcut(key: String): Shortcut? = resolveShortcut(shortcutTarget(key))?.copy(key = key)

    private fun resolveShortcut(key: String): Shortcut? =
        when {
            key.startsWith(APP) -> runtime.androidApps.apps.firstOrNull { APP + it.key == key }?.let { Shortcut(key, 1, it.label, component = it.component, profile = it.profile) }
            key.startsWith(LINUX) -> runtime.linuxApps.apps.firstOrNull { LINUX + it.id == key }?.let { Shortcut(key, 1, it.name, linux = it) }
            key.startsWith(OWL) -> engine.specs.app(key.removePrefix(OWL))?.let { Shortcut(key, 1, it.name, owl = it.file.name) }
            key.startsWith(SHORTCUT) ->
                runtime.androidApps.shortcuts.firstOrNull { SHORTCUT + it.key == key }?.let {
                    Shortcut(key, 1, it.label, profile = it.profile, androidShortcut = it.ref)
                }
            key == STORE_APP -> Shortcut(key, 1, runtime.storeLabel)
            else -> null
        }

    companion object {
        const val FILE = "layout.toml"
        const val ERRORS = "errors.txt"

        const val GUEST_DIR = ".config/omalauncher/home"

        internal const val TRANSFER = "home_desktop_restored"
        internal const val WRITTEN = "home_layout_written"
        private const val MISSING = " isn't in widgets/; left out"
        private const val APP = "app:"
        private const val LINUX = "linux:"
        private const val OWL = "owl:"
        private const val SHORTCUT = "shortcut:"
        private val PREFIXES = listOf(APP, LINUX, OWL, SHORTCUT)
    }

    private fun hash(text: String) = sha256Hex(text.toByteArray())
}

internal fun HomeLayout.transferred(style: Style, installed: (String) -> Boolean): Pair<HomeLayout, Style> {
    val filtered = filterApps(installed)
    val layout = copy(pages = filtered.filterNotNull())
    if (pages.size == layout.pages.size) return layout to style
    val before = HomeFile.numbers(pages)
    val after = HomeFile.numbers(layout.pages).iterator()
    val numbers = before.mapIndexed { i, page -> page to if (filtered[i] == null) FACE_PAGE else after.next() }.toMap()
    val lostStart = style[Style.HOME_PAGE].takeIf { it in before && filtered[before.indexOf(it)] == null }
    return layout to style.reorderPageStyles(numbers, lostStart)
}

internal fun HomeLayout.withInstalledApps(installed: (String) -> Boolean) = copy(pages = filterApps(installed).filterNotNull())

private fun HomeLayout.filterApps(installed: (String) -> Boolean) = pages.map { page ->
    if (page !is TilePage) return@map page
    val tiles = page.tiles.mapNotNull { tile ->
        when (tile) {
            is WidgetTile, is AndroidWidgetTile -> tile
            is AppTile -> tile.takeIf { installed(it.app) }
            is FolderTile -> {
                val apps = tile.apps.filter(installed)
                when (apps.size) {
                    0 -> null
                    1 -> AppTile(apps.single(), tile.cell)
                    else -> tile.copy(apps = apps)
                }
            }
        }
    }
    if (tiles.isEmpty()) null else TilePage(tiles)
}
