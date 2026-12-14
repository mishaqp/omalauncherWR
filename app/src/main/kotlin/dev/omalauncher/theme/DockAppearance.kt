package dev.omalauncher.theme

import androidx.compose.runtime.Immutable

internal object DockSettings {
    val appearance = Table("dock.appearance", "Favorites dock. Example: { preset = \"neon\", gap = 8, after = [2], extra = 20 }.")
    val pages = Table("dock.pages", "Independent styles by page number. Example: { 2 = { preset = \"minimal\" } }.")

    class Table(key: String, doc: String) : Setting<Map<String, Any>>(key, emptyMap(), doc) {
        override fun decode(value: Any): Map<String, Any> {
            require(value is Map<*, *>) { "takes an inline table" }
            if (this === appearance) return DockAppearance.parse(value).table()
            require(value.size <= 128) { "supports at most 128 page styles" }
            return value.entries.associate { (page, settings) ->
                val id = (page as? String)?.toIntOrNull()
                require(id != null && id > 0 && id.toString() == page) { "requires positive page numbers" }
                id.toString() to appearance.decode(requireNotNull(settings))
            }
        }
    }
}

@Immutable
internal data class DockAppearance(
    val preset: String = "classic",
    val gap: Int = -1,
    val align: String = "center",
    val after: Set<Int> = emptySet(),
    val extra: Int = 24,
    val opacity: Int = 85,
    val radius: Int = 40,
    val glow: Int = 0,
    val center: Boolean = false,
    val animate: Boolean = false,
    val dots: Boolean = true,
    val scales: List<Int> = List(8) { 100 },
    val tint: String = ColorSpec.THEME,
    val background: String = ColorSpec.THEME,
    val border: Int = 0,
) {
    private fun values(): Map<String, Any> = linkedMapOf(
        "preset" to preset, "gap" to gap, "align" to align, "after" to after.sorted(), "extra" to extra,
        "opacity" to opacity, "radius" to radius, "glow" to glow, "center" to center, "animate" to animate,
        "dots" to dots, "scales" to scales, "tint" to tint, "background" to background, "border" to border,
    )

    fun table(): Map<String, Any> {
        val standard = preset(preset).values()
        return values().filter { (key, value) -> if (key == "preset") value != "classic" else value != standard[key] }
    }

    fun export() = Toml.write(linkedMapOf("version" to 1, "dock.appearance" to table()))

    companion object {
        val presets = listOf("classic", "glass", "neon", "minimal", "custom")
        val alignments = listOf("start", "center", "end", "spread")
        const val FILE_LIMIT = 4096

        fun preset(name: String): DockAppearance = when (name) {
            "classic" -> DockAppearance()
            "glass" -> DockAppearance(name, gap = 6, opacity = 52, border = 1, tint = "#d1e5ff", background = "#1a2030")
            "neon" -> DockAppearance(name, gap = 8, border = 2, opacity = 95, glow = 78, center = true, animate = true,
                tint = "#648aff", background = "#1b1b20")
            "minimal" -> DockAppearance(name, gap = 4, opacity = 0)
            "custom" -> DockAppearance(name, gap = 6, border = 1)
            else -> throw IllegalArgumentException("unknown dock preset")
        }

        fun from(style: Style, page: Int? = null): DockAppearance {
            val override = page?.let { style[DockSettings.pages][it.toString()] as? Map<*, *> }
            return parse(override ?: style[DockSettings.appearance])
        }

        fun importPreset(text: String): DockAppearance? = try {
            require(text.length <= FILE_LIMIT && text.count { it == '[' || it == '{' } <= 12)
            val data = Toml.parse(text)
            require(data.keys == setOf("version", "dock.appearance") && data["version"] == 1.0)
            parse(data["dock.appearance"] as? Map<*, *> ?: throw IllegalArgumentException())
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: Toml.Error) {
            null
        }

        internal fun parse(table: Map<*, *>): DockAppearance {
            fun number(value: Any?, range: IntRange): Int {
                val n = (value as? Number)?.toDouble()
                require(n != null && n.toInt().toDouble() == n && n.toInt() in range) { "expected a whole number in $range" }
                return n.toInt()
            }
            fun text(key: String) = table[key] as? String ?: throw IllegalArgumentException("expected text in $key")
            fun flag(key: String) = table[key] as? Boolean ?: throw IllegalArgumentException("expected a boolean in $key")
            fun color(key: String) = text(key).lowercase().also { require(ColorSpec.isValid(it, false)) { "invalid $key" } }
            fun numbers(key: String, range: IntRange) = (table[key] as? List<*>)?.map { number(it, range) }
                ?: throw IllegalArgumentException("expected a list in $key")
            var dock = if ("preset" in table) preset(text("preset")) else DockAppearance()
            for ((rawKey, value) in table) dock = when (val key = rawKey as? String ?: throw IllegalArgumentException("invalid key")) {
                "preset" -> dock
                "align" -> dock.copy(align = text(key).also { require(it in alignments) { "unknown dock alignment" } })
                "gap" -> dock.copy(gap = number(value, -1..48))
                "extra" -> dock.copy(extra = number(value, 0..80))
                "opacity" -> dock.copy(opacity = number(value, 0..100))
                "radius" -> dock.copy(radius = number(value, 0..56))
                "glow" -> dock.copy(glow = number(value, 0..100))
                "border" -> dock.copy(border = number(value, 0..6))
                "center" -> dock.copy(center = flag(key))
                "animate" -> dock.copy(animate = flag(key))
                "dots" -> dock.copy(dots = flag(key))
                "tint" -> dock.copy(tint = color(key))
                "background" -> dock.copy(background = color(key))
                "after" -> {
                    val gaps = numbers(key, 1..7)
                    require(gaps.distinct().size == gaps.size) { "duplicate gap position" }
                    dock.copy(after = gaps.toSet())
                }
                "scales" -> {
                    val sizes = numbers(key, 60..150)
                    require(sizes.size in 1..8) { "expected up to eight sizes" }
                    dock.copy(scales = List(8) { sizes.getOrElse(it) { 100 } })
                }
                else -> throw IllegalArgumentException("unknown dock property $key")
            }
            return dock
        }
    }
}

internal fun Style.hasDockOverride(page: Int) = page.toString() in this[DockSettings.pages]

internal fun Style.withDock(page: Int?, appearance: DockAppearance?): Style {
    if (page == null) return with(DockSettings.appearance, appearance?.table().orEmpty())
    require(page > 0)
    val pages = this[DockSettings.pages]
    val key = page.toString()
    return with(DockSettings.pages, if (appearance == null) pages - key else pages + (key to appearance.table()))
}
