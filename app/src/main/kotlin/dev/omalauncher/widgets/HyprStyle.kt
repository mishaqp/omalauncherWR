package dev.omalauncher.widgets

enum class TitleMode { Full, Icon, Hidden }

enum class BarModule { Menu, Workspaces, Windows, Add, Settings }

enum class WorkspaceMode { Numbers, Dots, Current }

private fun Map<*, *>.number(key: String, range: IntRange, fallback: Int): Int {
    val n = (this[key] as? Number)?.toDouble() ?: return fallback
    return n.toInt().takeIf { it in range && it.toDouble() == n } ?: fallback
}

data class HyprBar(
    val height: Int = 44,
    val margin: Int = 0,
    val spacing: Int = 0,
    val opacity: Int = 94,
    val bottom: Boolean = false,
    val floating: Boolean = true,
    val workspaces: WorkspaceMode = WorkspaceMode.Numbers,
    val order: List<BarModule> = BarModule.entries,
    val hidden: Set<BarModule> = setOf(BarModule.Workspaces),
) {
    internal fun encode(): Map<String, Any> = linkedMapOf(
        "height" to height.toDouble(),
        "margin" to margin.toDouble(),
        "spacing" to spacing.toDouble(),
        "opacity" to opacity.toDouble(),
        "bottom" to bottom,
        "floating" to floating,
        "workspaces" to workspaces.name,
        "order" to order.map { it.name },
        "hidden" to order.filter { it in hidden }.map { it.name },
    )

    companion object {
        internal val heights = 32..64
        internal val margins = 0..24
        internal val spacings = 0..16

        internal fun decode(raw: Any?, opacity: Int): HyprBar {
            val defaults = HyprBar(opacity = opacity)
            val t = raw as? Map<*, *> ?: return defaults
            fun modules(key: String) = (t[key] as? List<*>)?.mapNotNull { name ->
                BarModule.entries.firstOrNull { it.name == name }
            }
            val order = (modules("order").orEmpty() + BarModule.entries).distinct()
            val hidden = modules("hidden")?.toSet()?.takeIf { it.isNotEmpty() || t["hidden"] == emptyList<Any>() }
            return HyprBar(
                height = t.number("height", heights, defaults.height),
                margin = t.number("margin", margins, defaults.margin),
                spacing = t.number("spacing", spacings, defaults.spacing),
                opacity = t.number("opacity", HyprStyle.opacities, defaults.opacity),
                bottom = t["bottom"] as? Boolean ?: defaults.bottom,
                floating = t["floating"] as? Boolean ?: defaults.floating,
                workspaces = WorkspaceMode.entries.firstOrNull { it.name == t["workspaces"] } ?: defaults.workspaces,
                order = order,
                hidden = hidden ?: defaults.hidden,
            )
        }
    }
}

data class HyprStyle(
    val border: Int = 2,
    val radius: Int = 10,
    val gap: Int = 8,
    val opacity: Int = 94,
    val accent: Int = 0xff5ce4c9.toInt(),
    val background: Int = 0xff12151b.toInt(),
    val inactive: Int = 0xff424a57.toInt(),
    val motion: HyprMotion = HyprMotion(),
    val outerGap: Int = gap,
    val padding: Int = 0,
    val inactiveBorder: Int = border,
    val inactiveOpacity: Int = opacity,
    val decorated: Boolean = true,
    val title: TitleMode = TitleMode.Full,
    val zoomButton: Boolean = true,
    val closeButton: Boolean = true,
    val bar: HyprBar = HyprBar(opacity = opacity),
) {
    internal fun encode(): Map<String, Any> = linkedMapOf(
        "border" to border.toDouble(),
        "radius" to radius.toDouble(),
        "gap" to gap.toDouble(),
        "opacity" to opacity.toDouble(),
        "accent" to hex(accent),
        "background" to hex(background),
        "inactive" to hex(inactive),
        "motion" to motion.encode(),
        "outer-gap" to outerGap.toDouble(),
        "padding" to padding.toDouble(),
        "inactive-border" to inactiveBorder.toDouble(),
        "inactive-opacity" to inactiveOpacity.toDouble(),
        "decorated" to decorated,
        "title" to title.name,
        "zoom-button" to zoomButton,
        "close-button" to closeButton,
        "bar" to bar.encode(),
    )

    companion object {
        internal val borders = 0..6
        internal val radii = 0..30
        internal val gaps = 0..24
        internal val opacities = 0..100
        internal val paddings = 0..16

        internal fun hex(argb: Int) = "#" + (argb and 0xffffff).toString(16).padStart(6, '0')

        fun decode(raw: Any?): HyprStyle {
            val defaults = HyprStyle()
            val table = raw as? Map<*, *> ?: return defaults
            fun color(key: String, fallback: Int): Int {
                val text = table[key] as? String ?: return fallback
                if (text.length != 7 || text.first() != '#' || text.drop(1).any { it.digitToIntOrNull(16) == null }) return fallback
                return text.drop(1).toInt(16) or 0xff000000.toInt()
            }
            val border = table.number("border", borders, defaults.border)
            val gap = table.number("gap", gaps, defaults.gap)
            val opacity = table.number("opacity", opacities, defaults.opacity)
            return HyprStyle(
                border = border,
                radius = table.number("radius", radii, defaults.radius),
                gap = gap,
                opacity = opacity,
                accent = color("accent", defaults.accent),
                background = color("background", defaults.background),
                inactive = color("inactive", defaults.inactive),
                motion = HyprMotion.decode(table["motion"]),
                outerGap = table.number("outer-gap", gaps, gap),
                padding = table.number("padding", paddings, defaults.padding),
                inactiveBorder = table.number("inactive-border", borders, border),
                inactiveOpacity = table.number("inactive-opacity", opacities, opacity),
                decorated = table["decorated"] as? Boolean ?: defaults.decorated,
                title = TitleMode.entries.firstOrNull { it.name == table["title"] } ?: defaults.title,
                zoomButton = table["zoom-button"] as? Boolean ?: defaults.zoomButton,
                closeButton = table["close-button"] as? Boolean ?: defaults.closeButton,
                bar = HyprBar.decode(table["bar"], opacity),
            )
        }
    }
}
