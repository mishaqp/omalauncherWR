package dev.omalauncher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import dev.omalauncher.wayland.AXIS_SOURCE_FINGER
import dev.omalauncher.wayland.AXIS_SOURCE_WHEEL
import dev.omalauncher.wayland.BTN_LEFT
import dev.omalauncher.wayland.BTN_MIDDLE
import dev.omalauncher.wayland.BTN_RIGHT
import dev.omalauncher.wayland.Surface
import dev.omalauncher.wayland.SurfaceHit
import dev.omalauncher.wayland.XdgToplevel
import kotlin.math.roundToInt

private const val WHEEL_STEP = 15f
private var nextTouchId = 0

@Composable
fun Modifier.linuxWindowInput(
    wm: WindowManager,
    window: XdgToplevel,
    canInput: () -> Boolean = { true },
    onPress: () -> Unit = {},
    onCursorTap: () -> Unit = {},
): Modifier {
    val allowed by rememberUpdatedState(canInput)
    val pressed by rememberUpdatedState(onPress)
    val showKeyboard by rememberUpdatedState(onCursorTap)
    return pointerInput(wm, window, canInput()) {
        val mouse = MouseInput(wm)
        try {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull() ?: continue
                    val renderer = window.renderer
                    if (!allowed() || renderer == null || change.isConsumed) {
                        mouse.release()
                        continue
                    }
                    val pointer = change.type == PointerType.Mouse || event.type == PointerEventType.Scroll
                    if (!pointer && event.type != PointerEventType.Press) continue
                    val hit = renderer.hitTest(change.position.x, change.position.y)
                    if (pointer) {
                        mouse.handle(window, event, hit, pressed)
                        change.consume()
                        continue
                    }
                    change.consume()
                    if (!wm.onPress(window, hit) || hit == null) continue
                    pressed()
                    val ownsGesture = { allowed() && window.renderer === renderer && wm.focused === window }
                    if (!ownsGesture()) continue
                    val tapped =
                        if (wm.wantsTouch(hit.surface)) {
                            touch(wm, change, hit, ownsGesture)
                        } else {
                            emulatePointer(wm, change, hit, ownsGesture)
                        }
                    if (tapped && ownsGesture() && wm.onTextCursorRow(hit)) showKeyboard()
                }
            }
        } finally {
            mouse.release()
        }
    }
}

// foot turns hold-and-drag into selection.
private suspend fun AwaitPointerEventScope.touch(
    wm: WindowManager,
    down: PointerInputChange,
    hit: SurfaceHit,
    ownsGesture: () -> Boolean,
): Boolean {
    val id = nextTouchId++
    wm.touchDown(hit, id)
    try {
        var moved = false
        while (true) {
            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return false
            if (c.isConsumed || !ownsGesture()) return false
            c.consume()
            val delta = c.position - down.position
            if (delta.getDistance() > viewConfiguration.touchSlop) moved = true
            if (!c.pressed) return !moved && c.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
            wm.touchMotion(id, hit.x + delta.x / hit.scale, hit.y + delta.y / hit.scale)
        }
    } finally {
        wm.touchUp(id)
    }
}

private suspend fun AwaitPointerEventScope.emulatePointer(
    wm: WindowManager,
    down: PointerInputChange,
    hit: SurfaceHit,
    ownsGesture: () -> Boolean,
): Boolean {
    var scrolling = false
    var vertical = false
    var horizontal = false
    var longPressed = false
    var last = down
    try {
        while (true) {
            val next =
                if (!scrolling && !longPressed) {
                    val remaining = viewConfiguration.longPressTimeoutMillis - (last.uptimeMillis - down.uptimeMillis)
                    withTimeoutOrNull(remaining) { awaitPointerEvent() }
                } else {
                    awaitPointerEvent()
                }
            if (!ownsGesture()) return false
            if (next == null) {
                longPressed = true
                wm.click(hit, BTN_RIGHT)
                continue
            }
            val c = next.changes.firstOrNull { it.id == down.id } ?: return false
            if (c.isConsumed) return false
            c.consume()
            if (!c.pressed) {
                if (scrolling || longPressed) return false
                wm.click(hit, BTN_LEFT)
                return true
            }
            if (!scrolling && !longPressed && (c.position - down.position).getDistance() > viewConfiguration.touchSlop) scrolling = true
            if (scrolling) {
                val d = (last.position - c.position) / hit.scale
                wm.scrollAt(hit, d.x, d.y, AXIS_SOURCE_FINGER, positionPointer = !vertical && !horizontal)
                if (d.y != 0f) vertical = true
                if (d.x != 0f) horizontal = true
            }
            last = c
        }
    } finally {
        if (vertical || horizontal) wm.server.postInput {
            if (pointerFocus === hit.surface) pointerAxisStop(vertical, horizontal)
        }
    }
}

private fun WindowManager.scrollAt(
    hit: SurfaceHit,
    dx: Float,
    dy: Float,
    source: Int,
    steps: Int = 0,
    positionPointer: Boolean = true,
) = server.postInput {
    if (positionPointer || pointerFocus !== hit.surface) pointerMotion(hit.surface, hit.x, hit.y)
    pointerAxis(dx, dy, source, steps)
}

private class MouseInput(private val wm: WindowManager) {
    private var held = 0
    private var target: Surface? = null

    fun release() {
        val surface = target ?: return
        val buttons = held
        held = 0
        target = null
        wm.server.postInput {
            if (pointerFocus !== surface) return@postInput
            for ((bit, code) in BUTTONS) {
                if (buttons and bit != 0) pointerButton(code, false)
            }
        }
    }

    fun handle(
        window: XdgToplevel,
        event: PointerEvent,
        hit: SurfaceHit?,
        onPress: () -> Unit,
    ) {
        when (event.type) {
            PointerEventType.Exit -> {
                release()
                wm.server.postInput {
                    if (pointerFocus?.let(wm.server::toplevelOf) === window) pointerMotion(null, 0f, 0f)
                }
                return
            }
            PointerEventType.Scroll -> {
                if (hit == null || (held != 0 && target !== hit.surface)) return
                val d = event.changes.first().scrollDelta
                wm.scrollAt(hit, d.x * WHEEL_STEP, d.y * WHEEL_STEP, AXIS_SOURCE_WHEEL, d.y.roundToInt())
                return
            }
            else -> Unit
        }
        val buttons =
            (if (event.buttons.isPrimaryPressed) 1 else 0) or
                (if (event.buttons.isSecondaryPressed) 2 else 0) or
                (if (event.buttons.isTertiaryPressed) 4 else 0)
        val previous = held
        val pressed = buttons and previous.inv()
        if (pressed != 0) {
            if (previous == 0 && event.type != PointerEventType.Press) return
            if (!wm.onPress(window, hit) || hit == null) return
            onPress()
        }
        val surface = target ?: hit?.surface
        held = buttons
        target = if (held != 0) surface else null
        wm.server.postInput {
            if (previous != 0 && pointerFocus !== surface) return@postInput
            if (surface === hit?.surface) pointerMotion(surface, hit?.x ?: 0f, hit?.y ?: 0f)
            if (buttons != previous) {
                for ((bit, code) in BUTTONS) {
                    if (pressed and bit != 0) pointerButton(code, true)
                    if (previous and bit != 0 && buttons and bit == 0) pointerButton(code, false)
                }
            }
        }
    }
}

private val BUTTONS = listOf(1 to BTN_LEFT, 2 to BTN_RIGHT, 4 to BTN_MIDDLE)
