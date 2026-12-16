package dev.omalauncher.androidwindow

import android.content.ComponentName
import android.content.Context
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.view.MotionEvent
import android.view.Surface
import dev.omalauncher.BuildConfig
import dev.omalauncher.androidwindow.WindowProtocol as Wire
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal open class WindowEndpoint(private val context: Context) : Binder() {
    private val trustedUid = context.packageManager.getApplicationInfo(BuildConfig.APPLICATION_ID, 0).uid
    private val thread = HandlerThread("oml-window").apply { start() }
    private val worker = Handler(thread.looper)
    private val disposed = AtomicBoolean()
    private val stopped = CountDownLatch(1)
    private var client: IBinder? = null
    private var display: WindowDisplay? = null
    private var input: WindowInput? = null
    private var target: Surface? = null
    private var size: AndroidRaster? = null
    private val death = IBinder.DeathRecipient { dispose() }

    private fun report(code: Int, detail: String? = null) {
        val receiver = client ?: return
        if (!Wire.send(receiver, code) { writeString(detail) }) dispose()
    }

    private fun finish(reason: String?) {
        val old = display
        display = null
        runCatching { input?.cancel() }
        input = null
        runCatching { old?.close() }
        target?.release()
        target = null
        size = null
        report(Wire.CLOSED, reason)
    }

    fun dispose() {
        if (disposed.compareAndSet(false, true)) {
            worker.post {
                runCatching { client?.unlinkToDeath(death, 0) }
                client = null
                finish(null)
                thread.quitSafely()
                stopped.countDown()
            }
        }
        if (Looper.myLooper() !== thread.looper) stopped.await(1500, TimeUnit.MILLISECONDS)
    }

    private fun submit(cleanup: () -> Unit = {}, job: () -> Unit) {
        if (!worker.post {
                try {
                    if (!disposed.get()) job()
                } catch (e: Exception) {
                    finish(Wire.diagnostic(e.message, "DISPLAY_FAILED"))
                } catch (_: LinkageError) {
                    finish("API_UNAVAILABLE")
                } finally {
                    cleanup()
                }
            }) cleanup()
    }

    private fun bind(receiver: IBinder) {
        if (client != null) return
        client = receiver
        receiver.linkToDeath(death, 0)
        report(Wire.READY)
    }

    private fun show(component: ComponentName?, surface: Surface, raster: AndroidRaster) {
        if (!surface.isValid) error("SURFACE_INVALID")
        if (component != null) {
            check(display == null) { "ALREADY_OPEN" }
            lateinit var current: WindowDisplay
            current = WindowDisplay(context) { error ->
                submit { if (display === current) finish(error) }
            }
            display = current
            current.open(component, surface, raster.width, raster.height, raster.dpi, raster.refresh)
            check(current.displayId > 0) { "INVALID_DISPLAY" }
            input = WindowInput(context, current.displayId)
            size = raster
        } else {
            val current = display ?: return
            resize(raster)
            current.surface(surface)
        }
        target?.release()
        target = surface
        report(Wire.SHOWN)
    }

    private fun resize(raster: AndroidRaster) {
        val current = display ?: return
        if (size == raster) return
        input?.cancel()
        current.resize(raster.width, raster.height, raster.dpi)
        size = raster
    }

    private fun pause() {
        input?.cancel()
        display?.surface(null)
        target?.release()
        target = null
    }

    private fun restore() {
        val current = display ?: return
        input?.cancel()
        try {
            current.fullscreen()
        } catch (e: Exception) {
            report(Wire.WARNING, Wire.diagnostic(e.message, "FULLSCREEN_UNAVAILABLE"))
            return
        }
        finish(null)
    }

    private fun Parcel.readRaster() = Wire.raster(readInt(), readInt(), readInt(), readInt())

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code !in Wire.HELLO..Wire.CLOSE) return super.onTransact(code, data, reply, flags)
        if (getCallingUid() != trustedUid || disposed.get()) return false
        data.enforceInterface(Wire.NAME)
        val sender = data.readStrongBinder() ?: return false
        if (code == Wire.HELLO) {
            submit { bind(sender) }
            return true
        }
        fun owned(block: () -> Unit) {
            if (client == sender) block()
        }
        when (code) {
            Wire.OPEN, Wire.ATTACH -> {
                val component = if (code == Wire.OPEN) ComponentName.CREATOR.createFromParcel(data) else null
                val raster = data.readRaster()
                val surface = Surface.CREATOR.createFromParcel(data)
                submit(cleanup = { if (target !== surface) surface.release() }) {
                    owned { show(component, surface, raster) }
                }
            }
            Wire.RESIZE -> {
                val raster = data.readRaster()
                submit { owned { resize(raster) } }
            }
            Wire.PAUSE -> submit { owned { pause() } }
            Wire.MOTION -> {
                val event = MotionEvent.CREATOR.createFromParcel(data)
                submit(cleanup = { event.recycle() }) {
                    owned { if (target != null && display?.inputReady == true) input?.motion(event) }
                }
            }
            Wire.CANCEL -> submit { owned { input?.cancel() } }
            Wire.BACK -> submit { owned { if (target != null && display?.inputReady == true) input?.back() } }
            Wire.RESTORE -> submit { owned { restore() } }
            Wire.CLOSE -> submit { owned { finish(null) } }
        }
        return true
    }
}
