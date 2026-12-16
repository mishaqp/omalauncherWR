package dev.omalauncher.ui.home

import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.terminal.TerminalSession
import dev.omalauncher.ui.Mono
import dev.omalauncher.SettingsPage
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.ui.terminal.NativeTerminalView
import dev.omalauncher.ui.terminal.TerminalColors
import dev.omalauncher.ui.terminal.TerminalFaces
import kotlinx.coroutines.CancellationException

@MainThread
internal class HyprPtys(private val release: (TerminalSession) -> Unit) {
    private val sessions = mutableStateMapOf<String, TerminalSession>()

    operator fun get(id: String) = sessions[id]

    fun open(id: String, allowed: Boolean, create: () -> TerminalSession): TerminalSession? {
        if (!allowed) return null
        return sessions[id] ?: create().also { sessions[id] = it }
    }

    fun end(id: String, expected: TerminalSession? = null) {
        val session = sessions[id] ?: return
        if (expected != null && session !== expected) return
        sessions.remove(id)
        release(session)
        session.close()
    }

    fun closeAll() = sessions.keys.toList().forEach { end(it) }
}

@MainThread
internal class HyprSessions(private val runtime: Runtime) {
    private val main = Handler(Looper.getMainLooper())
    private var input by mutableStateOf<NativeTerminalView?>(null)
    private val views = HashMap<TerminalSession, NativeTerminalView>()
    private val ptys = HyprPtys { session -> views[session]?.let(::unbind) }

    val typing get() = input != null
    val ready get() = runtime.linuxRunning && !runtime.linuxStopped && runtime.bootstrap.isInstalled

    operator fun get(id: String) = ptys[id]

    fun isLive(id: String) = ptys[id]?.let { it.exitCode == null } == true

    fun attach(id: String, session: TerminalSession) {
        check(ptys.open(id, true) { session } === session)
    }

    fun start(id: String, view: NativeTerminalView): Boolean {
        val allowed = ready &&
            view.isAttachedToWindow && view.columns > 0 && view.rows > 0
        return try {
            ptys.open(id, allowed) {
                lateinit var created: TerminalSession
                created = TerminalSession.guest(runtime.proot, null, view.columns, view.rows, view.cellWidth, view.cellHeight) {
                    main.post { ptys.end(id, created) }
                }
                created
            } != null
        } catch (_: Exception) {
            false
        } catch (_: LinkageError) {
            false
        }
    }

    fun end(id: String) = ptys.end(id)

    fun closeAll() = ptys.closeAll()

    fun bind(view: NativeTerminalView, session: TerminalSession) {
        if (view.session === session) return
        unbind(view)
        views[session]?.let(::unbind)
        views[session] = view
        view.session = session
    }

    fun unbind(view: NativeTerminalView) {
        if (input === view) blur()
        view.windowSelection(false)
        view.session?.let { views.remove(it) }
        view.session = null
    }

    fun focus(view: NativeTerminalView) {
        if (!view.isAttachedToWindow || view.session == null) return
        val sink = runtime.terminals.keyboard ?: return
        if (input !== view) {
            runtime.terminals.deactivate()
            sink.resetWindowInput()
            runtime.keyboard.target = view
            input = view
            view.keyboardFocus = true
        }
        if (!sink.showing || !sink.wanted) sink.show()
    }

    fun pressAt(p: Offset) {
        val v = input ?: return
        val loc = IntArray(2)
        v.getLocationInWindow(loc)
        if (p.x < loc[0] || p.y < loc[1] || p.x >= loc[0] + v.width || p.y >= loc[1] + v.height) blur()
    }

    fun blur() {
        val view = input ?: return
        input = null
        val sink = runtime.terminals.keyboard
        sink?.resetWindowInput()
        if (runtime.keyboard.target === view) {
            runtime.keyboard.target = null
            runtime.keyboard.clearLatches()
            sink?.hide()
        }
        view.keyboardFocus = false
    }

    fun blur(id: String) {
        val session = input?.session ?: return
        if (session === ptys[id]) blur()
    }

    fun blur(scene: HyprLayout) {
        val session = input?.session ?: return
        if (scene.order.any { scene.spec(it).content == TileContent.Terminal && session === ptys[scene.sessionKey(it)] }) blur()
    }
}

@Composable
internal fun HyprTerminal(
    runtime: Runtime,
    state: LauncherState,
    id: String,
    active: Boolean,
    focused: Boolean,
    modifier: Modifier,
) = key(id) {
    val seats = runtime.windowSessions
    val ink = LocalWindowInk.current
    val session = seats[id]
    val ready = seats.ready
    fun canInteract() = active && !state.homeMoving() && !state.homeCovered && !state.homeMenuOpen && state.windowMenuId == null &&
        state.pulled == null && state.drawer.targetValue == 0f && runtime.widgets.openScreen == null
    val allowed = canInteract()
    var requested by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    if (!allowed || !focused) SideEffect { seats.blur(id) }
    if (session == null && (!requested || !allowed || !ready)) {
        if (requested) SideEffect { requested = false }
        Box(modifier, contentAlignment = Alignment.Center) {
            val text = when {
                !ready -> R.string.window_setup_linux
                failed -> R.string.home_retry
                else -> R.string.window_open_terminal
            }
            Box(
                Modifier
                    .testTag(if (ready) "hypr_terminal_open" else "hypr_terminal_linux")
                    .clickable(enabled = allowed, role = Role.Button) {
                        if (ready) requested = true else state.show(SettingsPage.Linux)
                    }
                    .sizeIn(minHeight = 48.dp)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(stringResource(text), style = Mono.copy(color = ink.accent, fontSize = 14.sp, textAlign = TextAlign.Center))
            }
        }
    } else if (active) {
        val font = runtime.terminalFont
        val family = font.family
        var faces by remember(family) { mutableStateOf(TerminalFaces.Fallback) }
        LaunchedEffect(ready, family, session) {
            if (ready && session != null) {
                faces = try {
                    runtime.terminalWindows.faces(family)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    TerminalFaces.Fallback
                }
            }
        }
        val theme = runtime.themes.current
        val colors = remember(theme, ink) {
            val base = TerminalColors.from(theme?.colors.orEmpty())
            TerminalColors(
                ink.text.toArgb(), ink.surface.toArgb(), ink.accent.toArgb(), ink.surface.toArgb(), base.palette,
                ink.accent.toArgb(), ink.surface.toArgb(),
            )
        }
        val density = LocalDensity.current
        val em = with(density) { (font.em + 2f).sp.toPx() }
        val padding = with(density) { 12.dp.roundToPx() }
        var view by remember { mutableStateOf<NativeTerminalView?>(null) }
        AndroidView(
            factory = { context -> NativeTerminalView(context).also { it.windowTile = true; view = it } },
            modifier = modifier.testTag("hypr_terminal_surface"),
            onRelease = { v ->
                v.onTap = {}
                seats.unbind(v)
            },
            update = { v ->
                v.faces = faces
                v.emPx = em
                v.padPx = padding
                v.colors = colors
                if (session != null) seats.bind(v, session)
                v.onTap = { if (canInteract()) seats.focus(v) }
            },
        )
        LaunchedEffect(view, session, allowed, focused) {
            val v = view ?: return@LaunchedEffect
            if (session != null) v.windowSelection(allowed && focused)
        }
        LaunchedEffect(view, requested, session, allowed) {
            val v = view ?: return@LaunchedEffect
            if (requested && session == null && allowed) {
                withFrameNanos {}
                if (canInteract() && v.isShown && v.hasWindowFocus()) failed = !seats.start(id, v)
                requested = false
            }
        }
    } else {
        Box(modifier)
    }
}
