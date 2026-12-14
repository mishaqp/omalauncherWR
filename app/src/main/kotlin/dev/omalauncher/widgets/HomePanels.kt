package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.CompileError
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program

internal const val PANEL_WIDGET_HEADER = "// oml-panel-widget-v1\n"

internal fun isPanelWidget(name: String, text: String) = text.startsWith(PANEL_WIDGET_HEADER) && homePanelKind(name) != null

internal fun Program.panelWidgetError(): String? = when {
    kind != OwlKind.Widget -> "An OML widget bar requires a widget file"
    terminal -> "OML widget bars cannot host Terminal nodes"
    browser -> "OML widget bars cannot host Browser nodes"
    else -> null
}

internal fun Program.launcherKind(name: String, text: String): OwlKind {
    if (isPanelWidget(name, text)) {
        panelWidgetError()?.let { throw CompileError(it, 0) }
        return OwlKind.Strip
    }
    if (isPanelPreview(name) && kind != OwlKind.Strip) {
        throw CompileError("OML home bars require a strip file or a marked widget", 0)
    }
    return kind
}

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
    mode: String = "auto",
    get: (String) -> T?,
): HomePanels<T> {
    if (page <= 0 || face || mode == "native") return HomePanels()
    for (number in listOfNotNull(page, adjacent?.takeIf { it > 0 })) {
        if (mode != "separate") get(PanelKind.COMBINED.file(number))?.let { return HomePanels(dock = it, combined = true) }
        if (mode == "combined") continue
        val now = get(PanelKind.NOW.file(number))
        val dock = get(PanelKind.DOCK.file(number))
        if (now != null || dock != null) {
            return HomePanels(now ?: get(PanelKind.NOW.file()), dock ?: get(PanelKind.DOCK.file()))
        }
    }
    return globalHomePanels(mode, get)
}

internal fun <T : Any> globalHomePanels(mode: String = "auto", get: (String) -> T?): HomePanels<T> {
    if (mode == "native") return HomePanels()
    if (mode != "separate") get(PanelKind.COMBINED.file())?.let { return HomePanels(dock = it, combined = true) }
    if (mode == "combined") return HomePanels()
    return HomePanels(get(PanelKind.NOW.file()), get(PanelKind.DOCK.file()))
}
