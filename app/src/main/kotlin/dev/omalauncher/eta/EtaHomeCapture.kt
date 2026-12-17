package dev.omalauncher.eta

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.annotation.MainThread
import androidx.core.graphics.createBitmap
import dev.omalauncher.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlin.math.roundToInt

internal suspend fun awaitEtaCaptureFocus(available: () -> Boolean, focused: () -> Boolean): Boolean =
    withTimeoutOrNull(2_000L) {
        while (available()) {
            if (focused()) return@withTimeoutOrNull true
            delay(50L)
        }
        false
    } == true

internal class EtaHomeCapture(private val context: Context) {
    private val windows = mutableListOf<WeakReference<Window>>()
    private val captureLock = Mutex()
    private val main = Handler(Looper.getMainLooper())

    @MainThread fun started(window: Window) {
        stopped(window)
        windows += WeakReference(window)
    }

    @MainThread fun stopped(window: Window) {
        windows.removeAll { it.get()?.let { candidate -> candidate === window } ?: true }
    }

    private fun focusedWindow(): Window? = windows.firstNotNullOfOrNull { entry -> entry.get()?.takeIf { visible(it) } }

    private fun visible(window: Window, dialog: View? = null): Boolean = window.peekDecorView()?.let { decor ->
        decor.isShown && (decor.hasWindowFocus() || dialog?.hasWindowFocus() == true) && decor.width >= 12 && decor.height >= 12 &&
            window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0
    } == true

    suspend fun capture(
        origin: Activity, chatVisible: () -> Boolean, current: () -> Boolean = { true },
        area: ((Window) -> Rect?)? = null, dialog: View? = null,
    ): EtaAttachment.Image? = withContext(Dispatchers.Main.immediate) {
        val ready = awaitEtaCaptureFocus(
            available = { chatVisible() && current() && !origin.isFinishing && !origin.isDestroyed },
            focused = { origin.hasWindowFocus() || dialog?.hasWindowFocus() == true },
        )
        if (!ready || !captureLock.tryLock()) return@withContext null
        val task = origin.taskId
        try {
            val same = area != null && origin is MainActivity
            val window = if (same) origin.window else {
                val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (runCatching { origin.startActivity(intent) }.isFailure) return@withContext null
                withTimeoutOrNull(4_000L) {
                    var focused = focusedWindow()
                    while (focused == null) {
                        delay(70L)
                        focused = focusedWindow()
                    }
                    focused
                } ?: return@withContext null
            }
            val overlay = dialog.takeIf { same }
            if (!current() || !awaitFrame(window, overlay) || !current()) return@withContext null
            val image = copyFrame(window, area, overlay) ?: return@withContext null
            try {
                if (current()) withContext(Dispatchers.Default) { encode(image) } else null
            } finally {
                image.recycle()
            }
        } finally {
            withContext(NonCancellable) {
                if (origin !is MainActivity && !origin.isFinishing && !origin.isDestroyed && focusedWindow() != null) {
                    runCatching {
                        context.getSystemService(ActivityManager::class.java).appTasks.firstOrNull {
                            val info = it.taskInfo ?: return@firstOrNull false
                            info.taskId == task && info.topActivity?.className == origin.javaClass.name
                        }?.moveToFront()
                    }
                }
                captureLock.unlock()
            }
        }
    }

    private suspend fun awaitFrame(window: Window, dialog: View?): Boolean {
        val decor = window.peekDecorView() ?: return false
        val observer = decor.viewTreeObserver
        if (!observer.isAlive || !decor.isHardwareAccelerated || !visible(window, dialog)) return false
        return withTimeoutOrNull(1_000L) {
            suspendCancellableCoroutine { result ->
                val committed = Runnable { main.post { if (result.isActive) result.resume(visible(window, dialog)) } }
                observer.registerFrameCommitCallback(committed)
                result.invokeOnCancellation { main.post { if (observer.isAlive) observer.unregisterFrameCommitCallback(committed) } }
                decor.postInvalidateOnAnimation()
            }
        } == true
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun copyFrame(window: Window, crop: ((Window) -> Rect?)?, dialog: View?): Bitmap? {
        val decor = window.peekDecorView()?.takeIf { visible(window, dialog) } ?: return null
        val full = Rect(0, 0, decor.width, decor.height)
        val area = if (crop == null) full else crop(window) ?: return null
        if (!full.contains(area) || area.width() < 12 || area.height() < 12) return null
        val scale = minOf(1f, 1440f / maxOf(area.width(), area.height()))
        return withTimeoutOrNull(1_000L) {
            suspendCancellableCoroutine { result ->
                val bitmap = createBitmap((area.width() * scale).roundToInt().coerceAtLeast(1),
                    (area.height() * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                try {
                    PixelCopy.request(window, Rect(area), bitmap, { code ->
                        if (result.isActive && code == PixelCopy.SUCCESS && visible(window, dialog) &&
                            decor.width == full.width() && decor.height == full.height() && (crop == null || crop(window) == area)) {
                            result.resume(bitmap) { _, snapshot, _ -> snapshot.recycle() }
                        } else {
                            bitmap.recycle()
                            if (result.isActive) result.resume(null)
                        }
                    }, main)
                } catch (_: IllegalArgumentException) {
                    bitmap.recycle()
                    result.resume(null)
                }
            }
        }
    }

    private fun encode(image: Bitmap): EtaAttachment.Image? {
        for (quality in listOf(90, 78, 64, 50, 36)) {
            val bytes = ByteArrayOutputStream()
            if (!image.compress(Bitmap.CompressFormat.JPEG, quality, bytes)) return null
            if (bytes.size() <= 350 * 1024) return EtaAttachment.Image("launcher.jpg", bytes.toByteArray())
        }
        return null
    }
}
