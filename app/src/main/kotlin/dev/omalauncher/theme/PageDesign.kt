package dev.omalauncher.theme

import androidx.compose.runtime.Immutable
import dev.omalauncher.widgets.Screen

@Immutable
internal data class PageDesign(
    val name: String = "",
    val wallpaper: String = "",
    val columns: Int? = null,
    val rows: Int? = null,
    val prompt: Boolean? = null,
    val dock: Boolean? = null,
    val now: Boolean? = null,
    val panels: String = "auto",
) {
    fun table(): Map<String, Any> = buildMap {
        if (name.isNotBlank()) put("name", name)
        if (wallpaper.isNotEmpty()) put("wallpaper", wallpaper)
        columns?.let { put("columns", it) }
        rows?.let { put("rows", it) }
        prompt?.let { put("prompt", it) }
        dock?.let { put("dock", it) }
        now?.let { put("now", it) }
        if (panels != "auto") put("panels", panels)
    }

    companion object {
        private val token = Regex("[a-f0-9]{64}")
        val panelModes = listOf("auto", "native", "separate", "combined")
        private val fields = setOf("name", "wallpaper", "columns", "rows", "prompt", "dock", "now", "panels")
        fun validName(name: String) = name.length <= 64 && name.none { it.isISOControl() }
        fun parse(value: Any?): PageDesign {
            if (value == null) return PageDesign()
            require(value is Map<*, *> && value.keys.all { it in fields }) { "expected a page style table" }
            fun text(key: String) = value[key]?.let { require(it is String && it.isNotBlank()); it } ?: ""
            fun flag(key: String) = value[key]?.let { require(it is Boolean); it }
            fun count(key: String, setting: Setting.Count) = value[key]?.let {
                if (it is Int) setting.decode(it.toDouble()) else setting.decode(it)
            }
            val name = text("name")
            val image = text("wallpaper")
            require(validName(name)) { "use a page name up to 64 characters" }
            require(image.isEmpty() || token.matches(image)) { "choose a page wallpaper in the editor" }
            val columns = count("columns", Style.COLUMNS)
            val rows = count("rows", Style.ROWS)
            require((rows == null) == (columns == null)) { "set columns and rows together" }
            val panels = if ("panels" in value) text("panels") else "auto"
            require(panels in panelModes) { "set panels to auto, native, separate or combined" }
            return PageDesign(name, image, columns, rows, flag("prompt"), flag("dock"), flag("now"), panels)
        }
    }
}

internal object PageDesigns : Setting<Map<String, Any>>(
    "home.page-styles", emptyMap(), "Grid pages by number. Use auto, native, separate or combined for panels. " +
        "For example, { 1 = { name = \"Today\", columns = 4, rows = 6, prompt = false, panels = \"native\" } }.",
) {
    override fun decode(value: Any): Map<String, Any> {
        require(value is Map<*, *> && value.size <= 128) { "expected at most 128 grid pages" }
        return value.entries.associate { (key, table) ->
            val number = (key as? String)?.toIntOrNull()
            require(number != null && number > 0 && number.toString() == key) { "expected a positive page number" }
            number.toString() to PageDesign.parse(table).table()
        }
    }
}

internal fun Style.pageDesign(page: Int, screen: Screen = Screen.MAIN): PageDesign =
    if (screen != Screen.MAIN || page < 1) PageDesign() else PageDesign.parse(this[Style.PAGE_DESIGNS][page.toString()])

internal fun Style.withPageDesign(page: Int, design: PageDesign): Style {
    require(page > 0)
    val map = this[Style.PAGE_DESIGNS]
    val key = page.toString()
    val next = if (design == PageDesign()) map - key else map + (key to design.table())
    return with(Style.PAGE_DESIGNS, PageDesigns.decode(next))
}

internal fun Style.copyPageStyle(page: Int, copy: Int): Style {
    val result = withPageDesign(copy, pageDesign(page))
    val next = result.withDock(copy, if (hasDockOverride(page)) DockAppearance.from(this, page) else null)
    require(next[DockSettings.pages].size <= 128)
    return next
}

internal fun Style.reorderPageStyles(numbers: Map<Int, Int>, removed: Int? = null): Style {
    fun remap(values: Map<String, Any>) = buildMap {
        for ((key, value) in values) {
            val page = key.toInt()
            if (page != removed && page !in numbers && page !in numbers.values) put(key, value)
        }
        for ((from, to) in numbers) {
            if (from != removed && to > 0) values[from.toString()]?.let { put(to.toString(), it) }
        }
    }
    val start = this[Style.HOME_PAGE]
    val target = if (start == removed) 1 else numbers[start] ?: start
    return with(Style.PAGE_DESIGNS, remap(this[Style.PAGE_DESIGNS]))
        .with(DockSettings.pages, remap(this[DockSettings.pages]))
        .with(Style.HOME_PAGE, target.takeIf { it in Style.HOME_PAGE.range } ?: 1)
}
