package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.DockAppearance
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.Palette
import dev.omalauncher.widgets.render.frost

private fun DockAppearance.accent() = Palette.current.resolve(tint, if (preset == "neon") Color(0xff597bff) else Palette.accent)

@Composable
internal fun Modifier.dockDecoration(appearance: DockAppearance): Modifier {
    if (appearance.preset == "classic") return tileFrame(false)
    val glass = appearance.preset == "glass"
    val neon = appearance.preset == "neon"
    val accent = appearance.accent()
    val light = lerp(accent, Color.White, .42f)
    val shade = if (neon) lerp(accent, Color(0xff7c39ff), .58f) else lerp(accent, Color.Black, .23f)
    val fill = Palette.current.resolve(appearance.background, if (neon) Color(0xff19191e) else Palette.surface)
    val opacity = appearance.opacity / 100f
    val glow = appearance.glow / 100f
    val radius = appearance.radius.dp
    return frost(if (glass) Style.TILE_FROST_DP else 0.0) { radius.value }.drawWithCache {
        val corner = radius.toPx().coerceAtMost(size.minDimension / 2)
        val width = appearance.border.dp.toPx().coerceAtMost(size.minDimension / 2)
        val rim = Brush.linearGradient(listOf(light, accent, shade, accent))
        val top = if (glass || neon) lerp(fill, Color.White, if (glass) .14f else .05f) else fill
        val body = Brush.verticalGradient(listOf(top, fill))
        val glowStep = 1.5.dp.toPx()
        val glowStroke = Stroke(glowStep * 1.35f)
        val border = Stroke(width)
        onDrawWithContent {
            if (size.minDimension <= 0f) return@onDrawWithContent
            if (glow > 0f) for (i in 0..6) {
                val outset = (i + .5f) * glowStep
                val fade = (7 - i) / 7f
                drawRoundRect(
                    rim, Offset(-outset, -outset), Size(size.width + 2 * outset, size.height + 2 * outset),
                    CornerRadius(corner + outset), alpha = .5f * glow * fade * fade, style = glowStroke,
                )
            }
            if (opacity > 0f) drawRoundRect(body, cornerRadius = CornerRadius(corner), alpha = opacity)
            drawContent()
            if (width > 0f) drawRoundRect(
                rim, Offset(width / 2, width / 2), Size(size.width - width, size.height - width),
                CornerRadius((corner - width / 2).coerceAtLeast(0f)), style = border,
            )
        }
    }.clip(RoundedCornerShape(radius))
}

@Composable
internal fun Modifier.dockRing(appearance: DockAppearance): Modifier {
    val accent = appearance.accent()
    val light = lerp(accent, Color.White, .55f)
    val angle = if (appearance.animate && !reducedMotion() && LocalWindowInfo.current.isWindowFocused) {
        val phase = remember { Animatable(0f) }
        LaunchedEffect(phase) { phase.animateTo(360f, tween(1250)) }
        phase
    } else null
    return graphicsLayer().drawWithCache {
        val radius = size.minDimension / 2
        val ring = Brush.sweepGradient(listOf(accent, light, accent, lerp(accent, Color.Black, .25f), accent))
        val stroke = Stroke(radius * .052f)
        val orbit = Stroke(radius * .023f, cap = StrokeCap.Round)
        val origin = Offset(radius * .025f, radius * .025f)
        val diameter = Size(radius * 1.95f, radius * 1.95f)
        onDrawBehind {
            if (radius <= 0f) return@onDrawBehind
            drawCircle(accent.copy(alpha = .11f), radius * .91f)
            drawCircle(ring, radius * .89f, style = stroke)
            val rotation = angle?.value ?: 0f
            repeat(3) { i ->
                drawArc(light, rotation + i * 120f - 42f, 78f, false, origin, diameter, alpha = .8f, style = orbit)
            }
        }
    }
}
