package dev.omalauncher.widgets

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.Window
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

internal class KwgtHomeFrames {
    private val windows = mutableListOf<WeakReference<Window>>()

    fun start(window: Window) {
        stop(window)
        windows += WeakReference(window)
    }

    fun stop(window: Window) {
        windows.removeAll { it.get()?.let { current -> current === window } ?: true }
    }

    private fun focused() = windows.firstNotNullOfOrNull { it.get()?.takeIf { w -> w.peekDecorView()?.hasWindowFocus() == true } }

    fun homeFocused() = focused() != null

    fun ready(view: View?) = region(view) != null

    private fun region(view: View?): Pair<Window, Rect>? {
        val window = focused() ?: return null
        val decor = window.peekDecorView() ?: return null
        if (view == null || !view.isAttachedToWindow || !view.isShown || view.rootView !== decor ||
            view.width < 12 || view.height < 12 || !view.getGlobalVisibleRect(Rect())
        ) return null
        val xy = IntArray(2)
        view.getLocationInWindow(xy)
        val x = xy[0]
        val y = xy[1]
        val area = Rect(x, y, x + view.width, y + view.height)
        if (!Rect(0, 0, decor.width, decor.height).contains(area)) return null
        return window to area
    }

    suspend fun pixels(view: View?): IntArray? {
        val (window, area) = region(view) ?: return null
        val w = area.width().coerceAtMost(128)
        val h = area.height().coerceAtMost(128)
        return withTimeoutOrNull(1_000L) {
            suspendCancellableCoroutine { result ->
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                try {
                    PixelCopy.request(window, area, bitmap, { code ->
                        val read = try {
                            if (code == PixelCopy.SUCCESS && result.isActive && region(view) == (window to area)) {
                                IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
                            } else null
                        } finally {
                            bitmap.recycle()
                        }
                        if (result.isActive) result.resume(read)
                    }, Handler(Looper.getMainLooper()))
                } catch (_: IllegalArgumentException) {
                    bitmap.recycle()
                    result.resume(null)
                }
            }
        }
    }
}
