package dev.omalauncher.widgets

enum class MotionCurve { Standard, Snappy, Soft, Spring }

enum class MotionProfile(
    internal val duration: Int = 250,
    internal val intensity: Int = 75,
    internal val curve: MotionCurve = MotionCurve.Standard,
) {
    Off,
    Fast(150, 55, MotionCurve.Snappy),
    Smooth,
    Spring(360, 80, MotionCurve.Spring),
    Custom,
}

enum class MotionEffect { Open, Close, Layout, Zoom, Resize, Focus, Drag, Workspace }

data class HyprMotion(
    val profile: MotionProfile = MotionProfile.Smooth,
    val duration: Int = profile.duration,
    val intensity: Int = profile.intensity,
    val curve: MotionCurve = profile.curve,
    val effects: Set<MotionEffect> = allEffects,
) {
    fun select(profile: MotionProfile): HyprMotion = when (profile) {
        MotionProfile.Off, MotionProfile.Custom -> copy(profile = profile)
        else -> HyprMotion(profile, effects = effects)
    }

    fun enabled(effect: MotionEffect) = profile != MotionProfile.Off && intensity > 0 && effect in effects

    fun amount(effect: MotionEffect) = if (enabled(effect)) intensity.coerceIn(intensities) / 100f else 0f

    internal fun encode(): Map<String, Any> = linkedMapOf(
        "profile" to profile.name,
        "duration" to duration.toDouble(),
        "intensity" to intensity.toDouble(),
        "curve" to curve.name,
        "effects" to MotionEffect.entries.filter { it in effects }.map { it.name },
    )

    companion object {
        internal val durations = 80..600
        internal val intensities = 0..100
        private val allEffects = MotionEffect.entries.toSet()

        fun decode(raw: Any?): HyprMotion {
            val table = raw as? Map<*, *> ?: return HyprMotion()
            val profile = MotionProfile.entries.firstOrNull { it.name == table["profile"] } ?: MotionProfile.Smooth
            fun number(key: String, range: IntRange, fallback: Int): Int {
                val n = (table[key] as? Number)?.toDouble() ?: return fallback
                return n.toInt().takeIf { it in range && it.toDouble() == n } ?: fallback
            }
            val effects = (table["effects"] as? List<*>)?.let { names ->
                MotionEffect.entries.filterTo(linkedSetOf()) { it.name in names }.takeIf { names.isEmpty() || it.isNotEmpty() }
            }
            return HyprMotion(
                profile = profile,
                duration = number("duration", durations, profile.duration),
                intensity = number("intensity", intensities, profile.intensity),
                curve = MotionCurve.entries.firstOrNull { it.name == table["curve"] } ?: profile.curve,
                effects = effects ?: allEffects,
            )
        }
    }
}
