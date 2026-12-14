package dev.omalauncher.widgets

internal enum class PanelKind(val id: String) {
    DOCK("dock"),
    NOW("now"),
    COMBINED("combined"),
    ;

    fun file(page: Int? = null) = "oml-$id" + (page?.let { "-p$it" } ?: "") + ".owl"
}

private val homePanelName = Regex("""oml-(dock|now|combined)(?:-p([1-9][0-9]{0,9}))?\.owl""")
private val previewPanelName = Regex("""oml-preview-(dock|now|combined)-omltmp-[a-zA-Z0-9]{10}\.owl""")

internal fun isPanelPreview(name: String) = previewPanelName.matches(name)

internal fun homePanelKind(name: String): PanelKind? {
    if (!name.startsWith("oml-")) return null
    val match = homePanelName.matchEntire(name) ?: previewPanelName.matchEntire(name) ?: return null
    if (match.groupValues.getOrNull(2)?.let { it.isNotEmpty() && it.toIntOrNull() == null } == true) return null
    return PanelKind.entries.first { it.id == match.groupValues[1] }
}

internal data class HomePanels<T>(val now: T? = null, val dock: T? = null, val combined: Boolean = false)

internal fun <T : Any> homePanels(
    page: Int,
    face: Boolean,
    adjacent: Int? = null,
    get: (String) -> T?,
): HomePanels<T> {
    if (page <= 0 || face) return HomePanels()
    for (number in listOfNotNull(page, adjacent?.takeIf { it > 0 })) {
        get(PanelKind.COMBINED.file(number))?.let { return HomePanels(dock = it, combined = true) }
        val now = get(PanelKind.NOW.file(number))
        val dock = get(PanelKind.DOCK.file(number))
        if (now != null || dock != null) {
            return HomePanels(now ?: get(PanelKind.NOW.file()), dock ?: get(PanelKind.DOCK.file()))
        }
    }
    return globalHomePanels(get)
}

internal fun <T : Any> globalHomePanels(get: (String) -> T?): HomePanels<T> {
    get(PanelKind.COMBINED.file())?.let { return HomePanels(dock = it, combined = true) }
    return HomePanels(get(PanelKind.NOW.file()), get(PanelKind.DOCK.file()))
}
