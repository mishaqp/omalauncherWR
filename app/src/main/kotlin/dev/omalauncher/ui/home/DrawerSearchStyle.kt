package dev.omalauncher.ui.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import dev.omalauncher.ui.ThemePalette
import dev.omalauncher.ui.contrast
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.runtime.WidgetInstance

internal data class DrawerSearchStyle(
    val backdrop: Color,
    val fill: Color,
    val foreground: Color,
    val hint: Color,
    val border: Color,
    val accent: Color,
)

private fun readable(color: Color, surface: Color, minimum: Float): Color =
    when {
        contrast(color.compositeOver(surface), surface) >= minimum -> color
        contrast(Color.White, surface) >= contrast(Color.Black, surface) -> Color.White
        else -> Color.Black
    }

private fun drawerTint(surface: Color, themeAccent: Color): Color {
    val low = minOf(surface.red, surface.green, surface.blue)
    val spread = maxOf(surface.red, surface.green, surface.blue) - low
    if (spread < 0.08f) return themeAccent
    val hue = Color((surface.red - low) / spread, (surface.green - low) / spread, (surface.blue - low) / spread)
    val ink = readable(Color.White, surface, 4.5f)
    return lerp(hue, ink, 0.45f)
}

internal fun drawerSearchStyle(instance: WidgetInstance?, theme: ThemePalette): DrawerSearchStyle {
    val hints = (instance?.program?.meta?.get("drawerSearch") as? Obj)?.fields.orEmpty()
    fun color(name: String) = hints[name]?.let { Builtins.argb(it, instance) }?.let(::Color)

    val backdrop = color("backdrop") ?: instance?.let { panel ->
        drawerSurfaceBackground(panel)?.let { Builtins.argb(panel.eval(it, panel.root, "background"), panel) }?.let(::Color)
    } ?: Color.Transparent
    val base = backdrop.compositeOver(theme.background)
    val tint = if (backdrop.alpha == 0f) theme.accent else drawerTint(base, theme.accent)
    val fill = color("fill") ?: if (backdrop.alpha == 0f) theme.surface else tint.copy(alpha = 0.11f).compositeOver(base)
    val surface = fill.compositeOver(base)
    val foreground = readable(color("foreground") ?: theme.foreground, surface, 4.5f)
    val hint = lerp(surface, foreground, 0.76f)
    return DrawerSearchStyle(
        backdrop, fill, foreground,
        if (contrast(hint, surface) >= 4.5f) hint else foreground,
        color("border") ?: if (backdrop.alpha == 0f) theme.border else lerp(surface, foreground, 0.26f),
        readable(color("accent") ?: tint, surface, 3f),
    )
}
