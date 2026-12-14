package dev.omalauncher.ui.home

import dev.omalauncher.theme.Style
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.AndroidWidgetTile
import dev.omalauncher.widgets.AppTile
import dev.omalauncher.widgets.Cell
import dev.omalauncher.widgets.FacePage
import dev.omalauncher.widgets.FolderTile
import dev.omalauncher.widgets.HomeFile
import dev.omalauncher.widgets.HomeLayout
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.TilePage
import dev.omalauncher.widgets.WidgetTile
import dev.omalauncher.widgets.lang.STORE_APP
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.shortcutTarget
import dev.omalauncher.widgets.validWidgetSlot
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

internal const val MAX_HOME_BACKUP = 2 * 1024 * 1024
internal class InvalidHomeBackup : IOException()
internal class HomeMismatch : IOException()
internal class HomeChanged : IOException()
internal class HomeRecovery : IOException()

internal data class HomeBackup(
    val screens: Map<Screen, HomeLayout>,
    val dock: DockLayout,
    val studio: Map<StudioTarget, StudioLayout>,
) {
    val main get() = screens.getValue(Screen.MAIN)
    val pinCount get() = studio.values.sumOf { it.pins.size }
    val widgets get() = inventory.widgets.entries.mapTo(mutableSetOf()) { it.key to it.value }
    val apps: Set<String> get() = inventory.apps
    val targets get() = inventory.widgets.filterValues { it }.keys.flatMap { file ->
        Screen.entries.map { StudioTarget(it, file) }
    }
    val shortcuts get() = buildSet {
        dock.items.forEach { addAll(it.keys) }
        for (layout in studio.values) for (pin in layout.pins) add(pin.key)
    }

    private val inventory by lazy { Inventory(main) }

    fun fits(style: Style): Boolean {
        val numbers = HomeFile.numbers(main.pages)
        return main.pages.withIndex().all { (i, page) ->
            if (page !is TilePage) return@all true
            val columns = style.pageDesign(numbers[i]).columns ?: main.columns
            page.tiles.all { tile ->
                val cell = tile.cell
                cell == null || cell.x in 0 until columns && cell.w in 1..columns - cell.x
            }
        }
    }

    private fun validate(style: Style?) {
        require(Screen.MAIN in screens)
        if (style != null) require(fits(style))
        for ((screen, layout) in screens) {
            val check = if (screen == Screen.MAIN) inventory else Inventory(layout, layout.columns)
            require(check.androidWidgets == inventory.androidWidgets)
            require(check.widgets == inventory.widgets && check.apps == inventory.apps && check.folders == inventory.folders)
        }
        require(studio.size <= 384)
        for ((target, layout) in studio) {
            require(inventory.widgets[target.file] == true)
            require(layout.pins.all { it.key.substringAfter(':', "").isNotBlank() && it.key.none(Char::isISOControl) })
        }
    }

    fun encode(style: Style = Style()): ByteArray {
        validate(style)
        val faces = JSONArray()
        for ((target, layout) in studio) {
            faces.put(JSONObject().put("screen", target.screen.key).put("file", target.file)
                .put("layout", StudioStore.encode(layout)))
        }
        val home = JSONObject(HomeFile.encode(emptyMap(), main, screens))
        val content = JSONObject().put("home", home).put("studio", faces).put("dock", DockStore.encode(dock)).toString()
        val data = JSONObject().put("omlHome", content).put("sha256", sha256Hex(content.encodeToByteArray()))
        return Versioned.write(VERSION, data).encodeToByteArray(throwOnInvalidSequence = true).also {
            require(it.size <= MAX_HOME_BACKUP)
        }
    }

    companion object {
        private const val VERSION = 1

        fun decode(bytes: ByteArray, style: Style = Style()) = read(bytes, style)

        fun retainedSlots(bytes: ByteArray) = read(bytes, null).inventory.androidWidgets.keys

        private fun read(bytes: ByteArray, style: Style?): HomeBackup = try {
            require(bytes.size in 1..MAX_HOME_BACKUP)
            val text = bytes.decodeToString(throwOnInvalidSequence = true)
            require(document(text).opt("v") == VERSION)
            val data = Versioned.read(text, VERSION) as JSONObject
            val content = data.get("omlHome") as String
            require(sha256Hex(content.encodeToByteArray()) == data.get("sha256"))
            val body = document(content)
            val home = body.getJSONObject("home").fields()
            require(home["version"] == HomeFile.VERSION.toDouble() && "page" in home)
            val decoded = HomeFile.decode(home, 6)
            require(decoded.problems.isEmpty() && home == HomeFile.encode(emptyMap(), decoded.layout, decoded.screens))
            val faces = body.getJSONArray("studio")
            require(faces.length() <= 384)
            val studio = mutableMapOf<StudioTarget, StudioLayout>()
            for (i in 0 until faces.length()) {
                val face = faces.getJSONObject(i)
                val screen = Screen.entries.single { it.key == face.get("screen") }
                val target = StudioTarget(screen, face.get("file") as String)
                require(studio.put(target, StudioStore.decode(face.getJSONObject("layout"))) == null)
            }
            HomeBackup(decoded.screens.mapValues { it.value.fixedCells() }, DockStore.decode(body.getJSONObject("dock")), studio).also { it.validate(style) }
        } catch (_: Exception) {
            throw InvalidHomeBackup()
        }

        private fun HomeLayout.fixedCells() = copy(pages = pages.map { page ->
            if (page !is TilePage) page else TilePage(page.tiles.map { tile ->
                when (tile) {
                    is AppTile -> tile.copy(cell = tile.cell?.copy(w = 1, h = 1))
                    is FolderTile -> tile.copy(cell = tile.cell?.copy(w = 1, h = 1))
                    is WidgetTile, is AndroidWidgetTile -> tile
                }
            })
        })

        private fun document(text: String): JSONObject {
            var depth = 0
            var quoted = false
            var escape = false
            for (c in text) {
                if (escape) escape = false
                else if (c == '"') quoted = !quoted
                else if (quoted) escape = c == '\\'
                else when (c) {
                    '[', '{' -> require(++depth <= 12)
                    ']', '}' -> require(--depth >= 0)
                    '/', '#', '\'', '\u0000' -> throw InvalidHomeBackup()
                }
            }
            require(depth == 0 && !quoted)
            val reader = JSONTokener(text)
            return (reader.nextValue() as JSONObject).also { require(reader.nextClean() == '\u0000') }
        }

        private fun JSONObject.fields(): Map<String, Any> = keys().asSequence().associateWith { key ->
            when (val value = get(key)) {
                is JSONArray -> {
                    require(value.length() <= 2048)
                    List(value.length()) { i ->
                        when (val item = value.get(i)) {
                            is String -> item
                            is JSONObject -> item.fields()
                            else -> throw InvalidHomeBackup()
                        }
                    }
                }
                is Number -> value.toDouble()
                is String -> value
                else -> throw InvalidHomeBackup()
            }
        }
    }
}

private class Inventory(layout: HomeLayout, columns: Int = 20) {
    val widgets = mutableMapOf<String, Boolean>()
    val androidWidgets = mutableMapOf<String, Pair<String, Long>>()
    val apps = mutableSetOf<String>()
    val folders = mutableSetOf<Pair<String?, List<String>>>()

    init {
        require(layout.columns in 1..20 && layout.pages.size <= 128)
        for (page in layout.pages) when (page) {
            is FacePage -> widget(page.file, true)
            is TilePage -> {
                require(page.tiles.size in 1..512)
                val used = mutableListOf<Cell>()
                for (tile in page.tiles) {
                    when (tile) {
                        is WidgetTile -> widget(tile.file, false)
                        is AndroidWidgetTile -> {
                            require(validWidgetSlot(tile.key, tile.provider, tile.profile))
                            require(androidWidgets.put(tile.key, tile.provider to tile.profile) == null)
                        }
                        is AppTile -> app(tile.app)
                        is FolderTile -> {
                            require(tile.apps.size in 2..512 && tile.name.orEmpty().length <= 1024)
                            tile.apps.forEach(::app)
                            folders += tile.name to tile.apps
                        }
                    }
                    val cell = tile.cell ?: continue
                    val c = if (tile is WidgetTile || tile is AndroidWidgetTile) cell else cell.copy(w = 1, h = 1)
                    require(c.x in 0 until columns && c.w in 1..columns - c.x)
                    require(c.y in 0..4095 && c.h in 1..4096 - c.y && used.none { it.overlaps(c) })
                    used += c
                }
            }
        }
        require(androidWidgets.keys.none { it in widgets })
    }

    private fun widget(file: String, face: Boolean) {
        require(file.length in 1..255 && file.isNotBlank() && file !in setOf(".", "..") && '/' !in file && file.none(Char::isISOControl))
        require(widgets.put(file, face) == null)
    }

    private fun app(key: String) {
        require(key.length in 3..2048 && key.none(Char::isISOControl) && key.trim() == key)
        val target = shortcutTarget(key)
        if (target != STORE_APP) {
            require(target.substringBefore(':') in setOf("app", "shortcut", "owl", "linux") && target.substringAfter(':', "").isNotBlank())
        }
        require(apps.add(key) && apps.size <= 2048)
    }
}
