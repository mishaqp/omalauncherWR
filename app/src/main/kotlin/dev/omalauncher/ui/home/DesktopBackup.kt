package dev.omalauncher.ui.home

import dev.omalauncher.storage.DesktopArchive
import dev.omalauncher.storage.DesktopSwap
import dev.omalauncher.system.CountingInputStream
import dev.omalauncher.theme.DesktopStyle
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.runtime.PickedImages
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.CREATE_NEW

internal class DesktopBackup private constructor(
    private val tree: File,
    private val paths: Set<String>,
    private val gestures: String,
    val pages: Int,
    val widgets: Int,
    val media: Int,
) {
    fun queue(swap: DesktopSwap) = swap.queue(tree, paths, gestures)

    companion object {
        private const val HOME = "home.json"
        private const val GESTURES = "gestures.json"
        private const val NOW = "oml-now/now.json"
        private val whole = setOf("widget-state", "widget-picked", "oml-now", "oml-studio", "oml-dock")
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
            val bytes = home.encode()
            require(HomeBackup.decode(bytes) == home)
            stage.resolve(HOME).writeBytes(bytes)
            stage.resolve(GESTURES).writeText(gestures)
            NowStore(stage.resolve("oml-now")).save(NowOptions(), now)
            DesktopStyle.export(files, stage, style)
            val names = mutableSetOf<String>()
            val pickedPhotos = mutableSetOf<String>()
            var count = 0
            var total = 0L
            for (root in listOf("widgets", "widget-state", "widget-picked")) {
                val dir = files.resolve(root).toPath()
                if (Files.notExists(dir, NOFOLLOW_LINKS)) continue
                require(Files.isDirectory(dir, NOFOLLOW_LINKS))
                Files.walk(dir, 15).use { paths ->
                    for (file in paths) {
                        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) continue
                        val path = file.toFile().relativeTo(files).invariantSeparatorsPath
                        if (widget(path)) names.add(path.substringAfter('/'))
                        else if (!asset(path) && !auxiliary(path, names)) continue
                        if (root == "widget-picked" && path !in pickedPhotos) continue
                        require(++count <= DesktopArchive.MAX_FILES)
                        val size = Files.size(file)
                        require(size in 0..minOf(DesktopArchive.MAX_FILE, DesktopArchive.MAX_TOTAL - total))
                        total += size
                        val target = stage.resolve(path)
                        target.parentFile?.mkdirs()
                        val stamp = Files.getLastModifiedTime(file, NOFOLLOW_LINKS)
                        Files.newInputStream(file, NOFOLLOW_LINKS).use { input ->
                            Files.newOutputStream(target.toPath(), CREATE_NEW).use { out ->
                                require(CountingInputStream(input) { require(it <= size) }.copyTo(out) == size)
                            }
                        }
                        if (Files.getLastModifiedTime(file, NOFOLLOW_LINKS) != stamp) throw HomeChanged()
                        if (root == "widget-state") {
                            val widgetName = target.name.removeSuffix(".json")
                            val values = savedValues(target)
                            for (ref in PickedImages.mentioned(values.fields.values)) {
                                pickedPhotos.add("widget-picked/" + widgetName + "/" + ref.removePrefix(PickedImages.PREFIX))
                            }
                        }
                    }
                }
            }
            inspect(stage, home)
        }

        private fun savedValues(file: File): Obj {
            val state = Json.parse(file.text(4 * 1024 * 1024)) as Obj
            return state.fields.getValue("values") as Obj
        }

        private fun inspect(stage: File, home: HomeBackup): Set<String> {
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
            val placed = mutableSetOf<Pair<String, Boolean>>()
            for (path in paths) {
                val file = stage.resolve(path)
                when {
                    path == HOME || path == GESTURES || path == NOW || DesktopStyle.accepts(path) || asset(path) -> Unit
                    widget(path) -> {
                        val src = file.text(8 * 1024 * 1024)
                        val kind = Compiler.compile(src).kind
                        if (kind == OwlKind.Widget || kind == OwlKind.Face) placed.add(file.name to (kind == OwlKind.Face))
                    }
                    auxiliary(path, names) -> if (path.startsWith("widget-state/")) {
                        savedValues(file)
                    }
                    else -> throw InvalidHomeBackup()
                }
            }
            require(placed == home.widgets)
            return paths
        }

        private fun File.text(limit: Int): String {
            require(length() in 1..limit)
            return readBytes().decodeToString(throwOnInvalidSequence = true)
        }

        suspend fun prepare(stage: File): DesktopBackup {
            val home = HomeBackup.decode(stage.resolve(HOME).text(MAX_HOME_BACKUP).encodeToByteArray())
            val paths = inspect(stage, home)
            DesktopStyle.validate(stage)
            val gestures = stage.resolve(GESTURES).text(32768)
            DesktopGestures.decode(gestures)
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
            return DesktopBackup(stage, install, gestures, home.main.pages.size, paths.count(::widget), media)
        }
    }
}
