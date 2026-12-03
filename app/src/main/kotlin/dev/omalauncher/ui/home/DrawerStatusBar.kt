package dev.omalauncher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntSize
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.Ev
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.runtime.WidgetInstance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

private const val EQUAL_ICON_CONTRAST_LUMINANCE = 0.17913f

private val surfaceContainers = setOf("Column", "Row", "Box", "Grid")
private val customShape = setOf("opacity", "visible", "offset", "size", "width", "radius", "rotation", "scale")

internal fun drawerSurfaceBackground(inst: WidgetInstance?): Ev? {
    val root = inst?.program?.screen?.singleOrNull() as? WNode.Element ?: return null
    if (root.kind !in surfaceContainers || root.animations.isNotEmpty() || root.props.keys.any { it in customShape }) return null
    return root.props["background"]
}

internal fun declaredDrawerEdge(inst: WidgetInstance?): Color =
    drawerSurfaceBackground(inst)?.const?.let { Builtins.argb(it, inst) }?.let(::Color) ?: Color.Transparent

internal fun drawerEdgeColor(pixels: IntArray, base: Color): Color {
    val colors = pixels.map(::Color).sortedBy { it.compositeOver(base).luminance() }
    return colors[colors.size / 2]
}

internal fun darkDrawerStatusIcons(edge: Color, base: Color, progress: Float, themeLight: Boolean): Boolean {
    if (edge.alpha == 0f || progress <= 0f) return themeLight
    val background = edge.copy(alpha = edge.alpha * progress.coerceAtMost(1f)).compositeOver(base)
    return background.luminance() > EQUAL_ICON_CONTRAST_LUMINANCE
}

@Composable
internal fun Modifier.observeDrawerEdge(base: Color, onEdge: (Color) -> Unit): Modifier {
    val panel = rememberGraphicsLayer()
    val edge = rememberGraphicsLayer()
    val draws = remember { Channel<Unit>(Channel.CONFLATED) }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    LaunchedEffect(panel, edge, base, density, direction, onEdge) {
        val sample = IntSize(31, 1)
        val pixels = IntArray(sample.width)
        for (frame in draws) {
            val width = panel.size.width
            if (width <= 0 || panel.size.height <= 0) continue
            edge.record(density, direction, sample) {
                scale(scaleX = sample.width.toFloat() / width, scaleY = 1f, pivot = Offset.Zero) { drawLayer(panel) }
            }
            try {
                edge.toImageBitmap().readPixels(pixels)
                onEdge(drawerEdgeColor(pixels, base))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
            }
            delay(1000)
        }
    }
    return drawWithContent {
        panel.record { this@drawWithContent.drawContent() }
        drawLayer(panel)
        draws.trySend(Unit)
    }
}
