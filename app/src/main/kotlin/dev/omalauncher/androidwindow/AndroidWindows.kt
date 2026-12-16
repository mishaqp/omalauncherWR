package dev.omalauncher.androidwindow

import android.content.ComponentName
import android.content.Context
import dev.omalauncher.HomeDiagnostics
import dev.omalauncher.RecoveryEvent
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.view.MotionEvent
import android.view.Surface
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.androidwindow.WindowProtocol as Wire
import dev.omalauncher.widgets.HyprWindow

internal enum class AndroidStatus { Off, Idle, Connecting, Root, Shizuku, Failed }

internal class AndroidTile(
    val pageId: String,
    val kind: HyprWindow,
    val component: ComponentName,
    val label: String,
)

private class WindowEvents(
    private val main: Handler,
    private val report: (WindowEvents, Int, String?) -> Unit,
) : Binder() {
    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code !in Wire.READY..Wire.WARNING) return super.onTransact(code, data, reply, flags)
        val sender = getCallingUid()
        if (sender != 0 && sender != 2000) return false
        data.enforceInterface(Wire.NAME)
        val diagnostic = data.readString()?.let { Wire.diagnostic(it, "SERVICE_ERROR") }
        main.post { report(this, code, diagnostic) }
        return true
    }
}

private data class Target(val view: Any, val surface: Surface, val size: AndroidRaster)

@MainThread
internal class AndroidWindows(context: Context) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val connection = WindowConnection(app)
    val supported get() = connection.supported
    var settings by mutableStateOf(loadAndroidWindowSettings(app))
        private set
    var status by mutableStateOf(idle())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var tile by mutableStateOf<AndroidTile?>(null)
        private set
    val active get() = tile != null
    var live by mutableStateOf(false)
        private set
    private var method: AndroidMethod? = null
    private var events: WindowEvents? = null
    private var binder: IBinder? = null
    private var mounted = false
    private var target: Target? = null
    private var sent: Target? = null
    private val timeout = Runnable { fail("SERVICE_TIMEOUT") }
    private val releaseIdle = Runnable { if (!active) disconnect() }

    private fun idle() = if (settings.enabled && supported) AndroidStatus.Idle else AndroidStatus.Off

    fun update(value: AndroidWindowSettings) {
        if (value == settings) return
        val reset = settings.releasesWindow(value)
        settings = value
        value.save(app)
        if (reset) {
            tile = null
            disconnect()
        } else if (status == AndroidStatus.Off) status = idle()
    }

    fun restart() {
        tile = null
        disconnect()
        if (idle() != AndroidStatus.Off) connect()
    }

    fun open(pageId: String, kind: HyprWindow, component: ComponentName, label: String): Boolean {
        if (idle() == AndroidStatus.Off || active || pageId.isBlank() || component.packageName == app.packageName) return false
        main.removeCallbacks(releaseIdle)
        tile = AndroidTile(pageId, kind, component, label)
        error = null
        if (events == null) connect()
        return true
    }

    fun close(owner: AndroidTile) {
        if (owner !== tile) return
        tile = null
        disconnect()
    }

    fun dropPage(id: String) {
        tile?.takeIf { it.pageId == id }?.let(::close)
    }

    fun retry(owner: AndroidTile) {
        if (tile !== owner || status != AndroidStatus.Failed) return
        close(owner)
        open(owner.pageId, owner.kind, owner.component, owner.label)
    }

    private fun connect() {
        status = AndroidStatus.Connecting
        val listener = WindowEvents(main, ::receive)
        events = listener
        connection.connect(settings.method, { selected, service ->
            if (events === listener) {
                binder = service
                method = selected
                watch()
                send(Wire.HELLO)
            }
        }, { code -> if (events === listener) fail(Wire.diagnostic(code, "CONNECTION_FAILED")) })
    }

    private fun receive(listener: WindowEvents, code: Int, detail: String?) {
        if (events !== listener) return
        main.removeCallbacks(timeout)
        when (code) {
            Wire.READY -> {
                status = if (method == AndroidMethod.Root) AndroidStatus.Root else AndroidStatus.Shizuku
                if (active) sync() else main.postDelayed(releaseIdle, 20_000)
            }
            Wire.SHOWN -> live = true
            Wire.WARNING -> error = detail ?: "FULLSCREEN_UNAVAILABLE"
            Wire.CLOSED -> if (detail != null) fail(detail) else {
                tile = null
                disconnect()
            }
        }
    }

    private fun watch() {
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, 12_000)
    }

    private fun send(code: Int, payload: Parcel.() -> Unit = {}) {
        val service = binder ?: return
        val callback = events ?: return
        if (!Wire.send(service, code) { writeStrongBinder(callback); payload() }) fail("SERVICE_LOST")
    }

    private fun fail(code: String) {
        HomeDiagnostics.record(RecoveryEvent.DISPLAY_ERROR)
        disconnect()
        status = AndroidStatus.Failed
        error = code
    }

    private fun disconnect() {
        main.removeCallbacks(timeout)
        main.removeCallbacks(releaseIdle)
        val old = binder
        val callback = events
        events = null
        binder = null
        mounted = false
        sent = null
        target = null
        live = false
        method = null
        if (old != null && callback != null) Wire.send(old, Wire.CLOSE) { writeStrongBinder(callback) }
        connection.disconnect()
        status = idle()
        error = null
    }

    fun show(owner: AndroidTile, view: Any, surface: Surface, size: AndroidRaster) {
        if (tile !== owner || !surface.isValid) return
        target = Target(view, surface, size)
        sync()
    }

    fun hide(owner: AndroidTile, view: Any) {
        if (tile !== owner || target?.view !== view) return
        target = null
        if (sent != null) {
            sent = null
            HomeDiagnostics.record(RecoveryEvent.DISPLAY_HIDE)
            send(Wire.PAUSE)
        }
    }

    private fun sync() {
        val owner = tile ?: return
        if (status != AndroidStatus.Root && status != AndroidStatus.Shizuku) return
        val next = target ?: return
        val previous = sent
        if (next == previous || !next.surface.isValid) return
        sent = next
        if (previous?.surface === next.surface) {
            send(Wire.RESIZE) { Wire.writeRaster(this, next.size) }
            return
        }
        HomeDiagnostics.record(RecoveryEvent.DISPLAY_SHOW)
        val code = if (mounted) Wire.ATTACH else Wire.OPEN
        mounted = true
        watch()
        send(code) {
            if (code == Wire.OPEN) owner.component.writeToParcel(this, 0)
            Wire.writeRaster(this, next.size)
            next.surface.writeToParcel(this, 0)
        }
    }

    fun motion(owner: AndroidTile, view: Any, event: MotionEvent, width: Int, height: Int): Boolean {
        val output = sent?.takeIf { it.view === view } ?: return false
        if (tile !== owner || !live) return false
        val mapped = tileMotion(event, width, height, output.size.width, output.size.height) ?: return false
        try {
            send(Wire.MOTION) { mapped.writeToParcel(this, 0) }
        } finally {
            mapped.recycle()
        }
        return true
    }

    fun cancel(owner: AndroidTile, view: Any) {
        if (tile === owner && sent?.view === view) send(Wire.CANCEL)
    }

    fun back(owner: AndroidTile) {
        if (tile === owner && live && sent != null) send(Wire.BACK)
    }

    fun fullscreen(owner: AndroidTile) {
        if (tile === owner && live) {
            error = null
            watch()
            send(Wire.RESTORE)
        }
    }

    fun dismissError() {
        if (live) error = null
    }
}
