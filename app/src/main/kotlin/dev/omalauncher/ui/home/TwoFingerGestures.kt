package dev.omalauncher.ui.home

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.settings.SettingsPage
import kotlin.math.abs

internal val twoFingerLabels = listOf(
    Style.TWO_FINGER_UP to R.string.gestures_two_finger_up,
    Style.TWO_FINGER_DOWN to R.string.gestures_two_finger_down,
    Style.PINCH_IN to R.string.gestures_pinch_in,
    Style.PINCH_OUT to R.string.gestures_pinch_out,
)

internal fun twoFingerStart(elapsed: Long, drift: Float, slop: Float) = elapsed in 0L..250L && drift < slop

internal fun twoFingerMove(
    a0: Offset,
    b0: Offset,
    a: Offset,
    b: Offset,
    threshold: Float,
): Setting.Text? {
    val first = a - a0
    val second = b - b0
    val travel = (first + second) / 2f
    val span = (b - a).getDistance() - (b0 - a0).getDistance()
    if (abs(span) >= threshold && abs(span) > travel.getDistance() * 1.2f) {
        return if (span < 0f) Style.PINCH_IN else Style.PINCH_OUT
    }
    if (abs(travel.y) < threshold || abs(travel.y) <= maxOf(abs(travel.x), abs(span)) * 1.2f) return null
    if (first.y * second.y <= 0f) return null
    return if (travel.y < 0f) Style.TWO_FINGER_UP else Style.TWO_FINGER_DOWN
}

private fun Runtime.canStartPair(state: LauncherState): Boolean =
    !terminals.typing && !terminals.locked && !state.homeMoving() && !state.homeOverlay &&
        !state.homeMenuOpen && !state.homeCovered && state.editing == null && state.pulled == null &&
        state.drawer.value == 0f && !state.drawer.isRunning && widgets.openScreen == null

private fun Runtime.runTwoFingerGesture(state: LauncherState, setting: Setting.Text) {
    if (!canStartPair(state)) return
    gestures.action(setting)?.let { return performGesture(setting, it, state) }
    when (val choice = gestures.choice(setting)) {
        Gestures.NONE -> return
        "pages" -> state.show(SettingsPage.Pages)
        "settings" -> state.show()
        widgets.drawerPanel() -> state.open()
        else -> panelOf(choice)?.let(state::openPull)
    }
}

@Composable
internal fun Modifier.twoFingerGestures(runtime: Runtime, state: LauncherState): Modifier {
    if (Style.TWO_FINGER_GESTURES.none { runtime.gestures.choice(it) != Gestures.NONE }) return this
    return pointerInput(runtime, state) {
        val threshold = 48.dp.toPx()
        awaitEachGesture {
            val first = awaitFirstDown(pass = PointerEventPass.Initial)
            if (first.type != PointerType.Touch || !runtime.canStartPair(state)) return@awaitEachGesture
            if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) return@awaitEachGesture
            var second = first
            while (first === second) {
                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                val a = changes.firstOrNull { it.id == first.id } ?: return@awaitEachGesture
                if (!a.pressed || a.isConsumed) return@awaitEachGesture
                val elapsed = changes.maxOf { it.uptimeMillis } - first.uptimeMillis
                if (!twoFingerStart(elapsed, (a.position - first.position).getDistance(), viewConfiguration.touchSlop)) return@awaitEachGesture
                if (changes.size == 1) {
                    if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) return@awaitEachGesture
                    continue
                }
                val b = changes.singleOrNull { it.id != first.id } ?: return@awaitEachGesture
                if (b.previousPressed || !b.pressed || b.isConsumed || b.type != PointerType.Touch || !runtime.canStartPair(state)) return@awaitEachGesture
                second = b
                changes.forEach { it.consume() }
            }
            var released = false
            var gesture: Setting.Text? = null
            while (true) {
                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                val cancel = changes.any { it.isConsumed || !it.previousPressed || (it.id != first.id && it.id != second.id) }
                changes.forEach { it.consume() }
                if (cancel) {
                    gesture = null
                    released = true
                }
                if (!released && changes.any { !it.pressed }) {
                    val a = changes.firstOrNull { it.id == first.id }
                    val b = changes.firstOrNull { it.id == second.id }
                    if (a != null && b != null) gesture = twoFingerMove(first.position, second.position, a.position, b.position, threshold)
                    released = true
                }
                if (changes.none { it.pressed }) {
                    gesture?.let { runtime.runTwoFingerGesture(state, it) }
                    break
                }
            }
        }
    }
}
