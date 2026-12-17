package dev.omalauncher.androidwindow

import android.content.ComponentName
import android.content.Context
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import dev.omalauncher.BuildConfig
import dev.omalauncher.androidwindow.WindowProtocol as Wire
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal open class WindowEndpoint(private val context: Context) : Binder() {
    private val trustedUid = context.packageManager.getApplicationInfo(BuildConfig.APPLICATION_ID, 0).uid
    private val thread = HandlerThread("oml-window").apply { start() }
    private val worker = Handler(thread.looper)
    private val disposed = AtomicBoolean()
    private val stopped = CountDownLatch(1)
    private var client: IBinder? = null
    private val sessions = mutableMapOf<Int, DisplaySession>()
    private val death = IBinder.DeathRecipient { dispose() }
    private val snapshots = ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue(3))
    private val tasks by lazy { RecentTasks(context) }
    private var listing = 0
    private var offered = emptyMap<Int, RecentWindow>()

    private fun diagnostic(code: String, e: Throwable) {
        Log.w("WindowEndpoint", "$code ${(e.cause ?: e).javaClass.name}")
    }

    private fun report(code: Int, channel: Int, detail: String? = null, payload: Parcel.() -> Unit = {}) {
        val receiver = client ?: return
        val sent = Wire.send(receiver, code) { writeInt(channel); writeString(detail); payload() }
        if (!sent && (code != Wire.PREVIEW || !receiver.isBinderAlive)) dispose()
    }

    fun dispose() {
        if (disposed.compareAndSet(false, true)) {
            worker.post {
                runCatching { client?.unlinkToDeath(death, 0) }.onFailure { diagnostic("UNLINK", it) }
                client = null
                snapshots.shutdownNow()
                try {
                    sessions.values.toList().forEach { it.finish(null, restore = true) }
                } finally {
                    thread.quitSafely()
                    stopped.countDown()
                }
            }
        }
        if (Looper.myLooper() !== thread.looper) stopped.await(1500, TimeUnit.MILLISECONDS)
    }

    private fun failed(channel: Int, code: String) {
        val session = sessions[channel]
        when {
            channel == 0 -> dispose()
            session == null -> report(Wire.CLOSED, channel, code)
            session.opened -> report(Wire.UPDATE_FAILED, channel, code)
            else -> session.finish(code, restore = true)
        }
    }

    private fun submit(channel: Int, cleanup: () -> Unit = {}, job: () -> Unit) {
        if (!worker.post {
                try {
                    if (!disposed.get()) job()
                } catch (e: Exception) {
                    diagnostic("SESSION", e)
                    failed(channel, Wire.diagnostic(e.message, "DISPLAY_FAILED"))
                } catch (e: LinkageError) {
                    diagnostic("API", e)
                    failed(channel, "API_UNAVAILABLE")
                } finally {
                    cleanup()
                }
            }) cleanup()
    }

    private fun bind(receiver: IBinder) {
        if (client != null) return
        receiver.linkToDeath(death, 0)
        client = receiver
        report(Wire.READY, 0)
    }

    private fun resetListing(channel: Int) {
        listing = channel
        offered = emptyMap()
        snapshots.queue.clear()
    }

    private fun <T> query(channel: Int, read: () -> T?, reply: (T?) -> Unit) {
        try {
            snapshots.execute {
                val data = runCatching { read() }.onFailure { diagnostic("RECENTS", it) }.getOrNull()
                submit(channel) { if (channel == listing) reply(data) }
            }
        } catch (_: RejectedExecutionException) {
            reply(null)
        }
    }

    private fun list(channel: Int) {
        resetListing(channel)
        query(channel, { tasks.list() }) { entries ->
            offered = entries.orEmpty().filterNot { inUse(it.taskId) }.associateBy { it.taskId }
            report(Wire.RECENTS, channel, if (entries == null) "RECENTS_UNAVAILABLE" else null) {
                writeInt(offered.size)
                offered.values.forEach { Wire.writeRecent(this, it) }
            }
        }
    }

    private fun thumbnail(channel: Int, task: Int) {
        if (channel != listing) return
        val entry = offered[task] ?: return
        query(channel, { tasks.thumbnail(entry) }) { bytes ->
            report(Wire.PREVIEW, channel) {
                writeInt(task)
                writeByteArray(bytes?.takeIf { it.size <= Wire.MAX_PREVIEW && !inUse(task) })
            }
        }
    }

    private fun inUse(task: Int) = sessions.values.any { it.taskId == task }

    private inner class DisplaySession(val channel: Int) {
        private var display: WindowDisplay? = null
        val taskId get() = display?.taskId
        private var input: WindowInput? = null
        private var target: Surface? = null
        private var size: AndroidRaster? = null
        var opened = false
            private set

        fun finish(reason: String?, restore: Boolean, returned: Boolean = false) {
            if (sessions[channel] !== this) return
            sessions.remove(channel)
            val old = display
            display = null
            runCatching { input?.cancel() }.onFailure { diagnostic("CANCEL", it) }
            input = null
            runCatching { old?.close(restore) }.onFailure { diagnostic("RELEASE", it) }
            target?.release()
            target = null
            size = null
            report(if (returned) Wire.RETURNED else Wire.CLOSED, channel, reason)
        }

        fun show(component: ComponentName?, recent: RecentWindow?, surface: Surface, raster: AndroidRaster) {
            if (!surface.isValid) error("SURFACE_INVALID")
            if (component != null) {
                check(display == null) { "ALREADY_OPEN" }
                val current = WindowDisplay(context, ::shown) { reason ->
                    submit(channel) { finish(reason, restore = true) }
                }
                display = current
                current.open(component, surface, raster.width, raster.height, raster.dpi, raster.refresh, recent) { id ->
                    input = WindowInput(context, id)
                }
                opened = true
                size = raster
            } else {
                val current = display ?: error("WINDOW_GONE")
                input?.cancel()
                resize(raster)
                current.surface(surface)
            }
            target?.release()
            target = surface
            if (display?.taskId != null) shown()
        }

        private fun shown() {
            if (sessions[channel] === this && display != null) {
                report(Wire.SHOWN, channel) { writeStrongBinder(display?.recoveryToken) }
            }
        }

        fun resize(raster: AndroidRaster) {
            val current = display ?: return
            if (size == raster) return
            input?.cancel()
            current.resize(raster.width, raster.height, raster.dpi)
            size = raster
        }

        fun pause() {
            runCatching { input?.cancel() }.onFailure { diagnostic("CANCEL", it) }
            display?.surface(null)
            target?.release()
            target = null
        }

        fun motion(event: MotionEvent) {
            if (target == null) return
            val start = event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_SCROLL
            if (display?.acceptsInput(start) == true) input?.motion(event)
            else input?.cancel()
        }

        fun cancel() = input?.cancel()

        fun back() {
            if (target != null && display?.acceptsInput(true) == true) input?.back()
        }

        fun restore(onTop: Boolean) {
            val current = display ?: return
            runCatching {
                input?.cancel()
                current.returnToPhone(onTop)
            }.onFailure {
                report(Wire.WARNING, channel, if (onTop) "FULLSCREEN_UNAVAILABLE" else "TASK_RESTORE")
                return
            }
            finish(null, restore = false, returned = true)
        }
    }

    private fun recover(channel: Int, entry: RecentWindow, token: IBinder, remaining: Int = 3) {
        if (disposed.get()) return
        if (inUse(entry.taskId)) return report(Wire.WARNING, channel, "TASK_IN_USE")
        val restored = runCatching { recoverReturnedTask(context, entry, token) }
            .onFailure { diagnostic("TASK_RECOVER", it) }.getOrDefault(false)
        if (restored) report(Wire.RECOVERED, channel)
        else if (remaining > 0) worker.postDelayed({ recover(channel, entry, token, remaining - 1) }, 250)
        else report(Wire.WARNING, channel, "TASK_RECOVER")
    }

    private fun Parcel.readRaster() = Wire.raster(readInt(), readInt(), readInt(), readInt())

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code !in Wire.HELLO..Wire.RECOVER) return super.onTransact(code, data, reply, flags)
        if (getCallingUid() != trustedUid || disposed.get()) return false
        data.enforceInterface(Wire.NAME)
        val sender = data.readStrongBinder() ?: return false
        val channel = data.readInt()
        if (code == Wire.HELLO) {
            submit(0) { bind(sender) }
            return true
        }
        if (channel <= 0) return false
        fun owned(cleanup: () -> Unit = {}, block: () -> Unit) {
            submit(channel, cleanup) { if (client == sender) block() }
        }
        when (code) {
            Wire.OPEN, Wire.ATTACH -> {
                val component = if (code == Wire.OPEN) ComponentName.CREATOR.createFromParcel(data) else null
                val task = if (component != null) data.readInt() else 0
                if (task < 0) return false
                val recent = if (component != null && task > 0) RecentWindow(task, component, data.readInt()) else null
                val raster = data.readRaster()
                val surface = Surface.CREATOR.createFromParcel(data)
                var accepted = false
                owned(cleanup = { if (!accepted) surface.release() }) {
                    if (component != null) {
                        if (channel in sessions) return@owned
                        check(sessions.size < Wire.MAX_WINDOWS) { "WINDOW_LIMIT" }
                        check(recent == null || !inUse(recent.taskId)) { "TASK_IN_USE" }
                        sessions[channel] = DisplaySession(channel)
                    }
                    val session = sessions[channel] ?: error("WINDOW_GONE")
                    session.show(component, recent, surface, raster)
                    accepted = true
                }
            }
            Wire.RESIZE -> {
                val raster = data.readRaster()
                owned { sessions[channel]?.resize(raster) }
            }
            Wire.PAUSE -> owned { sessions[channel]?.pause() }
            Wire.MOTION -> {
                val event = MotionEvent.CREATOR.createFromParcel(data)
                owned(cleanup = { event.recycle() }) { sessions[channel]?.motion(event) }
            }
            Wire.CANCEL -> owned { sessions[channel]?.cancel() }
            Wire.BACK -> owned { sessions[channel]?.back() }
            Wire.RESTORE, Wire.RELEASE -> owned { sessions[channel]?.restore(onTop = code == Wire.RESTORE) }
            Wire.CLOSE -> owned { sessions[channel]?.finish(null, restore = false) }
            Wire.RECOVER -> {
                val entry = Wire.readRecent(data)
                val token = data.readStrongBinder() ?: return false
                owned { recover(channel, entry, token) }
            }
            Wire.LIST -> owned { list(channel) }
            Wire.THUMBNAIL -> {
                val task = data.readInt()
                owned { thumbnail(channel, task) }
            }
            Wire.CLEAR_LIST -> owned { if (listing == channel) resetListing(0) }
        }
        return true
    }
}
