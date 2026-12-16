package dev.omalauncher.ui

import android.os.SystemClock
import android.view.Display
import androidx.annotation.MainThread
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.HomeDiagnostics
import dev.omalauncher.RecoveryEvent
import dev.omalauncher.wayland.WaylandServer
import dev.omalauncher.wayland.WindowRenderer
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.HyprWindow

open class WindowHost internal constructor(
    val window: XdgToplevel,
    private var finishTask: (() -> Unit)? = null,
) {
    var valid by mutableStateOf(true)
        private set
    private var current: WindowRenderer? = null
    internal var keyboard: KeyboardSink? = null

    @MainThread
    internal fun acquire(server: WaylandServer, display: () -> Display?): WindowRenderer? {
        if (!valid || window.surface.destroyed) return null
        current?.let(::drop)
        if (this is LinuxTile && draining) return null
        return WindowRenderer(server, window, display = display).also {
            current = it
            window.renderer = it
        }
    }

    internal fun owns(renderer: WindowRenderer?) = valid && renderer != null && current === renderer && window.renderer === renderer

    @MainThread
    internal fun drop(renderer: WindowRenderer) {
        if (current !== renderer) return
        current = null
        if (window.renderer === renderer) window.renderer = null
        if (this is LinuxTile) releaseTexture(renderer) else renderer.release()
    }

    @MainThread
    internal fun retire(finish: Boolean = false) {
        valid = false
        keyboard?.resetWindowInput()
        keyboard = null
        current?.let(::drop)
        val callback = finishTask
        finishTask = null
        if (finish) callback?.invoke()
    }
}

class LinuxTile internal constructor(
    val pageId: String,
    window: XdgToplevel,
    val kind: HyprWindow = HyprWindow.Music,
    private val releasing: MutableState<Boolean> = mutableStateOf(false),
) : WindowHost(window) {
    internal var draining by releasing
        private set

    internal fun moved(page: String, slot: HyprWindow) = LinuxTile(page, window, slot, releasing)

    internal fun releaseTexture(renderer: WindowRenderer) {
        val at = SystemClock.uptimeMillis()
        draining = renderer.releaseTexture {
            draining = false
            HomeDiagnostics.record(RecoveryEvent.LINUX_RELEASED, SystemClock.uptimeMillis() - at)
        }
        if (draining) HomeDiagnostics.record(RecoveryEvent.LINUX_RETIRE)
    }
}
