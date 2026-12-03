package dev.omalauncher.ui.home

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.ThemePalette
import dev.omalauncher.ui.contrast
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Gradient
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.runtime.WidgetInstance

internal data class DrawerSearchStyle(
    val backdrop: Color,
    val fill: Color,
    val foreground: Color,
    val hint: Color,
    val border: Color,
    val accent: Color,
    val height: Dp,
    val radius: Dp?,
    val borderWidth: Dp,
    val sideMargin: Dp?,
    val leadingInset: Dp?,
    val textSize: TextUnit,
    val showIcon: Boolean,
    val placeholder: String?,
)

private fun readable(color: Color, surface: Color, minimum: Float): Color =
    when {
        contrast(color.compositeOver(surface), surface) >= minimum -> color
        contrast(Color.White, surface) >= contrast(Color.Black, surface) -> Color.White
        else -> Color.Black
    }

private fun drawerTint(surface: Color, themeAccent: Color): Color {
    val low = minOf(surface.red, surface.green, surface.blue)
    val high = maxOf(surface.red, surface.green, surface.blue)
    val spread = high - low
    if (spread < maxOf(2f / 255f, high * 0.10f)) return themeAccent
    val hue = Color((surface.red - low) / spread, (surface.green - low) / spread, (surface.blue - low) / spread)
    val ink = readable(Color.White, surface, 4.5f)
    return lerp(hue, ink, 0.45f)
}

private fun declaredDrawerBottom(panel: WidgetInstance): Color? {
    val ev = drawerSurfaceBackground(panel) ?: return null
    val value = panel.eval(ev, panel.root, "background")
    val stop = if (value is Gradient) {
        val c = value.coords
        when {
            value.radial || c[0] != c[2] -> return null
            c[3] > c[1] && c[3] <= 1f -> value.colors.last()
            c[1] > c[3] && c[1] <= 1f -> value.colors.first()
            else -> return null
        }
    } else value
    return Builtins.argb(stop, panel)?.let(::Color)
}

internal fun drawerSearchStyle(
    instance: WidgetInstance?,
    theme: ThemePalette,
    renderedBottom: Color? = null,
    skin: WidgetInstance? = null,
): DrawerSearchStyle {
    val drawer = (instance?.program?.meta?.get("drawerSearch") as? Obj)?.fields.orEmpty()
    val custom = (skin?.program?.meta?.get("drawerSearch") as? Obj)?.fields.orEmpty()
    fun color(name: String) = (custom[name]?.let { Builtins.argb(it, skin) } ?: drawer[name]?.let { Builtins.argb(it, instance) })?.let(::Color)
    fun number(name: String, min: Float, max: Float) = (custom[name] as? Num)?.v?.takeIf { it.isFinite() }?.toFloat()?.coerceIn(min, max)

    val backdrop = color("backdrop") ?: renderedBottom?.takeIf { it.alpha > 0f } ?: instance?.let(::declaredDrawerBottom) ?: Color.Transparent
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
        height = number("height", 48f, 88f)?.dp ?: PromptBarHeight,
        radius = number("radius", 0f, 44f)?.dp,
        borderWidth = number("borderWidth", 0f, 6f)?.dp ?: 1.dp,
        sideMargin = number("sideMargin", 0f, 48f)?.dp,
        leadingInset = number("leadingInset", 0f, 64f)?.dp,
        textSize = number("textSize", 12f, 28f)?.sp ?: TextSize.Item,
        showIcon = (custom["showIcon"] as? Bool)?.v ?: true,
        placeholder = (custom["placeholder"] as? Str)?.v?.trim()?.takeIf { it.isNotEmpty() },
    )
}
