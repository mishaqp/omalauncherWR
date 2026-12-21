package dev.omalauncher.widgets

import dev.omalauncher.diagnostics.Area
import dev.omalauncher.diagnostics.LauncherDiagnostics
import dev.omalauncher.diagnostics.Signal
import android.content.Context
import androidx.annotation.MainThread
import androidx.core.content.edit
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.STORE_APP
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.upgrade.SyncedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** [WidgetLayout] and [Shortcuts] keep their own saved copies for a launcher before layout.toml; the file wins when they differ. */
@MainThread
class HomeStore(
    private val context: Context,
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
            val drawer = buildMap<String, AndroidApp?> {
                if (shortcuts.items.any { it.key.startsWith(APP) }) {
                    for (app in runtime.androidApps.apps) {
                        if (app.profile != null) continue
                        val pkg = app.component.packageName
                        put(pkg, if (containsKey(pkg)) null else app)
                    }
                }
            }
            val others = Screen.entries.filter { it != Screen.MAIN && layout.has(it) }.associateWith { snapshot(it, drawer) }
            table = HomeFile.encode(table, snapshot(Screen.MAIN, drawer), others)
            Toml.write(table, HomeFile.HEADER)
        }

    val errors get() = synced.errors

    private val prefs = LauncherData.prefs(context)

    init {
        synced.onWritten = { text -> prefs.edit { putString(WRITTEN, hash(text)) } }
    }

    private var ready = false

    private var applying = false

    fun changed() {
        if (ready && !applying) synced.save()
    }

    suspend fun settle() = synced.settle()

    internal suspend fun migrating(): Boolean {
        if (layout.previousCache != null) return true
        if (!layout.checkPreviousFile) return false
        return withContext(Dispatchers.IO) {
            val file = File(dir, FILE)
            file.exists() && runCatching { file.useLines { lines -> lines.any { LEGACY_PAGE in it } } }.getOrDefault(true)
        }
    }

    internal suspend fun loaded() {
        if (ready) return
        val text = synced.open()
        if (text == null && synced.exists) {
            synced.readable = false
            synced.setProblems(listOf("$FILE: cannot read the existing layout. Restart to retry."))
            ready = true
            return
        }
        val cache = layout.previousCache
        val upgrading = cache != null || hasLegacyPages(text)
        if (upgrading) {
            val archived = withContext(Dispatchers.IO) {
                runCatching { archiveLayout(File(context.noBackupFilesDir, "wr65-layout"), cache, text) }.isSuccess
            }
            if (!archived) {
                LauncherDiagnostics.event(Area.Pages, Signal.Invalid)
                synced.readable = false
                synced.setProblems(listOf("$FILE: cannot preserve the previous layout. Free storage and restart to retry."))
                ready = true
                return
            }
        }
        ready = true
        var retired = layout.retiredPageIds
        when {
            text == null -> synced.create()
            // Unedited since the launcher wrote it: the saved layout may be newer (a launcher before this file ran in between).
            layout.cacheComplete && hash(text) == prefs.getString(WRITTEN, null) && (!upgrading || cache != null) -> {
                table = runCatching { Toml.parse(text) }.getOrDefault(emptyMap())
                synced.setProblems(emptyList())
                synced.save()
            }
            else -> retired = read(text, atStart = true) ?: retired
        }
        if (upgrading) {
            val ids = layout.pageIds(Screen.MAIN)
            val pages = engine.itemsByPageOn(Screen.MAIN).keys + ids.keys
            runtime.style.update { style ->
                val page = migratedHome(style[Style.HOME_PAGE], pages, ids, retired)
                style.with(Style.HOME_PAGE, page.coerceIn(Style.HOME_PAGE.range))
            }
            layout.finishMigration()
        }
        synced.start { read(it, atStart = false) }
    }

    private fun read(
        text: String,
        atStart: Boolean,
    ): Set<String>? {
        if (text.isBlank()) {
            synced.readable = true
            synced.setProblems(emptyList())
            table = emptyMap()
            synced.save()
            return null
        }
        val parsed =
            try {
                Toml.parse(text)
            } catch (e: Toml.Error) {
                LauncherDiagnostics.event(Area.Pages, Signal.Invalid)
                synced.readable = false
                synced.setProblems(listOf("$FILE ${e.message}; nothing in it was applied, and moving things on home won't save it until it's fixed"))
                return null
            }
        synced.readable = true
        table = parsed
        // Says nothing about pages, as a file of only `version`: nothing to move, and apps left out mustn't all come off.
        if ("page" !in parsed) {
            synced.setProblems(listOf("$FILE: no [[page]]; home stays as it is"))
            return null
        }
        val decoded = HomeFile.decode(parsed, layout.columnsOf(Screen.MAIN), layout::columnsOf)
        val problems = ArrayList(decoded.problems)
        if (!decoded.canApply) {
            synced.readable = false
            synced.setProblems(problems)
            return null
        }
        if (decoded.legacy && !atStart) {
            synced.readable = false
            synced.setProblems(listOf("$FILE: restart the launcher to migrate a previous layout."))
            return null
        }
        val gone = apply(decoded, problems)
        if (gone == null) {
            synced.readable = false
            synced.setProblems(problems + "$FILE: none of the listed apps could be found; home stays as it is")
            return null
        }
        for (screen in Screen.entries) {
            if (screen == Screen.MAIN) continue
            val section = decoded.screens[screen]
            if (section != null) applyOn(screen, section, problems) else if (layout.has(screen)) layout.reset(screen)
        }
        if (atStart && gone) problems.removeAll { it.endsWith(MISSING) }
        synced.setProblems(problems)
        if (decoded.legacy || (atStart && gone) || decoded.screens.any { (screen, l) -> l.columns != layout.columnsOf(screen) }) synced.save()
        return decoded.retired
    }

    private fun snapshot(
        screen: Screen,
        drawer: Map<String, AndroidApp?>,
    ): HomeLayout {
        val pages = ArrayList<PageEntry>()
        val byPage = engine.itemsByPageOn(screen)
        val ids = layout.pageIds(screen)
        for (page in (byPage.keys + ids.keys).sorted()) {
            val items = byPage[page].orEmpty()
            for (item in items) if (item is WidgetItem && item.isFace) pages += FacePage(item.key)
            val tiles =
                items
                    .filterNot { it.isFace }
                    .sortedWith(compareBy({ layout.cell(it.key, screen)?.y ?: Int.MAX_VALUE }, { layout.cell(it.key, screen)?.x ?: Int.MAX_VALUE }))
                    .map { item ->
                        val cell = layout.cell(item.key, screen)
                        when (item) {
                            is WidgetItem -> WidgetTile(item.key, cell)
                            is Shortcut -> AppTile(fileKey(item.key, drawer), cell)
                            is Folder -> FolderTile(item.name, item.apps.map { fileKey(it.key, drawer) }, cell)
                        }
                    }
            if (tiles.isNotEmpty() || page in ids) pages += TilePage(tiles, ids[page])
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
        decoded: HomeFile.Decoded,
        problems: MutableList<String>,
    ): Boolean? {
        val file = decoded.layout
        val numbers = HomeFile.numbers(file.pages)
        val specs = engine.specs.filter(engine::onHome).associateBy { it.file.name }
        val cols = layout.columnsOf(Screen.MAIN)
        var gone = false
        val placed = HashSet<String>()
        val widgets = ArrayList<Pair<WidgetSpec, Int>>()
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
                            is AppTile -> {
                                key = app(tile.app, page, null, at)?.key ?: return@forEachIndexed
                                size = 1 to 1
                            }
                            is FolderTile -> {
                                val first = tile.apps.firstNotNullOfOrNull(::shortcutKey)
                                val folder = HomeFile.folderKey(first?.let { known[it] }?.folder, cells.keys)
                                val members = tile.apps.mapNotNull { app(it, page, folder, at) }
                                if (members.isEmpty()) return@forEachIndexed
                                folders += FolderEntry(folder, page, tile.name)
                                key = folder
                                size = 1 to 1
                            }
                        }
                        if (key in cells) return@forEachIndexed
                        cells[key] = cell(tile.cell, size, file.columns, cols, tile is WidgetTile, taken, at, problems)
                    }
                }
            }
        }

        if (!file.canReplaceShortcuts(known.size, apps.size)) return null
        applying = true
        try {
            for ((screen, section) in decoded.screens) layout.setPageIds(section.pageIds(), screen)
            for ((spec, page) in widgets) if (layout.page(spec.file.name, Screen.MAIN) != page) engine.moveToPage(WidgetItem(spec), page, Screen.MAIN)
            shortcuts.replace(apps, folders)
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

    private fun fileKey(
        key: String,
        drawer: Map<String, AndroidApp?>,
    ): String {
        if (!key.startsWith(APP)) return key
        val app = key.removePrefix(APP)
        if ('@' in app) return app
        val pkg = app.substringBefore('/')
        return if (drawer[pkg]?.key == app) pkg else app
    }

    private fun shortcutKey(name: String): String? {
        val n = name.trim()
        if (n.startsWith("eta:")) return n.takeIf { key -> shortcuts.items.any { it.key == key } }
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
            key == STORE_APP -> Shortcut(key, 1, runtime.storeLabel)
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
        private val PREFIXES = listOf(APP, LINUX, OWL, SHORTCUT, STORE_APP)
    }

    private fun hash(text: String) = sha256Hex(text.toByteArray())
}
