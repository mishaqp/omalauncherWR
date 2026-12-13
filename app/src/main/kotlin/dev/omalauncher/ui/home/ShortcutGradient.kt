package dev.omalauncher.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import dev.omalauncher.theme.ColorSpec
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ThemePalette
import dev.omalauncher.ui.hexColor

internal fun shortcutTint(spec: String, fallback: Color, palette: ThemePalette): Color =
    when {
        spec == ColorSpec.THEME -> fallback
        spec.startsWith("#") -> hexColor(spec) ?: fallback
        else -> palette.named[spec] ?: fallback
    }.copy(alpha = 1f)

internal fun shortcutShading() = ColorMatrix(
    floatArrayOf(
        .17f, .57f, .06f, 0f, 51f,
        .17f, .57f, .06f, 0f, 51f,
        .17f, .57f, .06f, 0f, 51f,
        0f, 0f, 0f, 1f, 0f,
    ),
)

@Composable
internal fun ShortcutImage(icon: ImageBitmap, mono: Boolean, styled: Boolean) {
    val style = LauncherStyle.style
    if (!styled || !style[Style.SHORTCUT_GRADIENT]) {
        Image(icon, null, Modifier.fillMaxSize(), colorFilter = if (mono) ColorFilter.tint(Palette.accent) else null)
        return
    }
    val top = shortcutTint(style[Style.GRADIENT_TOP], Palette.foreground, Palette.current)
    val bottom = shortcutTint(style[Style.GRADIENT_BOTTOM], Palette.accent, Palette.current)
    val filter = remember(mono) {
        if (mono) ColorFilter.tint(Color.White) else ColorFilter.colorMatrix(shortcutShading())
    }
    Image(
        icon, null,
        Modifier.fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val gradient = Brush.verticalGradient(listOf(top, bottom))
                onDrawWithContent {
                    drawContent()
                    drawRect(gradient, blendMode = BlendMode.Modulate)
                }
            },
        colorFilter = filter,
    )
}
