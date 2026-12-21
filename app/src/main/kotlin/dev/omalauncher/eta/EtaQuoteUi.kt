package dev.omalauncher.eta

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal enum class EtaQuoteStep { Wait, Drag, Reset, Reply, Ignore }

internal class EtaQuoteSwipe(outgoing: Boolean, rtl: Boolean, private val slop: Float, private val threshold: Float) {
    private val direction = if (outgoing == rtl) 1f else -1f
    private var dragging = false
    private var finished = false
    var offset = 0f
        private set
    val armed get() = abs(offset) >= threshold

    fun update(dx: Float, dy: Float, up: Boolean = false, interrupted: Boolean = false, held: Boolean = false): EtaQuoteStep {
        fun end(step: EtaQuoteStep): EtaQuoteStep {
            finished = true
            return step
        }
        if (finished || interrupted) return end(EtaQuoteStep.Ignore)
        val distance = dx * direction
        if (!dragging) {
            if (up || held) return end(EtaQuoteStep.Ignore)
            if (abs(dx) <= slop && abs(dy) <= slop) return EtaQuoteStep.Wait
            if (distance <= slop || distance < abs(dy) * 1.4f) return end(EtaQuoteStep.Ignore)
            dragging = true
        }
        if (abs(dy) > maxOf(threshold, distance * .85f)) return end(EtaQuoteStep.Ignore)
        val pull = (distance - slop).coerceAtLeast(0f)
        val extra = (pull - threshold).coerceAtLeast(0f)
        offset = direction * (minOf(pull, threshold) + extra / (1f + 2f * extra / threshold))
        return if (!up) EtaQuoteStep.Drag else end(if (armed) EtaQuoteStep.Reply else EtaQuoteStep.Reset)
    }
}

private class EtaQuoteMotion {
    var holdAllowed = true
    var shift by mutableFloatStateOf(0f)
    var touchY by mutableFloatStateOf(0f)
}

@Composable
internal fun Modifier.etaQuoteGestures(message: EtaMessage, onQuote: () -> Unit): Modifier {
    val action by rememberUpdatedState(onQuote)
    val label = stringResource(R.string.eta_quote_reply)
    val haptics = LocalHapticFeedback.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    val colors = etaUi
    val motion = remember(message, rtl, threshold) { EtaQuoteMotion() }
    return semantics { onLongClick(label) { action(); true } }.pointerInput(motion) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            if (!motion.holdAllowed) return@awaitEachGesture
            held.consume()
            action()
        }
    }.pointerInput(motion) {
        coroutineScope {
            var settling: Job? = null
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                motion.holdAllowed = true
                if (down.type != PointerType.Touch) return@awaitEachGesture
                val swipe = EtaQuoteSwipe(message.role == "user", rtl, viewConfiguration.touchSlop, threshold)
                var moved = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.singleOrNull()
                        if (change == null || change.id != down.id) {
                            motion.holdAllowed = false
                            break
                        }
                        val delta = change.position - down.position
                        val armed = swipe.armed
                        val step = swipe.update(delta.x, delta.y, up = !change.pressed,
                            interrupted = change.isConsumed || !change.pressed && event.type != PointerEventType.Release,
                            held = change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis)
                        if (step == EtaQuoteStep.Wait) continue
                        motion.holdAllowed = false
                        if (step == EtaQuoteStep.Ignore) break
                        if (!moved) {
                            moved = true
                            settling?.cancel()
                            motion.touchY = down.position.y
                        }
                        change.consume()
                        motion.shift = swipe.offset
                        if (!armed && swipe.armed) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                        if (step == EtaQuoteStep.Reply) action()
                        if (step != EtaQuoteStep.Drag) break
                    }
                } finally {
                    if (moved) settling = launch {
                        animate(motion.shift, 0f, animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 650f)) { x, _ ->
                            motion.shift = x
                        }
                    }
                }
            }
        }
    }.drawWithContent {
        val dx = motion.shift
        if (dx == 0f) drawContent() else {
            drawQuoteCue(dx, motion.touchY, threshold, colors.accent)
            translate(left = dx) { this@drawWithContent.drawContent() }
        }
    }
}

private fun DrawScope.drawQuoteCue(dx: Float, y: Float, threshold: Float, accent: Color) {
    val progress = (abs(dx) / threshold).coerceAtMost(1f)
    val radius = minOf(17.dp.toPx(), size.height / 2f) * progress
    val center = Offset((if (dx > 0) 0f else size.width) + dx / 2f, y.coerceIn(radius, size.height - radius))
    drawCircle(accent, radius, center, alpha = if (progress == 1f) .25f else .12f * progress)
    val unit = radius / 16f
    val sign = if (dx > 0f) 1f else -1f
    fun point(x: Float, y: Float) = center + Offset(sign * x * unit, y * unit)
    fun stroke(a: Offset, b: Offset) = drawLine(accent, a, b, 2 * unit, StrokeCap.Round, alpha = progress)
    val tip = point(-7f, -2f)
    stroke(point(-2f, -7f), tip)
    stroke(point(-2f, 3f), tip)
    stroke(tip, point(2f, -2f))
    stroke(point(2f, -2f), point(6f, 2f))
    stroke(point(6f, 2f), point(6f, 6f))
}

@Composable
internal fun EtaQuotePreview(quote: EtaQuote, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val colors = etaUi
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(8.dp)).background(colors.raised),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EtaQuoteExcerpt(quote, Modifier.weight(1f))
        EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_quote_remove), onClick = onRemove)
    }
}

@Composable
internal fun EtaQuoteExcerpt(quote: EtaQuote, modifier: Modifier = Modifier, onJump: (() -> Unit)? = null) {
    val colors = etaUi
    val action = if (onJump == null) Modifier else {
        val label = stringResource(R.string.eta_quote_jump)
        Modifier.clickable(role = Role.Button, onClickLabel = label, onClick = onJump).heightIn(min = 48.dp)
    }
    Row(
        modifier.clip(RoundedCornerShape(5.dp)).background(colors.raised).then(action).drawBehind {
            val width = 3.dp.toPx()
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
            drawRect(colors.accent, Offset(left, 0f), Size(width, size.height))
        }.padding(start = 9.dp, end = 7.dp, top = 4.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        EtaText(quote.excerpt, Modifier.weight(1f, fill = false), size = 12, color = colors.secondary, maxLines = 2)
        if (onJump != null) EtaMark(EtaIcon.Collapse, colors.accent, Modifier.size(11.dp))
    }
}
