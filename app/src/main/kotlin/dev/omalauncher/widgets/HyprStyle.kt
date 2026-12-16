package dev.omalauncher.widgets

data class HyprStyle(
    val border: Int = 2,
    val radius: Int = 10,
    val gap: Int = 8,
    val opacity: Int = 94,
    val accent: Int = 0xff5ce4c9.toInt(),
    val background: Int = 0xff12151b.toInt(),
    val inactive: Int = 0xff424a57.toInt(),
    val motion: HyprMotion = HyprMotion(),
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
    )

    companion object {
        internal val borders = 0..4
        internal val radii = 0..30
        internal val gaps = 4..24
        internal val opacities = 50..100

        internal fun hex(argb: Int) = "#" + (argb and 0xffffff).toString(16).padStart(6, '0')

        fun decode(raw: Any?): HyprStyle {
            val defaults = HyprStyle()
            val table = raw as? Map<*, *> ?: return defaults
            fun number(key: String, range: IntRange, fallback: Int): Int {
                val n = (table[key] as? Number)?.toDouble() ?: return fallback
                return n.toInt().takeIf { it in range && it.toDouble() == n } ?: fallback
            }
            fun color(key: String, fallback: Int): Int {
                val text = table[key] as? String ?: return fallback
                if (text.length != 7 || text.first() != '#' || text.drop(1).any { it.digitToIntOrNull(16) == null }) return fallback
                return text.drop(1).toInt(16) or 0xff000000.toInt()
            }
            return HyprStyle(
                border = number("border", borders, defaults.border),
                radius = number("radius", radii, defaults.radius),
                gap = number("gap", gaps, defaults.gap),
                opacity = number("opacity", opacities, defaults.opacity),
                accent = color("accent", defaults.accent),
                background = color("background", defaults.background),
                inactive = color("inactive", defaults.inactive),
                motion = HyprMotion.decode(table["motion"]),
            )
        }
    }
}
