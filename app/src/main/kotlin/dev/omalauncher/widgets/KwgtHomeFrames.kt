package dev.omalauncher.widgets

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.Window
import android.view.WindowManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

    data class Region(val window: Window, val whole: Rect, val widget: Rect?)

    data class Frame(val bitmap: Bitmap, val elapsedMs: Long, val atMs: Long)

    fun captureRegion(view: View?, widgetRequired: Boolean): Region? {
        val window = focused() ?: return null
        val decor = window.peekDecorView() ?: return null
        if (!decor.isShown || decor.width < 12 || decor.height < 12 ||
            window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        ) return null
        val part = if (widgetRequired) {
            val (owner, area) = region(view) ?: return null
            val visible = Rect()
            if (owner !== window || view?.getGlobalVisibleRect(visible) != true ||
                visible.width() != area.width() || visible.height() != area.height()
            ) return null
            area
        } else null
        return Region(window, Rect(0, 0, decor.width, decor.height), part)
    }

    suspend fun awaitCommittedFrame(region: Region, stillVisible: () -> Boolean): Boolean {
        val decor = region.window.peekDecorView() ?: return false
        val observer = decor.viewTreeObserver
        val main = Handler(Looper.getMainLooper())
        if (!observer.isAlive || !decor.isHardwareAccelerated || !stillVisible()) return false
        return withTimeoutOrNull(1_000L) {
            suspendCancellableCoroutine { result ->
                val committed = Runnable { main.post { if (result.isActive) result.resume(stillVisible()) } }
                observer.registerFrameCommitCallback(committed)
                result.invokeOnCancellation { main.post { if (observer.isAlive) observer.unregisterFrameCommitCallback(committed) } }
                decor.postInvalidateOnAnimation()
            }
        } == true
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun capture(region: Region, crop: Boolean, maxWidth: Int, maxHeight: Int, stillVisible: () -> Boolean): Frame? {
        val area = if (crop) region.widget ?: return null else region.whole
        val size = fitKwgtCaptureSize(area.width(), area.height(), maxWidth, maxHeight)
        return withTimeoutOrNull(1_000L) {
            suspendCancellableCoroutine { result ->
                val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
                try {
                    PixelCopy.request(region.window, Rect(area), bitmap, { code ->
                        if (result.isActive && code == PixelCopy.SUCCESS && stillVisible()) {
                            result.resume(Frame(bitmap, SystemClock.elapsedRealtime(), System.currentTimeMillis())) { _, frame, _ ->
                                frame.bitmap.recycle()
                            }
                        } else {
                            bitmap.recycle()
                            if (result.isActive) result.resume(null)
                        }
                    }, Handler(Looper.getMainLooper()))
                } catch (_: IllegalArgumentException) {
                    bitmap.recycle()
                    result.resume(null)
                }
            }
        }
    }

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
