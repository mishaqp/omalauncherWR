package dev.omalauncher.androidwindow

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import java.lang.reflect.InvocationTargetException

private inline fun <T> inputCall(call: () -> T): T = try {
    call()
} catch (failure: InvocationTargetException) {
    if (failure.cause is SecurityException) error("INPUT_DENIED")
    error("INPUT_SERVICE")
} catch (_: ReflectiveOperationException) {
    error("INPUT_API")
} catch (_: SecurityException) {
    error("INPUT_DENIED")
}

@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
internal class WindowInput(context: Context, private val displayId: Int) {
    init {
        check(displayId > 0) { "INPUT_DISPLAY" }
    }

    private val manager = context.getSystemService(InputManager::class.java) ?: error("INPUT_SERVICE")
    private val setDisplay = inputCall { InputEvent::class.java.getMethod("setDisplayId", Integer.TYPE) }
    private val getDisplay = inputCall { InputEvent::class.java.getMethod("getDisplayId") }
    private val inject = inputCall { InputManager::class.java.getMethod("injectInputEvent", InputEvent::class.java, Integer.TYPE) }
    private val properties = Array(16) { MotionEvent.PointerProperties() }
    private val coords = Array(16) { MotionEvent.PointerCoords() }
    private var active = 0
    private var down: MotionEvent? = null

    private fun send(event: InputEvent) {
        inputCall {
            setDisplay.invoke(event, displayId)
            check(getDisplay.invoke(event) == displayId) { "INPUT_DISPLAY" }
            check(inject.invoke(manager, event, 0) == true) { "INPUT_REJECTED" }
        }
    }

    fun back() {
        cancel()
        val now = SystemClock.uptimeMillis()
        val start = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
        send(start)
        send(KeyEvent.changeAction(start, KeyEvent.ACTION_UP))
    }

    fun cancel() {
        val last = down ?: return
        down = null
        var n = 0
        for (i in 0 until last.pointerCount) {
            if (active and (1 shl last.getPointerId(i)) == 0) continue
            if (read(last, i, n)) n++
        }
        active = 0
        try {
            if (n > 0) emit(last, n, MotionEvent.ACTION_CANCEL, SystemClock.uptimeMillis())
        } finally {
            last.recycle()
        }
    }

    fun motion(event: MotionEvent) {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) return cancel()
        if (action == MotionEvent.ACTION_DOWN) cancel()
        val count = event.pointerCount
        if (count !in 1..16 || event.actionIndex !in 0 until count) return cancel()
        val index = if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) event.actionIndex else 0
        if (event.action != (action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))) return cancel()
        if (event.eventTime < 0 || event.downTime !in 0L..event.eventTime) return cancel()
        if (event.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED != 0) return cancel()
        if (event.source != InputDevice.SOURCE_TOUCHSCREEN && event.source != InputDevice.SOURCE_MOUSE &&
            event.source != InputDevice.SOURCE_STYLUS && event.source != (InputDevice.SOURCE_TOUCHSCREEN or InputDevice.SOURCE_STYLUS)
        ) return cancel()
        val generic = when (action) {
            MotionEvent.ACTION_SCROLL, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_EXIT -> true
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_MOVE -> false
            else -> return
        }
        if (generic && count != 1) return
        var ids = 0
        for (i in 0 until count) {
            val id = event.getPointerId(i)
            if (id !in 0..31 || ids and (1 shl id) != 0) return cancel()
            ids = ids or (1 shl id)
            if (!read(event, i)) return cancel()
        }
        if (generic) {
            emit(event, count)
            return
        }
        val changed = 1 shl event.getPointerId(event.actionIndex)
        val next = touchTransition(active, ids, action, changed) ?: return cancel()
        if (down?.let { it.source != event.source || it.downTime != event.downTime } == true) return cancel()
        emit(event, count)
        if (active != next) {
            active = next
            down?.recycle()
            down = if (next != 0) MotionEvent.obtainNoHistory(event) else null
        }
    }

    private fun read(event: MotionEvent, index: Int, slot: Int = index): Boolean {
        val p = properties[slot]
        event.getPointerProperties(index, p)
        if (p.toolType !in MotionEvent.TOOL_TYPE_UNKNOWN..MotionEvent.TOOL_TYPE_ERASER) return false
        val point = coords[slot]
        point.clear()
        point.x = event.getX(index)
        point.y = event.getY(index)
        point.pressure = event.getPressure(index)
        point.size = event.getSize(index)
        if (point.x !in -65536f..65536f || point.y !in -65536f..65536f ||
            point.pressure !in 0f..64f || point.size !in 0f..64f
        ) return false
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            val x = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            val y = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (x !in -1024f..1024f || y !in -1024f..1024f) return false
            point.setAxisValue(MotionEvent.AXIS_HSCROLL, x)
            point.setAxisValue(MotionEvent.AXIS_VSCROLL, y)
        }
        return true
    }

    private fun emit(
        event: MotionEvent,
        count: Int,
        action: Int = event.action,
        time: Long = event.eventTime,
    ) {
        val buttons = if (action == MotionEvent.ACTION_CANCEL) 0 else event.buttonState and
            (MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_TERTIARY)
        val cancelled = if (Build.VERSION.SDK_INT >= 33) MotionEvent.FLAG_CANCELED else 0
        val flags = if (action == MotionEvent.ACTION_CANCEL) cancelled
            else event.flags and (MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED or cancelled)
        val copy = MotionEvent.obtain(
            event.downTime, time, action, count, properties, coords, event.metaState, buttons,
            1f, 1f, 0, 0, event.source, flags,
        )
        try {
            send(copy)
        } finally {
            copy.recycle()
        }
    }
}
