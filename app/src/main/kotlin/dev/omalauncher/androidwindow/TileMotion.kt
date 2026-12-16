package dev.omalauncher.androidwindow

import android.graphics.Matrix
import android.view.InputDevice
import android.view.MotionEvent

internal fun tileScale(from: Int, to: Int): Float? {
    if (from <= 0 || to <= 0) return null
    return to.toFloat() / from
}

internal fun tileMotion(
    event: MotionEvent,
    viewWidth: Int,
    viewHeight: Int,
    displayWidth: Int,
    displayHeight: Int,
): MotionEvent? {
    val sx = tileScale(viewWidth, displayWidth) ?: return null
    val sy = tileScale(viewHeight, displayHeight) ?: return null
    if (event.pointerCount !in 1..16 || !event.isFromSource(InputDevice.SOURCE_CLASS_POINTER)) return null
    if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) return null
    return MotionEvent.obtainNoHistory(event).also {
        if (sx != 1f || sy != 1f) it.transform(Matrix().apply { setScale(sx, sy) })
    }
}

internal fun touchTransition(active: Int, pointers: Int, action: Int, changed: Int): Int? {
    if (changed.countOneBits() != 1 || pointers and changed == 0) return null
    return when (action) {
        MotionEvent.ACTION_DOWN -> pointers.takeIf { active == 0 && pointers == changed }
        MotionEvent.ACTION_POINTER_DOWN -> pointers.takeIf { active != 0 && pointers xor changed == active }
        MotionEvent.ACTION_MOVE -> active.takeIf { pointers == active }
        MotionEvent.ACTION_POINTER_UP -> (active xor changed).takeIf { pointers == active && active != changed }
        MotionEvent.ACTION_UP -> 0.takeIf { active == changed && pointers == active }
        else -> null
    }
}
