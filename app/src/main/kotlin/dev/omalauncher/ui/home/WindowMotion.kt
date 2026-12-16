package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprMotion
import dev.omalauncher.widgets.HyprStyle
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.MotionCurve
import dev.omalauncher.widgets.MotionEffect
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun layoutEffect(before: HyprLayout, after: HyprLayout) = when {
    before.zoom != after.zoom -> MotionEffect.Zoom
    before.order != after.order -> MotionEffect.Drag
    before.primary != after.primary || before.secondary != after.secondary -> MotionEffect.Resize
    else -> MotionEffect.Layout
}

@Composable
internal fun rememberLayoutEffect(scene: HyprLayout): MotionEffect {
    val last = remember { arrayOf(scene) }
    val effect = remember(scene.zoom, scene.hidden, scene.order, scene.primary, scene.secondary, scene.style.gap) {
        layoutEffect(last[0], scene)
    }
    SideEffect { last[0] = scene }
    return effect
}

internal fun WindowBox.rect() = Rect(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat())

internal class WindowFrame {
    private var handoff by mutableStateOf<Rect?>(null)
    private var gesture = MotionEffect.Drag
    private var revision by mutableIntStateOf(0)
    private var previous: WindowBox? = null
    private var rendered: () -> Rect = { Rect.Zero }

    fun current() = rendered()

    fun release(bounds: Rect, effect: MotionEffect) {
        gesture = effect
        handoff = bounds
        revision++
    }

    @Composable
    fun retain(box: WindowBox?, motion: HyprMotion, effect: MotionEffect): WindowBox? {
        val showing = box != null
        val visible = remember { Animatable(if (showing) 1f else 0f) }
        val transition = if (effect == MotionEffect.Zoom) effect else if (showing) MotionEffect.Open else MotionEffect.Close
        val animate = motion.enabled(transition)
        val drawn by remember { derivedStateOf { visible.value > 0f || visible.isRunning } }
        LaunchedEffect(showing, animate) {
            val end = if (showing) 1f else 0f
            if (visible.value != end) {
                if (animate) visible.animateTo(end, motion.spec(transition, .002f)) else visible.snapTo(end)
            }
        }
        SideEffect {
            if (box != null || !drawn) previous = box
            opacity = if (animate) ({ visible.value.coerceIn(0f, 1f) }) else ({ if (showing) 1f else 0f })
        }
        return box ?: previous?.takeIf { animate && drawn }
    }

    private var opacity: () -> Float = { 1f }
    fun visibility() = opacity()

    @Composable
    fun bounds(target: WindowBox, motion: HyprMotion, effect: MotionEffect, manual: () -> Rect?): () -> Rect {
        val end = remember(target) { target.rect() }
        val anim = remember { Animatable(end, Rect.VectorConverter) }
        val transition = remember(end, revision) { if (handoff != null) gesture else effect }
        val animate = motion.enabled(transition)
        LaunchedEffect(end, revision, animate) {
            val start = handoff
            if (start != null) {
                anim.snapTo(start)
                handoff = null
            }
            if (!animate) anim.snapTo(end)
            else if (anim.value != end) anim.animateTo(end, motion.spec(transition, Rect(.5f, .5f, .5f, .5f)))
        }
        val live by rememberUpdatedState(manual)
        val bounds = remember(animate, end) {
            { live() ?: if (animate) handoff ?: anim.value else end }
        }
        SideEffect { rendered = bounds }
        return bounds
    }
}

@Composable
internal fun motionLevel(value: Boolean, motion: HyprMotion, effect: MotionEffect): State<Float> {
    val target = if (value) 1f else 0f
    if (!motion.enabled(effect)) return rememberUpdatedState(target)
    return animateFloatAsState(target, motion.spec(effect, .002f), label = effect.name)
}

@Composable
internal fun Modifier.windowRect(bounds: () -> Rect): Modifier {
    val current by rememberUpdatedState(bounds)
    val dimensions by remember {
        derivedStateOf {
            val r = current()
            IntSize(r.width.roundToInt().coerceAtLeast(1), r.height.roundToInt().coerceAtLeast(1))
        }
    }
    return offset { val r = current(); IntOffset(r.left.roundToInt(), r.top.roundToInt()) }
        .layout { measurable, constraints ->
            val size = dimensions
            val child = measurable.measure(Constraints.fixed(
                size.width.coerceAtMost(constraints.maxWidth), size.height.coerceAtMost(constraints.maxHeight),
            ))
            layout(child.width, child.height) { child.place(0, 0) }
        }
}

internal fun Modifier.windowFrame(style: HyprStyle, ink: WindowInk, focus: State<Float>): Modifier {
    if (style.border == 0) return this
    return drawWithCache {
        val stroke = style.border.dp.toPx()
        val radius = CornerRadius((style.radius.dp.toPx() - stroke / 2f).coerceAtLeast(0f))
        val active = Brush.linearGradient(listOf(ink.accent, lerp(ink.accent, Color(0xff7188ff), .54f)))
        val line = Stroke(stroke)
        onDrawWithContent {
            drawContent()
            val strength = focus.value.coerceIn(0f, 1f)
            if (size.minDimension > stroke) inset(stroke / 2f) {
                if (strength < 1f) drawRoundRect(ink.line, cornerRadius = radius, style = line)
                if (strength > 0f) drawRoundRect(active, cornerRadius = radius, style = line, alpha = strength)
            }
        }
    }
}

internal fun workspacePhase(offset: Float, curve: MotionCurve): Float {
    val t = abs(offset).coerceIn(0f, 1f)
    return when (curve) {
        MotionCurve.Standard -> t * (2f - t)
        MotionCurve.Snappy -> 1f - (1f - t) * (1f - t) * (1f - t)
        MotionCurve.Soft -> t * t * (3f - 2f * t)
        MotionCurve.Spring -> t * (2f - t) * (1.45f - .45f * t)
    }
}

internal fun Modifier.workspaceMotion(pager: PagerState, slot: Int, motion: HyprMotion): Modifier {
    val amount = motion.amount(MotionEffect.Workspace)
    if (amount == 0f) return this
    return graphicsLayer {
        val distance = pager.currentPage - slot + pager.currentPageOffsetFraction
        val phase = workspacePhase(distance, motion.curve) * amount
        scaleX = 1f - .06f * phase
        scaleY = scaleX
        alpha = 1f - .24f * phase
    }
}
