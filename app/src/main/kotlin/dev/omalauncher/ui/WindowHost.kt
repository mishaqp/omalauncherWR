package dev.omalauncher.ui

import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.wayland.WaylandServer
import dev.omalauncher.wayland.WindowRenderer
import dev.omalauncher.wayland.XdgToplevel

open class WindowHost internal constructor(
    val window: XdgToplevel,
    private var finishTask: (() -> Unit)? = null,
) {
    var valid by mutableStateOf(true)
        private set
    private var current: WindowRenderer? = null
    internal var keyboard: KeyboardSink? = null

    @MainThread
    internal fun acquire(server: WaylandServer): WindowRenderer? {
        if (!valid || window.surface.destroyed) return null
        current?.let(::drop)
        return WindowRenderer(server, window).also {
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
        renderer.release()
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

class LinuxTile internal constructor(val pageId: String, window: XdgToplevel) : WindowHost(window)
