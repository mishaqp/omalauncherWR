package dev.omalauncher.androidwindow

import android.content.ComponentName
import android.content.Context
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
import dev.omalauncher.HomeDiagnostics
import dev.omalauncher.RecoveryEvent
import dev.omalauncher.androidwindow.WindowProtocol as Wire
import dev.omalauncher.widgets.HyprWindow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

internal enum class AndroidStatus { Off, Idle, Connecting, Root, Shizuku, Failed }

internal class AndroidTile(
    pageId: String,
    kind: HyprWindow,
    val component: ComponentName,
    val label: String,
    val recent: RecentWindow?,
    val channel: Int,
) {
    class Placement(val pageId: String, val kind: HyprWindow)

    var placement by mutableStateOf(Placement(pageId, kind))
        private set
    val pageId get() = placement.pageId
    val kind get() = placement.kind

    fun place(pageId: String, kind: HyprWindow) {
        placement = Placement(pageId, kind)
    }

    var live by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var afterReturn by mutableStateOf<(() -> Unit)?>(null)
    val returning get() = afterReturn != null
}

internal class AndroidSlots {
    var tiles by mutableStateOf<List<AndroidTile>>(emptyList())
        private set

    fun at(pageId: String, kind: HyprWindow?) = tiles.firstOrNull { it.pageId == pageId && it.kind == kind }

    fun canPlace(pageId: String, kind: HyprWindow, taskId: Int?): Boolean {
        if (pageId.isBlank() || (tiles.size >= Wire.MAX_WINDOWS && at(pageId, kind) == null)) return false
        return taskId == null || (taskId > 0 && tiles.none { it.recent?.taskId == taskId })
    }

    fun add(tile: AndroidTile) {
        check(at(tile.pageId, tile.kind) == null && canPlace(tile.pageId, tile.kind, tile.recent?.taskId))
        tiles = tiles + tile
    }

    fun requestReturn(tile: AndroidTile, confirmed: () -> Unit): Boolean {
        if (tile !in tiles || tile.returning) return false
        tile.afterReturn = confirmed
        return true
    }

    fun refuseReturn(tile: AndroidTile) {
        tile.afterReturn = null
    }

    fun remove(tile: AndroidTile, returned: Boolean = false) {
        if (tile !in tiles) return
        val confirmed = tile.afterReturn
        tile.afterReturn = null
        tiles = tiles - tile
        if (returned) confirmed?.invoke()
    }

    fun transfer(tile: AndroidTile, pageId: String, kind: HyprWindow): Boolean {
        if (tile !in tiles || tile.returning || pageId.isBlank() || pageId == tile.pageId || at(pageId, kind) != null) return false
        tile.place(pageId, kind)
        return true
    }

    fun move(tile: AndroidTile, to: HyprWindow): Boolean {
        if (tile !in tiles || tile.returning || tile.kind == to) return false
        val other = at(tile.pageId, to)
        if (other?.returning == true) return false
        other?.place(tile.pageId, tile.kind)
        tile.place(tile.pageId, to)
        return true
    }
}

private data class Reply(
    val code: Int,
    val channel: Int,
    val detail: String?,
    val items: List<RecentWindow>? = null,
    val task: Int = 0,
    val preview: ByteArray? = null,
    val token: IBinder? = null,
)

private class WindowEvents(
    private val main: Handler,
    private val report: (WindowEvents, Reply) -> Unit,
) : Binder() {
    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (code !in Wire.READY..Wire.UPDATE_FAILED) return super.onTransact(code, data, reply, flags)
        val sender = getCallingUid()
        if (sender != 0 && sender != 2000) return false
        data.enforceInterface(Wire.NAME)
        val channel = data.readInt()
        val detail = data.readString()?.let { Wire.diagnostic(it, "SERVICE_ERROR") }
        val value = when (code) {
            Wire.SHOWN -> Reply(code, channel, detail, token = data.readStrongBinder())
            Wire.RECENTS -> {
                val count = data.readInt()
                if (count !in 0..Wire.MAX_RECENTS) return false
                Reply(code, channel, detail, List(count) { Wire.readRecent(data) })
            }
            Wire.PREVIEW -> Reply(code, channel, detail, task = data.readInt(),
                preview = data.createByteArray()?.takeIf { it.size <= Wire.MAX_PREVIEW })
            else -> Reply(code, channel, detail)
        }
        main.post { report(this, value) }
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
    private val slots = AndroidSlots()
    val tiles get() = slots.tiles
    val active get() = tiles.isNotEmpty()
    fun tile(pageId: String, kind: HyprWindow?) = slots.at(pageId, kind)

    var recents by mutableStateOf<List<RecentWindow>?>(null)
        private set
    var recentError by mutableStateOf<String?>(null)
        private set
    private var sequence = 0
    private var listing = 0
    private val previews = mutableMapOf<Int, CompletableDeferred<ByteArray?>>()
    private val previewLimit = Semaphore(2)
    private val sessions = mutableMapOf<Int, Session>()
    private val pendingReturns = linkedMapOf<RecentWindow, IBinder>()
    private val recovering = mutableMapOf<Int, RecentWindow>()
    private val busy get() = listing != 0 || sessions.values.any { it.mounted || it.owner.returning || it.owner.error == null }
    private var method: AndroidMethod? = null
    private var events: WindowEvents? = null
    private var binder: IBinder? = null
    private val timeout = Runnable { fail("SERVICE_TIMEOUT") }
    private val releaseIdle = Runnable { if (!busy) disconnect() }
    private val listTimeout = Runnable {
        if (listing != 0 && recents == null) {
            recentError = "RECENTS_TIMEOUT"
            recents = emptyList()
        }
    }

    private fun idle() = if (settings.enabled && supported) AndroidStatus.Idle else AndroidStatus.Off
    private fun ready() = status == AndroidStatus.Root || status == AndroidStatus.Shizuku
    private fun nextId(): Int {
        do { sequence = if (sequence == Int.MAX_VALUE) 1 else sequence + 1 }
        while (sequence in sessions || sequence in recovering || sequence == listing)
        return sequence
    }

    fun update(value: AndroidWindowSettings) {
        if (value == settings) return
        val previous = settings
        val reset = previous.releasesWindow(value)
        fun apply() {
            if (previous != settings || reset && active) return
            settings = value
            value.save(app)
            if (reset) {
                clearRecents()
                disconnect()
            } else if (status == AndroidStatus.Off) status = idle()
        }
        if (reset) restoreBefore(tiles, ::apply) else apply()
    }

    fun restart() {
        restoreBefore(tiles) {
            if (!active) {
                clearRecents()
                disconnect()
                if (idle() != AndroidStatus.Off) connect()
            }
        }
    }

    fun open(pageId: String, kind: HyprWindow, component: ComponentName, label: String): Boolean =
        place(pageId, kind, component, label, null)

    fun take(pageId: String, kind: HyprWindow, entry: RecentWindow, label: String): Boolean {
        if (entry !in recents.orEmpty()) return false
        return place(pageId, kind, entry.component, label, entry)
    }

    fun canPlace(pageId: String, kind: HyprWindow, component: ComponentName, recent: RecentWindow?): Boolean {
        if (idle() == AndroidStatus.Off || component.packageName == app.packageName) return false
        if (!slots.canPlace(pageId, kind, recent?.taskId)) {
            error = if (recent != null && tiles.any { it.recent?.taskId == recent.taskId }) "TASK_IN_USE" else "WINDOW_LIMIT"
            return false
        }
        return true
    }

    private fun place(pageId: String, kind: HyprWindow, component: ComponentName, label: String, recent: RecentWindow?): Boolean {
        if (tile(pageId, kind) != null || !canPlace(pageId, kind, component, recent)) return false
        val owner = AndroidTile(pageId, kind, component, label, recent, nextId())
        slots.add(owner)
        sessions[owner.channel] = Session(owner)
        ensureConnection()
        return true
    }

    fun move(owner: AndroidTile, to: HyprWindow): Boolean = slots.move(owner, to)

    fun transfer(owner: AndroidTile, pageId: String, kind: HyprWindow): Boolean {
        val session = session(owner) ?: return false
        if (!slots.transfer(owner, pageId, kind)) return false
        session.target?.view?.let {
            cancel(owner, it)
            hide(owner, it)
        }
        return true
    }

    fun restore(owner: AndroidTile) = requestReturn(owner, onTop = false) {}

    fun restoreBefore(owners: List<AndroidTile>, confirmed: () -> Unit) {
        if (owners.isEmpty()) return confirmed()
        if (owners.any { it.returning || session(it) == null }) return
        var remaining = owners.size
        owners.forEach { tile ->
            requestReturn(tile, onTop = false) { if (--remaining == 0) confirmed() }
        }
    }

    private fun requestReturn(owner: AndroidTile, onTop: Boolean, confirmed: () -> Unit) {
        val session = session(owner) ?: return
        if (!slots.requestReturn(owner, confirmed)) return
        if (!session.mounted) {
            val entry = owner.recent
            if (entry == null || entry !in pendingReturns) return release(owner, returned = true)
            session.watch()
            ensureConnection()
            if (ready()) recover(entry, pendingReturns.getValue(entry))
            return
        }
        if (error == owner.error) error = null
        owner.error = null
        session.watch()
        send(if (onTop) Wire.RESTORE else Wire.RELEASE, owner.channel)
    }

    fun close(owner: AndroidTile) {
        if (owner.returning) return
        if (session(owner)?.mounted == true) send(Wire.CLOSE, owner.channel)
        release(owner)
    }

    private fun release(owner: AndroidTile, returned: Boolean = false) {
        val session = session(owner) ?: return
        sessions.remove(owner.channel)
        session.clear()
        slots.remove(owner, returned)
        scheduleIdle()
    }

    fun retry(owner: AndroidTile) {
        val session = session(owner) ?: return
        if (owner.returning || owner.error == null) return
        if (error == owner.error) error = null
        if (session.mounted) {
            owner.error = null
            session.resume()
        } else {
            restoreBefore(listOf(owner)) {
                place(owner.pageId, owner.kind, owner.component, owner.label, owner.recent)
            }
        }
    }

    fun canLaunchNormally(owner: AndroidTile) = session(owner)?.mounted == false && owner.error != null &&
        !owner.returning && owner.recent !in pendingReturns

    fun loadRecents() {
        clearRecents()
        if (idle() == AndroidStatus.Off) {
            recents = emptyList()
            return
        }
        listing = nextId()
        ensureConnection()
        if (ready()) requestList()
    }

    private fun requestList() {
        main.removeCallbacks(listTimeout)
        main.postDelayed(listTimeout, 12_000)
        send(Wire.LIST, listing)
    }

    fun clearRecents() {
        main.removeCallbacks(listTimeout)
        val old = listing
        listing = 0
        recents = null
        recentError = null
        previews.values.toList().forEach { it.complete(null) }
        previews.clear()
        if (old != 0 && ready()) send(Wire.CLEAR_LIST, old)
        scheduleIdle()
    }

    suspend fun thumbnail(entry: RecentWindow): ByteArray? {
        val key = listing
        return previewLimit.withPermit {
            if (key == 0 || key != listing || !ready() || entry !in recents.orEmpty()) return@withPermit null
            val result = previews[entry.taskId] ?: CompletableDeferred<ByteArray?>().also {
                previews[entry.taskId] = it
                send(Wire.THUMBNAIL, key) { writeInt(entry.taskId) }
            }
            try {
                withTimeoutOrNull(4500) { result.await() }
            } finally {
                if (previews[entry.taskId] === result) previews.remove(entry.taskId)
            }
        }
    }

    private fun scheduleIdle() {
        if (!busy && events != null) {
            main.removeCallbacks(releaseIdle)
            main.postDelayed(releaseIdle, 2_500)
        }
    }

    private fun ensureConnection() {
        main.removeCallbacks(releaseIdle)
        error = null
        if (events == null) connect()
    }

    private fun connect(using: AndroidMethod = settings.method, recovery: Boolean = false) {
        status = AndroidStatus.Connecting
        val listener = WindowEvents(main, ::receive)
        events = listener
        connection.connect(using, { selected, service ->
            if (events === listener) {
                binder = service
                method = selected
                main.postDelayed(timeout, 12_000)
                send(Wire.HELLO, 0)
            }
        }, { code -> if (events === listener) fail(Wire.diagnostic(code, "CONNECTION_FAILED")) }, recovery)
    }

    private fun recover(entry: RecentWindow, token: IBinder) {
        if (entry in recovering.values) return
        val channel = nextId()
        recovering[channel] = entry
        send(Wire.RECOVER, channel) {
            Wire.writeRecent(this, entry)
            writeStrongBinder(token)
        }
    }

    private fun receive(listener: WindowEvents, reply: Reply) {
        if (events !== listener) return
        val recovery = recovering.remove(reply.channel)
        if (recovery != null) {
            val waiting = sessions.values.firstOrNull { !it.mounted && it.owner.recent == recovery && it.owner.returning }
            if (reply.code == Wire.RECOVERED) {
                pendingReturns.remove(recovery)
                if (waiting != null) release(waiting.owner, returned = true)
            } else {
                val reason = reply.detail ?: "TASK_RECOVER"
                error = reason
                waiting?.warning(reason)
            }
            return
        }
        when (reply.code) {
            Wire.READY -> {
                main.removeCallbacks(timeout)
                status = if (method == AndroidMethod.Root) AndroidStatus.Root else AndroidStatus.Shizuku
                for ((entry, token) in pendingReturns.toMap()) {
                    recover(entry, token)
                    if (events !== listener) return
                }
                if (listing != 0) requestList()
                sessions.values.toList().forEach { it.sync() }
                if (!busy) main.postDelayed(releaseIdle, if (active) 2_500 else 20_000)
            }
            Wire.RECENTS -> if (listing == reply.channel) {
                main.removeCallbacks(listTimeout)
                recentError = reply.detail
                recents = reply.items.orEmpty()
            }
            Wire.PREVIEW -> if (listing == reply.channel) previews.remove(reply.task)?.complete(reply.preview)
            else -> sessions[reply.channel]?.receive(reply)
        }
    }

    private fun send(code: Int, channel: Int, payload: Parcel.() -> Unit = {}) {
        val service = binder ?: return
        val callback = events ?: return
        if (!Wire.send(service, code) { writeStrongBinder(callback); writeInt(channel); payload() }) fail("SERVICE_LOST")
    }

    private fun fail(code: String) {
        HomeDiagnostics.record(RecoveryEvent.DISPLAY_ERROR)
        val previous = method
        val recover = sessions.values.filter { it.mayBeHidden && it.recoveryToken != null && it.owner.recent != null }
        for (session in recover) {
            pendingReturns[checkNotNull(session.owner.recent)] = checkNotNull(session.recoveryToken)
            if (pendingReturns.size > Wire.MAX_WINDOWS) pendingReturns.remove(pendingReturns.keys.first())
        }
        disconnect()
        status = AndroidStatus.Failed
        error = code
        if (listing != 0) {
            main.removeCallbacks(listTimeout)
            recentError = code
            recents = emptyList()
            previews.values.toList().forEach { it.complete(null) }
            previews.clear()
        }
        sessions.values.forEach {
            slots.refuseReturn(it.owner)
            it.clear()
            it.mounted = false
            it.owner.error = code
        }
        if (previous != null && recover.isNotEmpty() && settings.enabled) {
            main.postDelayed({
                if (status == AndroidStatus.Failed && pendingReturns.isNotEmpty() && settings.enabled) {
                    connect(previous, recovery = true)
                }
            }, 350)
        }
    }

    private fun disconnect() {
        main.removeCallbacks(timeout)
        main.removeCallbacks(releaseIdle)
        recovering.clear()
        events = null
        binder = null
        method = null
        connection.disconnect()
        status = idle()
        error = null
    }

    private fun session(owner: AndroidTile) = sessions[owner.channel]?.takeIf { it.owner === owner }

    fun show(owner: AndroidTile, view: Any, surface: Surface, size: AndroidRaster) {
        val session = session(owner) ?: return
        if (!surface.isValid) return
        session.target = Target(view, surface, size)
        session.sync()
    }

    fun hide(owner: AndroidTile, view: Any) {
        val session = session(owner) ?: return
        if (session.target?.view !== view) return
        session.target = null
        if (session.sent != null) {
            session.sent = null
            session.mayBeHidden = true
            HomeDiagnostics.record(RecoveryEvent.DISPLAY_HIDE)
            send(Wire.PAUSE, owner.channel)
        }
    }

    fun motion(owner: AndroidTile, view: Any, event: MotionEvent, width: Int, height: Int): Boolean {
        val output = session(owner)?.sent?.takeIf { it.view === view } ?: return false
        if (!owner.live || owner.returning) return false
        val mapped = tileMotion(event, width, height, output.size.width, output.size.height) ?: return false
        try {
            send(Wire.MOTION, owner.channel) { mapped.writeToParcel(this, 0) }
        } finally {
            mapped.recycle()
        }
        return true
    }

    fun cancel(owner: AndroidTile, view: Any) {
        if (session(owner)?.sent?.view === view) send(Wire.CANCEL, owner.channel)
    }

    fun back(owner: AndroidTile) {
        if (owner.live && !owner.returning && session(owner)?.sent != null) send(Wire.BACK, owner.channel)
    }

    fun fullscreen(owner: AndroidTile) {
        if (owner.live) requestReturn(owner, onTop = true) {}
    }

    private inner class Session(val owner: AndroidTile) {
        var mounted = false
        var mayBeHidden = false
        var recoveryToken: IBinder? = null
        var target: Target? = null
        var sent: Target? = null
        private var retryAttach = false
        val channel get() = owner.channel
        private val deadline = Runnable {
            if (sessions[channel] === this) {
                warning("WINDOW_TIMEOUT")
            }
        }

        fun warning(reason: String) {
            main.removeCallbacks(deadline)
            slots.refuseReturn(owner)
            HomeDiagnostics.record(RecoveryEvent.DISPLAY_ERROR)
            owner.error = reason
            error = reason
            scheduleIdle()
        }

        fun resume() {
            if (retryAttach) sent = null
            sync()
        }

        private fun failed(reason: String) {
            slots.refuseReturn(owner)
            clear()
            mounted = false
            HomeDiagnostics.record(RecoveryEvent.DISPLAY_ERROR)
            owner.error = reason
            scheduleIdle()
        }

        fun watch() {
            main.removeCallbacks(deadline)
            main.postDelayed(deadline, 12_000)
        }

        fun clear() {
            main.removeCallbacks(deadline)
            sent = null
            target = null
            owner.live = false
            recoveryToken = null
            mayBeHidden = false
        }

        fun receive(reply: Reply) {
            if (!mounted) return
            if (!owner.returning || reply.code != Wire.SHOWN && reply.code != Wire.UPDATE_FAILED) main.removeCallbacks(deadline)
            when (reply.code) {
                Wire.SHOWN -> {
                    retryAttach = false
                    owner.live = true
                    recoveryToken = reply.token
                    if (sent != null) mayBeHidden = false
                }
                Wire.WARNING -> warning(reply.detail ?: "FULLSCREEN_UNAVAILABLE")
                Wire.UPDATE_FAILED -> {
                    retryAttach = true
                    if (!owner.returning) warning(reply.detail ?: "DISPLAY_FAILED")
                }
                Wire.RETURNED -> release(owner, returned = true)
                Wire.CLOSED -> if (reply.detail == null) release(owner)
                else failed(reply.detail)
            }
        }

        fun sync() {
            if (!ready() || owner.returning || owner.error != null) return
            val next = target ?: return
            val previous = sent
            if (next == previous || !next.surface.isValid) return
            sent = next
            if (previous?.surface === next.surface) {
                send(Wire.RESIZE, channel) { Wire.writeRaster(this, next.size) }
                return
            }
            HomeDiagnostics.record(RecoveryEvent.DISPLAY_SHOW)
            val code = if (mounted) Wire.ATTACH else Wire.OPEN
            mounted = true
            watch()
            send(code, channel) {
                if (code == Wire.OPEN) {
                    owner.component.writeToParcel(this, 0)
                    val recent = owner.recent
                    writeInt(recent?.taskId ?: 0)
                    if (recent != null) writeInt(recent.uid)
                }
                Wire.writeRaster(this, next.size)
                next.surface.writeToParcel(this, 0)
            }
        }
    }
}
