package dev.omalauncher.ui.home

import dev.omalauncher.Runtime
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.widgets.HomePanels
import dev.omalauncher.widgets.Screen

internal data class HomeBars<T>(
    val prompt: Boolean,
    val custom: HomePanels<T> = HomePanels(),
    val favorites: Boolean? = false,
    val recent: Boolean = false,
    val nativeNow: Boolean? = false,
) {
    val dock get() = custom.dock != null || favorites == true || recent
    val now get() = custom.now != null || nativeNow == true
}

internal fun Style.editablePageDesign(screen: Screen, page: Int?, face: Boolean) =
    if (screen == Screen.MAIN && page != null && page > 0 && !face) pageDesign(page) else null

internal fun <T> Style.homeBars(
    screen: Screen,
    page: Int?,
    face: Boolean,
    panels: HomePanels<T>,
    favorites: Boolean?,
    nativeNow: Boolean?,
    hasFavorites: Boolean? = favorites,
    draft: PageDesign? = null,
): HomeBars<T> {
    val design = editablePageDesign(screen, page, face)?.let { draft ?: it }
    val prompt = design?.prompt ?: this[Style.SHOW_HOME_PROMPT]
    val useOwl = this[Style.CUSTOM_BARS] && when (design?.panels) {
        "native" -> false
        "separate" -> !panels.combined
        "combined" -> panels.combined
        else -> true
    }
    val custom = if (useOwl) panels else HomePanels<T>()
    if (custom.combined) {
        return if (design?.dock == false || design?.now == false) HomeBars(prompt) else HomeBars(prompt, custom)
    }
    val dockAllowed = design?.dock != false
    val nowAllowed = design?.now != false
    val dock = custom.dock.takeIf { dockAllowed }
    val now = custom.now.takeIf { nowAllowed }
    val showFavorites = when {
        !dockAllowed || dock != null -> false
        design?.dock == true -> hasFavorites
        else -> favorites
    }
    val showNow = when {
        !nowAllowed || now != null -> false
        nativeNow == null -> null
        else -> design?.now ?: nativeNow
    }
    return HomeBars(
        prompt, HomePanels(now, dock), showFavorites,
        recent = dockAllowed && dock == null && showFavorites != true && this[Style.RECENT_APPS],
        nativeNow = showNow,
    )
}

internal fun Runtime.homeBarsOn(page: Int?, adjacent: Int?, draft: PageDesign? = null) = style.style.homeBars(
    widgets.layout.screen, page,
    face = page != null && page > 0 && widgets.layout.owner(widgets.itemsOn(page)) != null,
    panels = widgets.customBarsOn(page, adjacent, draft?.panels),
    favorites = dockRecord?.current?.active,
    nativeNow = nowOptions?.home,
    hasFavorites = dockRecord?.current?.items?.isNotEmpty(),
    draft = draft,
)

internal val Runtime.showHomePrompt get() = homeBars.prompt
internal val Runtime.hasHomeStrip get() = homeBars.dock
internal val Runtime.hasNowBar get() = homeBars.now
internal val Runtime.useNativeDock get() = homeBars.favorites == true
internal val Runtime.hasStripFocus get() = homeBars.custom.dock != null || useNativeDock || homeBars.recent && recentApps(this, 1).isNotEmpty()
