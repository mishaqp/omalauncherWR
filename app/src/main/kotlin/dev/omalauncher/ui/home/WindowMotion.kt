package dev.omalauncher.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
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
import dev.omalauncher.widgets.MotionCurve
import dev.omalauncher.widgets.MotionEffect
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun layoutEffect(before: HyprLayout, after: HyprLayout) = when {
    before.zoom != after.zoom -> MotionEffect.Zoom
    before.mode != after.mode || before.order.size != after.order.size -> MotionEffect.Layout
    before.docking != after.docking || before.order != after.order -> MotionEffect.Drag
    before.primary != after.primary || before.secondary != after.secondary || before.splits != after.splits -> MotionEffect.Resize
    else -> MotionEffect.Layout
}

@Composable
internal fun rememberLayoutEffect(scene: HyprLayout): MotionEffect {
    val last = remember { arrayOf(scene) }
    val effect = remember(scene) {
        layoutEffect(last[0], scene)
    }
    SideEffect { last[0] = scene }
    return effect
}

internal fun WindowBox.rect() = Rect(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat())

internal fun Rect.pixels(): WindowBox {
    val size = windowSize()
    return WindowBox(left.roundToInt(), top.roundToInt(), size.width, size.height)
}

internal class WindowFrame {
    private var handoff by mutableStateOf<Rect?>(null)
    private var settled: Rect? = null
    private var gesture = MotionEffect.Drag
    private var held = false
    private var revision by mutableIntStateOf(0)
    private var previous: WindowBox? = null
    private var rendered: (() -> Rect)? = null

    fun current() = rendered?.invoke() ?: Rect.Zero

    fun hold(): Rect {
        val visible = current()
        if (rendered == null) return visible
        val start = visible.pixels().rect()
        held = true
        handoff = start
        revision++
        return start
    }

    fun cancelHold() {
        if (held) release(checkNotNull(handoff), MotionEffect.Resize)
    }

    fun release(bounds: Rect, effect: MotionEffect) {
        if (rendered == null || handoff == null && settled == bounds) return
        held = false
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
        if (showing || previous != null) LaunchedEffect(showing, animate) {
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
        val generation = revision
        val transition = remember(end, generation) { if (handoff != null) gesture else effect }
        val animate = motion.enabled(transition)
        LaunchedEffect(end, generation, animate) {
            if (held || generation != revision) return@LaunchedEffect
            settled = null
            val start = handoff
            if (start != null) {
                if (animate) anim.snapTo(start)
                if (generation != revision) return@LaunchedEffect
                handoff = null
            }
            if (anim.value != end) {
                if (animate) anim.animateTo(end, motion.spec(transition, Rect(.5f, .5f, .5f, .5f))) else anim.snapTo(end)
            }
            if (generation == revision) settled = end
        }
        val live by rememberUpdatedState(manual)
        val bounds = remember(animate, end) {
            { live() ?: handoff ?: if (animate) anim.value else end }
        }
        DisposableEffect(this) {
            onDispose {
                rendered = null
                settled = null
                held = false
                handoff = null
            }
        }
        SideEffect { rendered = bounds }
        return bounds
    }
}

@Composable
internal fun motionLevel(value: Boolean, motion: HyprMotion, effect: MotionEffect): State<Float> {
    val target = if (value) 1f else 0f
    if (!motion.enabled(effect)) return rememberUpdatedState(target)
    val spec = remember(motion, effect) { motion.spec(effect, .002f) }
    return animateFloatAsState(target, spec, label = effect.name)
}

internal fun Rect.windowPosition() = IntOffset(left.roundToInt(), top.roundToInt())

internal fun Rect.windowSize() = IntSize(
    (right.roundToInt() - left.roundToInt()).coerceAtLeast(1),
    (bottom.roundToInt() - top.roundToInt()).coerceAtLeast(1),
)

@Composable
internal fun Modifier.windowRect(bounds: () -> Rect): Modifier {
    val current by rememberUpdatedState(bounds)
    val dimensions by remember { derivedStateOf { current().windowSize() } }
    val position by remember { derivedStateOf { current().windowPosition() } }
    return layout { measurable, constraints ->
        val size = dimensions
        val child = measurable.measure(Constraints.fixed(
            size.width.coerceAtMost(constraints.maxWidth), size.height.coerceAtMost(constraints.maxHeight),
        ))
        layout(child.width, child.height) { child.placeRelativeWithLayer(position) }
    }
}

internal fun Modifier.windowFrame(style: HyprStyle, ink: WindowInk, focus: State<Float>): Modifier {
    if (!style.decorated) return this
    return drawWithCache {
        val active = Stroke(style.border.dp.toPx())
        val inactive = Stroke(style.inactiveBorder.dp.toPx())
        val radius = style.radius.dp.toPx()
        onDrawWithContent {
            val t = focus.value.coerceIn(0f, 1f)
            val alpha = (style.inactiveOpacity + (style.opacity - style.inactiveOpacity) * t) / 100f
            if (alpha > 0f) drawRect(ink.surface, alpha = alpha)
            drawContent()
            val line = when {
                t == 0f || inactive.width == active.width -> inactive
                t == 1f -> active
                else -> Stroke(inactive.width + (active.width - inactive.width) * t)
            }
            if (line.width > 0f && size.minDimension > line.width) inset(line.width / 2f) {
                val corner = CornerRadius((radius - line.width / 2f).coerceAtLeast(0f))
                val color = when (t) {
                    0f -> ink.line
                    1f -> ink.accent
                    else -> lerp(ink.line, ink.accent, t)
                }
                drawRoundRect(color, cornerRadius = corner, style = line)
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
