package dev.omalauncher.widgets.render

internal class WidgetFrameClock(
    private var due: Long,
) {
    fun advance(
        now: Long,
        tick: Long,
    ): Boolean {
        val lead = due - now
        val tolerance = tick / 4
        if (lead > tolerance && lead - tolerance <= tick) return false
        due = if (lead > tolerance || lead < -tick) now + tick else due + tick
        return true
    }
}
