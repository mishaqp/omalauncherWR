package dev.omalauncher.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import dev.omalauncher.Runtime
import dev.omalauncher.theme.IconOptions
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize

internal fun iconInset(width: Int, height: Int, requested: Int) = minOf(requested, minOf(width, height) / 8)

internal fun Density.homeIconInset(width: Int, height: Int, style: Style): Int {
    val padding = style[Style.HOME_ICON_PAD]
    val pixels = padding.dp.roundToPx()
    return if (padding <= Style.HOME_ICON_PAD.default) iconInset(width, height, pixels)
    else minOf(pixels, minOf(width, height) / 4)
}

internal fun Modifier.iconPadding(requested: Dp? = null) = layout { measurable, constraints ->
    val inset = if (requested == null) homeIconInset(constraints.maxWidth, constraints.maxHeight, LauncherStyle.style)
    else iconInset(constraints.maxWidth, constraints.maxHeight, requested.roundToPx())
    val content = measurable.measure(constraints.offset(-2 * inset, -2 * inset))
    layout(content.width + 2 * inset, content.height + 2 * inset) { content.place(inset, inset) }
}

internal data class IconLayout(val size: Dp, val label: Boolean)

internal fun IconOptions.fit(
    style: Style, width: Dp, height: Dp, labelSpace: Dp, base: Dp? = null, bare: Boolean = false,
): IconLayout {
    val requested = when (style[labels]) {
        "on" -> true
        "off" -> false
        else -> this === Style.HOME_ICONS && height > 64.dp
    }
    val show = requested && width >= 18.dp && height >= labelSpace + 14.dp
    val space = minOf(width, if (show) height - labelSpace else height).coerceAtLeast(0.dp)
    if (this === Style.HOME_ICONS && style[Style.HOME_ICON_DP] > 0) {
        return IconLayout(minOf(space, style[Style.HOME_ICON_DP].dp), show)
    }
    val natural = base ?: (space * if (bare) .95f else .85f)
    return IconLayout(minOf(space, natural * (style[scale] / 100f)), show)
}

internal fun Density.homeIconFit(style: Style, width: Dp, height: Dp, full: Boolean) =
    Style.HOME_ICONS.fit(style, width, height, 14.sp.toDp() + 4.dp, bare = full)

@Composable
internal fun BoxWithConstraintsScope.homeIconLayout(full: Boolean = LauncherStyle.bareAppIcons) =
    LocalDensity.current.homeIconFit(LauncherStyle.style, maxWidth, maxHeight, full)

internal fun Modifier.iconBacking(size: Dp, options: IconOptions): Modifier {
    val shape = LauncherStyle.style[options.shape]
    val circle = shape == "circle"
    if (!circle && shape != "rounded") return this
    return size(size).background(Palette.surface, if (circle) CircleShape else RoundedCornerShape(24))
        .padding(size * if (circle) .15f else .08f)
}

@Composable
internal fun PinContent(
    options: IconOptions, label: String, base: Dp, width: Dp, height: Dp, modifier: Modifier,
    icon: @Composable (Dp) -> Unit,
) {
    val layout = options.fit(LauncherStyle.style, width, height, with(LocalDensity.current) { 16.sp.toDp() } + 1.dp, base)
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
    ) {
        icon(layout.size)
        if (layout.label) {
            val wallpaper = options === Style.STUDIO_ICONS || LauncherStyle.bareAppIcons
            BasicText(
                label, Modifier.clearAndSetSemantics {},
                style = Mono.copy(
                    fontSize = TextSize.Small, textAlign = TextAlign.Center,
                    color = if (wallpaper) Color.White else Palette.foreground,
                    shadow = if (wallpaper) Shadow(Color.Black.copy(alpha = .8f), blurRadius = 5f) else null,
                ),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun StudioPinContent(runtime: Runtime, app: AppHit, pin: StudioPin, modifier: Modifier) {
    val side = STUDIO_SLOT.dp
    PinContent(Style.STUDIO_ICONS, app.label, pin.size.dp, side, side, modifier.size(side)) { size ->
        StudioAppIcon(runtime, app, size, pin.mono, options = Style.STUDIO_ICONS)
    }
}
