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
import android.view.Window
import android.view.WindowManager
import androidx.annotation.MainThread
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

    private fun focusedWindow(): Window? = windows.firstNotNullOfOrNull { it.get()?.takeIf(::visible) }

    private fun visible(window: Window): Boolean = window.peekDecorView()?.let { decor ->
        decor.isShown && decor.hasWindowFocus() && decor.width >= 12 && decor.height >= 12 &&
            window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE == 0
    } == true

    suspend fun capture(
        origin: Activity, chatVisible: () -> Boolean, current: () -> Boolean = { true },
    ): EtaAttachment.Image? = withContext(Dispatchers.Main.immediate) {
        val ready = awaitEtaCaptureFocus(
            available = { chatVisible() && current() && !origin.isFinishing && !origin.isDestroyed },
            focused = origin::hasWindowFocus,
        )
        if (!ready || !captureLock.tryLock()) return@withContext null
        val task = origin.taskId
        try {
            val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { origin.startActivity(intent) }.isFailure) return@withContext null
            val window = withTimeoutOrNull(4_000L) {
                var focused = focusedWindow()
                while (focused == null) {
                    delay(70L)
                    focused = focusedWindow()
                }
                focused
            } ?: return@withContext null
            if (!current() || !awaitFrame(window) || !current()) return@withContext null
            val image = copyFrame(window) ?: return@withContext null
            try {
                if (current()) withContext(Dispatchers.Default) { encode(image) } else null
            } finally {
                image.recycle()
            }
        } finally {
            withContext(NonCancellable) {
                if (!origin.isFinishing && !origin.isDestroyed && focusedWindow() != null) {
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

    private suspend fun awaitFrame(window: Window): Boolean {
        val decor = window.peekDecorView() ?: return false
        val observer = decor.viewTreeObserver
        if (!observer.isAlive || !decor.isHardwareAccelerated || !visible(window)) return false
        return withTimeoutOrNull(1_000L) {
            suspendCancellableCoroutine { result ->
                val committed = Runnable { main.post { if (result.isActive) result.resume(visible(window)) } }
                observer.registerFrameCommitCallback(committed)
                result.invokeOnCancellation { main.post { if (observer.isAlive) observer.unregisterFrameCommitCallback(committed) } }
                decor.postInvalidateOnAnimation()
            }
        } == true
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun copyFrame(window: Window): Bitmap? {
        val decor = window.peekDecorView()?.takeIf { visible(window) } ?: return null
        val area = Rect(0, 0, decor.width, decor.height)
        val scale = minOf(1f, 1440f / maxOf(area.width(), area.height()))
        return withTimeoutOrNull(1_000L) {
            suspendCancellableCoroutine { result ->
                val bitmap = Bitmap.createBitmap((area.width() * scale).roundToInt().coerceAtLeast(1),
                    (area.height() * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                try {
                    PixelCopy.request(window, area, bitmap, { code ->
                        if (result.isActive && code == PixelCopy.SUCCESS && visible(window) &&
                            decor.width == area.width() && decor.height == area.height()) {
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
