package dev.omalauncher.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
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

internal data class DrawerEdges(val top: Color, val bottom: Color)

internal fun drawerEdges(pixels: IntArray, base: Color): DrawerEdges {
    val width = pixels.size / 2
    val top = drawerEdgeColor(pixels.copyOfRange(0, width), base)
    val bottom = pixels.copyOfRange(width, pixels.size)
    val margin = maxOf(1, width / 10)
    val left = drawerEdgeColor(bottom.copyOfRange(0, margin), base)
    val right = drawerEdgeColor(bottom.copyOfRange(width - margin, width), base)
    val matchingMargins = left == right && (left.alpha > 0f || bottom.count { it ushr 24 == 0 } * 3 >= width)
    return DrawerEdges(top, if (matchingMargins) left else drawerEdgeColor(bottom, base))
}

internal fun darkDrawerStatusIcons(edge: Color, base: Color, progress: Float, themeLight: Boolean): Boolean {
    if (edge.alpha == 0f || progress <= 0f) return themeLight
    val background = edge.copy(alpha = edge.alpha * progress.coerceAtMost(1f)).compositeOver(base)
    return background.luminance() > EQUAL_ICON_CONTRAST_LUMINANCE
}

@Composable
internal fun Modifier.observeDrawerEdges(base: Color, onEdges: (DrawerEdges) -> Unit): Modifier {
    val panel = rememberGraphicsLayer()
    val edge = rememberGraphicsLayer()
    val draws = remember { Channel<Unit>(Channel.CONFLATED) }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    LaunchedEffect(panel, edge, base, density, direction, onEdges) {
        val sample = IntSize(31, 2)
        val pixels = IntArray(sample.width * sample.height)
        for (frame in draws) {
            val width = panel.size.width
            val height = panel.size.height
            if (width <= 0 || height <= 0) continue
            edge.record(density, direction, sample) {
                val scaleX = sample.width.toFloat() / width
                clipRect(bottom = 1f) {
                    scale(scaleX, 1f, Offset.Zero) { drawLayer(panel) }
                }
                clipRect(top = 1f) {
                    translate(top = 2f - height) {
                        scale(scaleX, 1f, Offset.Zero) { drawLayer(panel) }
                    }
                }
            }
            try {
                edge.toImageBitmap().readPixels(pixels)
                onEdges(drawerEdges(pixels, base))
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
