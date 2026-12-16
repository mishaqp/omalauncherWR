package dev.omalauncher.ui

import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.wayland.Keys
import dev.omalauncher.wayland.Surface
import dev.omalauncher.wayland.SurfaceHit
import dev.omalauncher.wayland.WaylandServer
import dev.omalauncher.wayland.WindowManagerHooks
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.HyprWindow
import kotlin.math.abs

class WindowManager internal constructor(private val post: (Runnable) -> Unit) : WindowManagerHooks {
    constructor() : this(Handler(Looper.getMainLooper())::post)

    lateinit var server: WaylandServer

    var focused by mutableStateOf<XdgToplevel?>(null)
        private set

    val appWindows = mutableStateListOf<XdgToplevel>()

    var tile by mutableStateOf<LinuxTile?>(null)
        private set

    private val tasks = HashMap<XdgToplevel, WindowHost>()
    internal var leavingHost: (XdgToplevel) -> Unit = {}

    private val sizes = HashMap<XdgToplevel, Pair<Int, Int>>()

    var openAppWindow: (handle: String) -> Unit = {}

    var claim: (XdgToplevel) -> Boolean = { false }

    var release: (XdgToplevel) -> Unit = {}

    var created: (XdgToplevel) -> Unit = {}

    var focusGained: (XdgToplevel) -> Unit = {}

    private val embedded = HashSet<XdgToplevel>()

    /**
     * Handles tie Recents cards to windows. Cards outlive this process, so handles
     * carry a per-process session prefix: a stale card must never resolve to a
     * different window that happens to reuse its number after a restart.
     */
    private val handles = HashMap<String, XdgToplevel>()
    private val session = System.currentTimeMillis().toString(36)
    private var nextHandle = 1

    @MainThread
    fun windowByHandle(handle: String?) = handle?.let(handles::get)

    @MainThread
    fun handleOf(window: XdgToplevel) = handles.entries.firstOrNull { it.value === window }?.key

    @MainThread
    internal fun claimActivity(handle: String?, finish: () -> Unit): WindowHost? {
        val window = windowByHandle(handle)?.takeUnless { it.surface.destroyed } ?: return null
        tasks.remove(window)?.retire()
        return WindowHost(window, finish).also { tasks[window] = it }
    }

    @MainThread
    internal fun destroyActivity(host: WindowHost, finishing: Boolean) {
        val window = host.window
        if (tasks[window] !== host) return
        tasks.remove(window)
        host.retire()
        if (finishing && !window.surface.destroyed) close(window)
    }

    private fun releaseHost(window: XdgToplevel) {
        if (focused === window) {
            leavingHost(window)
            focus(null)
        }
        sizes.remove(window)
        handles.values.remove(window)
        tasks.remove(window)?.retire(finish = true)
        tile?.takeIf { it.window === window }?.let {
            it.retire()
            tile = null
        }
    }

    @MainThread
    fun embed(window: XdgToplevel, pageId: String) = embed(window, pageId, HyprWindow.Music)

    @MainThread
    fun embed(window: XdgToplevel, pageId: String, kind: HyprWindow): Boolean {
        if (tile != null || pageId.isBlank() || window !in appWindows || window.surface.destroyed ||
            handleOf(window) == null || window.appId.startsWith(dev.omalauncher.ui.home.TerminalTiles.APP_ID_PREFIX)
        ) return false
        releaseHost(window)
        tile = LinuxTile(pageId, window, kind)
        return true
    }

    @MainThread
    internal fun transfer(owner: LinuxTile, pageId: String, kind: HyprWindow): Boolean {
        if (owner !== tile || pageId.isBlank() || owner.pageId == pageId || owner.window.surface.destroyed) return false
        releaseHost(owner.window)
        tile = owner.moved(pageId, kind)
        return true
    }

    private fun newHandle(window: XdgToplevel) = "$session-${nextHandle++}".also { handles[it] = window }

    @MainThread
    internal fun reopen(handle: String) {
        val window = handles[handle]?.takeUnless { it.surface.destroyed } ?: return
        val replacement = newHandle(window)
        try {
            openAppWindow(replacement)
        } catch (_: RuntimeException) {
            handles.remove(replacement)
            return
        }
        handles.remove(handle)
        tasks.remove(window)?.retire(finish = true)
    }

    @MainThread
    fun restore(owner: LinuxTile): Boolean {
        if (owner !== tile) return false
        val window = owner.window
        releaseHost(window)
        if (window.surface.destroyed || window !in appWindows) return false
        val handle = newHandle(window)
        return try {
            openAppWindow(handle)
            true
        } catch (_: RuntimeException) {
            handles.remove(handle)
            tile = owner.moved(owner.pageId, owner.kind)
            false
        }
    }

    val scale get() = server.output.scale

    override fun toplevelCreated(toplevel: XdgToplevel) {
        post {
            if (toplevel.surface.destroyed || toplevel in appWindows || toplevel in embedded) return@post
            created(toplevel)
            if (claim(toplevel)) {
                embedded += toplevel
                return@post
            }
            appWindows += toplevel
            openAppWindow(newHandle(toplevel))
        }
    }

    override fun toplevelDestroyed(toplevel: XdgToplevel) {
        post {
            if (embedded.remove(toplevel)) release(toplevel)
            appWindows -= toplevel
            sizes.remove(toplevel)
            releaseHost(toplevel)
        }
    }

    @MainThread
    fun applyAppLayout(
        window: XdgToplevel,
        width: Int,
        height: Int,
    ) {
        if (width <= 0 || height <= 0 || window.surface.destroyed) return
        val first = sizes.put(window, width to height) == null
        synchronized(server) { configure(window, force = first) }
    }

    fun close(window: XdgToplevel) = synchronized(server) { window.close() }

    @MainThread
    fun focus(toplevel: XdgToplevel?) {
        val previous = focused
        focused = toplevel
        synchronized(server) {
            server.input.setKeyboardFocus(toplevel?.surface)
            listOfNotNull(previous, toplevel).distinct().forEach { configure(it) }
        }
        toplevel?.let(focusGained)
    }

    /** Ctrl+= and Ctrl+- are foot's font-increase and font-decrease. */
    @MainThread
    fun zoom(
        window: XdgToplevel,
        steps: Int,
    ) {
        if (window !== focused || steps == 0) return
        val code = if (steps > 0) Keys.KEY_EQUAL else Keys.KEY_MINUS
        server.postInput {
            key(Keys.KEY_LEFTCTRL, true)
            repeat(abs(steps)) {
                key(code, true)
                key(code, false)
            }
            key(Keys.KEY_LEFTCTRL, false)
        }
    }

    private fun configure(window: XdgToplevel, force: Boolean = false) {
        if (window.surface.destroyed || window.xdg.toplevel !== window) return
        val (w, h) = sizes[window] ?: return
        window.configure((w / scale).coerceAtLeast(1), (h / scale).coerceAtLeast(1), window === focused, force)
    }

    fun pointerMove(hit: SurfaceHit?) = server.postInput { pointerMotion(hit?.surface, hit?.x ?: 0f, hit?.y ?: 0f) }

    fun pointerButton(
        button: Int,
        pressed: Boolean,
    ) = server.postInput { pointerButton(button, pressed) }

    fun click(
        hit: SurfaceHit,
        button: Int,
    ) = server.postInput {
        pointerMotion(hit.surface, hit.x, hit.y)
        pointerButton(button, true)
        pointerButton(button, false)
    }

    fun scroll(
        dx: Float,
        dy: Float,
        source: Int,
        steps: Int = 0,
    ) = server.postInput { pointerAxis(dx, dy, source, steps) }

    fun wantsTouch(surface: Surface) = synchronized(server) { server.input.wantsTouch(surface) }

    fun touchDown(
        hit: SurfaceHit,
        id: Int,
    ) = server.postInput { touchDown(hit.surface, id, hit.x, hit.y) }

    fun touchMotion(
        id: Int,
        x: Float,
        y: Float,
    ) = server.postInput { touchMotion(id, x, y) }

    fun touchUp(id: Int) = server.postInput { touchUp(id) }

    fun onTextCursorRow(hit: SurfaceHit) =
        synchronized(server) {
            val (_, y, _, height) = server.input.textCursor(hit.surface) ?: return@synchronized false
            hit.y >= y && hit.y < y + height
        }

    fun scrollStop() = server.postInput { pointerAxisStop() }

    private fun dismissPopups(window: XdgToplevel) =
        synchronized(server) {
            server.popups.filter { server.toplevelOf(it.surface) === window }.asReversed().forEach { it.dismiss() }
        }

    @MainThread
    fun onPress(
        window: XdgToplevel,
        hit: SurfaceHit?,
    ): Boolean {
        if (window.renderer?.hasPopups == true && hit?.inPopup != true) {
            dismissPopups(window)
            return false
        }
        if (window !== focused) focus(window)
        return hit != null
    }
}
