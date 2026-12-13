package dev.omalauncher.ui.home

internal class DockPreview<T : Any> {
    private val slots = ArrayList<T?>(4)
    val icons: List<T?> get() = slots
    var quick: T? = null
        private set
    var dot = false
        private set
    val complete get() = slots.size == 4 && dot && quick != null

    fun add(app: T?, paused: Boolean, hasDot: Boolean) {
        if (hasDot) dot = true
        if (quick == null && app != null && !paused) {
            quick = app
            if (slots.size == 4) slots.removeAt(3)
            slots.add(0, app)
        } else if (slots.size < 4) slots.add(app)
    }
}
