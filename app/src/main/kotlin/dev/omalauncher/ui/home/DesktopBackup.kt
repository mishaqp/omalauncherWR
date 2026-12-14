package dev.omalauncher.ui.home

import dev.omalauncher.Runtime
import dev.omalauncher.storage.DesktopArchive
import dev.omalauncher.storage.DesktopSwap
import dev.omalauncher.system.CountingInputStream
import dev.omalauncher.theme.DesktopStyle
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.theme.reorderPageStyles
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.isPanelPreview
import dev.omalauncher.widgets.launcherKind
import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.STORE_APP
import dev.omalauncher.widgets.runtime.PickedImages
import dev.omalauncher.widgets.shortcutTarget
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE_NEW

internal class MissingDesktopPhoto(val widget: String) : IOException()
internal class BrokenDesktopWidget(val widget: String, cause: CompileError) : IOException(cause)

internal fun Runtime.desktopStyle(home: HomeBackup): Style {
    val origins = widgets.itemsByPageOn(Screen.MAIN).toSortedMap().flatMap { (page, items) ->
        val faces = items.count { it.isFace }
        List(faces + if (faces < items.size) 1 else 0) { page }
    }
    return home.desktopStyle(style.style, origins)
}

internal fun HomeBackup.desktopStyle(style: Style, origins: List<Int>): Style {
    val canonical = HomeFile.numbers(main.pages)
    if (canonical.size != origins.size) throw HomeChanged()
    if (canonical == origins) return style
    return style.reorderPageStyles(origins.zip(canonical).toMap())
}

internal class DesktopReview(
    home: HomeBackup,
    gestures: Map<String, String>,
    private val owlApps: Set<String>,
    val linux: List<String>,
) {
    val androidWidgets = home.main.pages.filterIsInstance<TilePage>().sumOf { page -> page.tiles.count { it is AndroidWidgetTile } }
    val folders = home.main.pages.filterIsInstance<TilePage>().sumOf { page -> page.tiles.count { it is FolderTile } } +
        home.dock.items.count { it.folder }
    val dock = home.dock.items.size
    val pins = home.pinCount
    private val exact = buildSet {
        for (app in home.apps.map(::shortcutTarget)) {
            if (app != STORE_APP) add(app.first() + ":" + app.substringAfter(':'))
        }
        for (action in gestures.values) (GestureAction.read(action) as? GestureAction.App)?.let { add(it.id) }
    }
    private val targets = (exact + home.shortcuts).sorted()

    private fun packageProfile(id: String) = studioAndroidTarget(id)?.let { (component, profile) ->
        component.substringBefore('/') to profile
    }

    fun missing(android: Set<String>, shortcuts: Set<String>, linuxApps: Set<String>): List<String> {
        val packages by lazy { android.mapNotNullTo(HashSet(), ::packageProfile) }
        return targets.filter { key ->
            val id = key.substringAfter(':')
            when (key.substringBefore(':')) {
                "a" -> id !in android && (key in exact || packageProfile(id) !in packages)
                "s" -> id !in shortcuts
                "l" -> id !in linuxApps
                "o" -> id !in owlApps
                else -> true
            }
        }
    }
}

internal class DesktopBackup private constructor(
    private val tree: File,
    private val paths: Set<String>,
    private val gestures: String,
    val pages: Int,
    val widgets: Int,
    val media: Int,
    val review: DesktopReview,
) {
    fun queue(swap: DesktopSwap) = swap.queue(tree, paths, gestures)

    companion object {
        private const val HOME = "home.json"
        private const val GESTURES = "gestures.json"
        private const val NOW = "oml-now/now.json"
        private val whole = setOf("widget-state", "widget-picked", "oml-now", "oml-studio", "oml-dock", PageWallpapers.DIR)
        private val pictures = setOf("png", "jpg", "jpeg", "webp", "gif", "svg", "avif", "bmp", "heic", "heif")
        private val picked = Regex("[0-9a-f]{16}\\.(webp|gif)")

        private fun widget(path: String) = path.startsWith("widgets/") && path.count { it == '/' } == 1 &&
            path.endsWith(".owl") && !path.substringAfter('/').startsWith('.')

        private fun asset(path: String) = path.startsWith("widgets/") && "/." !in path &&
            path.substringAfterLast('.', "").lowercase() in pictures

        private fun auxiliary(path: String, names: Set<String>): Boolean {
            val p = path.split('/')
            return when (p.first()) {
                "widget-state" -> p.size == 2 && p[1].endsWith(".json") && p[1].removeSuffix(".json") in names
                "widget-picked" -> p.size == 3 && p[1] in names && picked.matches(p[2])
                else -> false
            }
        }

        suspend fun capture(
            files: File,
            stage: File,
            home: HomeBackup,
            style: Style,
            now: NowOptions,
            gestures: String,
        ) {
            val bytes = home.encode(style)
            require(HomeBackup.decode(bytes, style) == home)
            val budget = DesktopArchive.Budget()
            budget.add(bytes.size.toLong())
            budget.add(gestures.encodeToByteArray().size.toLong())
            stage.resolve(HOME).writeBytes(bytes)
            stage.resolve(GESTURES).writeText(gestures)
            NowStore(stage.resolve("oml-now")).save(NowOptions(), now)
            stage.resolve(NOW).takeIf { it.isFile }?.let { budget.add(it.length()) }
            DesktopStyle.export(files, stage, style, budget)
            for ((path, token) in PageWallpapers.referenced(style)) {
                val image = PageWallpapers.read(files, token)
                budget.add(image.size.toLong())
                val dir = stage.resolve(PageWallpapers.DIR)
                require(dir.mkdir() || Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS))
                Files.newOutputStream(stage.resolve(path).toPath(), CREATE_NEW, NOFOLLOW_LINKS).use { it.write(image) }
            }
            val names = mutableSetOf<String>()
            val pickedPhotos = mutableSetOf<String>()
            for (root in listOf("widgets", "widget-state", "widget-picked")) {
                val dir = files.resolve(root).toPath()
                if (Files.notExists(dir, NOFOLLOW_LINKS)) continue
                require(Files.isDirectory(dir, NOFOLLOW_LINKS))
                Files.walk(dir, 15).use { paths ->
                    for (file in paths) {
                        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) continue
                        val path = file.toFile().relativeTo(files).invariantSeparatorsPath
                        if (root == "widgets" && isPanelPreview(path.substringAfter('/'))) continue
                        if (widget(path)) names.add(path.substringAfter('/'))
                        else if (!asset(path) && !auxiliary(path, names)) continue
                        if (root == "widget-picked" && path !in pickedPhotos) continue
                        val size = Files.size(file)
                        budget.add(size)
                        val target = stage.resolve(path)
                        target.parentFile?.mkdirs()
                        val stamp = Files.getLastModifiedTime(file, NOFOLLOW_LINKS)
                        Files.newInputStream(file, NOFOLLOW_LINKS).use { input ->
                            Files.newOutputStream(target.toPath(), CREATE_NEW).use { out ->
                                require(CountingInputStream(input) { require(it <= size) }.copyTo(out) == size)
                            }
                        }
                        if (Files.getLastModifiedTime(file, NOFOLLOW_LINKS) != stamp) throw HomeChanged()
                        if (root == "widget-state") collectPhotos(target, pickedPhotos)
                    }
                }
            }
            inspect(stage, home, style, pickedPhotos)
        }

        private fun collectPhotos(file: File, photos: MutableSet<String>) {
            val state = Json.parse(file.text(4 * 1024 * 1024)) as Obj
            val values = state.fields.getValue("values") as Obj
            val widget = file.name.removeSuffix(".json")
            for (ref in PickedImages.mentioned(values.fields.values)) {
                val name = ref.removePrefix(PickedImages.PREFIX)
                if (picked.matches(name)) photos.add("widget-picked/$widget/$name")
                if (photos.size > DesktopArchive.MAX_FILES) throw DesktopArchive.LimitExceeded()
            }
        }

        private class Inspection(val paths: Set<String>, val apps: Set<String>, val linux: Set<String>)

        private fun inspect(stage: File, home: HomeBackup, style: Style, captured: Set<String>? = null): Inspection {
            val apps = mutableSetOf<String>()
            val linux = mutableSetOf<String>()
            val required = mutableSetOf<String>()
            val paths = Files.walk(stage.toPath()).use { stream ->
                buildSet {
                    for (file in stream) {
                        if (Files.isDirectory(file, NOFOLLOW_LINKS)) continue
                        require(Files.isRegularFile(file, NOFOLLOW_LINKS))
                        add(file.toFile().relativeTo(stage).invariantSeparatorsPath)
                    }
                }
            }
            val names = paths.filter(::widget).mapTo(mutableSetOf()) { it.substringAfter('/') }
            val wallpapers = PageWallpapers.referenced(style)
            require(paths.containsAll(wallpapers.keys))
            val placed = mutableSetOf<Pair<String, Boolean>>()
            for (path in paths) {
                val file = stage.resolve(path)
                when {
                    path in wallpapers -> PageWallpapers.read(stage, wallpapers.getValue(path))
                    path == HOME || path == GESTURES || path == NOW || DesktopStyle.accepts(path) || asset(path) -> Unit
                    widget(path) -> {
                        val src = file.text(8 * 1024 * 1024)
                        val (program, kind) = try {
                            val compiled = Compiler.compile(src)
                            compiled to compiled.launcherKind(file.name, src)
                        } catch (e: CompileError) {
                            throw BrokenDesktopWidget(file.name, e)
                        }
                        if (program.needsLinux) linux.add(file.name)
                        if (kind == OwlKind.App) apps.add(file.name)
                        if (kind == OwlKind.Widget || kind == OwlKind.Face) placed.add(file.name to (kind == OwlKind.Face))
                    }
                    auxiliary(path, names) -> if (captured == null && path.startsWith("widget-state/")) {
                        collectPhotos(file, required)
                    }
                    else -> throw InvalidHomeBackup()
                }
            }
            val photos = captured ?: required
            for (path in photos) {
                if (path !in paths || stage.resolve(path).length() == 0L) {
                    throw MissingDesktopPhoto(path.substringAfter('/').substringBefore('/'))
                }
            }
            require(paths.none { it.startsWith("widget-picked/") && it !in photos })
            require(placed == home.widgets)
            return Inspection(paths, apps, linux)
        }

        private fun File.text(limit: Int): String {
            require(length() in 1..limit)
            return readBytes().decodeToString(throwOnInvalidSequence = true)
        }

        suspend fun prepare(stage: File): DesktopBackup {
            val style = DesktopStyle.validate(stage)
            val home = HomeBackup.decode(stage.resolve(HOME).text(MAX_HOME_BACKUP).encodeToByteArray(), style)
            val inspected = inspect(stage, home, style)
            val paths = inspected.paths
            val gestures = stage.resolve(GESTURES).text(32768)
            val review = DesktopReview(home, DesktopGestures.decode(gestures), inspected.apps, inspected.linux.sorted())
            if (NOW in paths) Json.parse(stage.resolve(NOW).text(8192))
            NowStore(stage.resolve("oml-now")).load()
            DockStore(stage.resolve("oml-dock")).save(DockRecord(), home.dock)
            val studio = StudioStore(stage.resolve("oml-studio"))
            for ((target, layout) in home.studio) studio.save(target, StudioRecord(), layout)
            val layout = Toml.write(HomeFile.encode(emptyMap(), home.main, home.screens), HomeFile.HEADER)
            require(layout.toByteArray().size <= 1024 * 1024)
            require(HomeFile.decode(Toml.parse(layout), home.main.columns).problems.isEmpty())
            stage.resolve("home").mkdirs()
            stage.resolve("home/layout.toml").writeText(layout)
            val install = paths.filterTo(mutableSetOf()) { widget(it) || asset(it) || DesktopStyle.accepts(it) }
            install.add("home/layout.toml")
            for (name in whole) {
                stage.resolve(name).mkdirs()
                install.add(name)
            }
            require(stage.resolve(HOME).delete() && stage.resolve(GESTURES).delete())
            val media = paths.count { it.substringAfterLast('.').lowercase() in pictures }
            return DesktopBackup(stage, install, gestures, home.main.pages.size, paths.count(::widget), media, review)
        }
    }
}
