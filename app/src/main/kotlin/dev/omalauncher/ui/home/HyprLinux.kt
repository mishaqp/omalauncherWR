package dev.omalauncher.ui.home

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LinuxTile
import dev.omalauncher.ui.linuxWindowInput
import dev.omalauncher.wayland.WindowRenderer
import java.lang.ref.WeakReference

internal fun Runtime.linuxTitle(tile: LinuxTile) =
    tile.window.title.trim().ifEmpty { displayName(tile.window.appId, "") }

@Composable
internal fun HyprLinux(
    runtime: Runtime,
    owner: LinuxTile,
    active: Boolean,
    interactive: Boolean,
    modifier: Modifier,
    select: () -> Unit,
) = key(owner) {
    val ink = LocalWindowInk.current
    val terminals = runtime.terminals
    val wm = runtime.wm
    var started by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<LinuxTextureView?>(null) }
    var failed by remember { mutableStateOf(false) }
    LifecycleStartEffect(owner) {
        started = true
        onStopOrDispose {
            started = false
            view?.stop()
        }
    }
    val enabled = active && interactive && started && !failed
    DisposableEffect(enabled) {
        onDispose {
            if (enabled && wm.tile === owner && terminals.linuxInput) terminals.deactivate()
        }
    }
    fun canInput() = enabled && owner.valid && view?.ready() == true
    fun focus() {
        runtime.windowSessions.blur()
        if (wm.focused !== owner.window) wm.focus(owner.window)
        select()
    }
    Box(modifier.onGloballyPositioned { if (enabled) terminals.linuxBounds = it.boundsInWindow() }) {
        if (failed) {
            BasicText(
                stringResource(R.string.hypr_linux_failed) + "\n" + stringResource(R.string.hypr_linux_return),
                Modifier.align(Alignment.Center).clickable { wm.restore(owner) }.padding(8.dp),
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = ink.text),
            )
            return@Box
        }
        AndroidView(
            factory = { context ->
                LinuxTextureView(context, runtime, owner) { failed = true }.also { view = it }
            },
            modifier = Modifier.fillMaxSize().testTag("hypr_linux_surface"),
            onRelease = { it.stop() },
            update = { it.update(active && started && !owner.draining, ink.surface.toArgb()) },
        )
        Box(
            Modifier.fillMaxSize().testTag("hypr_linux_input")
                .linuxWindowInput(wm, owner.window, canInput = { canInput() }, onPress = { focus() }) {
                    terminals.keyboard?.takeUnless { it.showing }?.show()
                },
        )
        val label = stringResource(R.string.hypr_linux_keyboard)
        Box(
            Modifier.align(Alignment.BottomEnd).testTag("hypr_linux_keyboard")
                .size(40.dp).semantics { contentDescription = label }
                .focusProperties { canFocus = false }
                .clickable(enabled = enabled, role = Role.Button) {
                    if (canInput()) {
                        focus()
                        terminals.keyboard?.toggle()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            BasicText("⌨", Modifier.background(ink.surface.copy(alpha = .85f), CircleShape).padding(5.dp),
                style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 16.sp))
        }
    }
}

private class LinuxTextureView(
    context: Context,
    private val runtime: Runtime,
    private val owner: LinuxTile,
    private val failed: () -> Unit,
) : TextureView(context), TextureView.SurfaceTextureListener {
    private var output by mutableStateOf<WindowRenderer?>(null)
    private var texture: SurfaceTexture? = null
    private var target: Surface? = null
    private var pixelWidth = 0
    private var pixelHeight = 0
    private var color = android.graphics.Color.BLACK
    private var running = false
    private var pending: WindowRenderer? = null

    init {
        surfaceTextureListener = this
    }

    fun ready() = owner.owns(output) && running && target != null

    fun update(active: Boolean, background: Int) {
        color = background
        if (!active) return stop()
        running = true
        if (ready()) output?.background = color else connect()
    }

    fun stop() {
        running = false
        disconnect()
    }

    private fun disconnect() {
        pending = null
        output?.let(owner::drop)
        output = null
    }

    private fun retry(renderer: WindowRenderer) {
        if (pending !== renderer) return
        pending = null
        if (output === renderer && owner.owns(renderer)) connect()
    }

    private fun connect() {
        val surface = target ?: return
        if (!running || !isAttachedToWindow || pixelWidth < 1 || pixelHeight < 1) return
        val renderer = output ?: owner.acquire(runtime.server, ::getDisplay)?.also { output = it } ?: return
        if (!owner.owns(renderer) || pending === renderer) return
        renderer.background = color
        val view = WeakReference(this)
        when (renderer.attachTexture(surface, pixelWidth, pixelHeight) { view.get()?.retry(renderer) }) {
            true -> runtime.wm.applyAppLayout(owner.window, pixelWidth, pixelHeight)
            null -> pending = renderer
            false -> {
                stop()
                failed()
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        connect()
    }

    override fun onDetachedFromWindow() {
        disconnect()
        super.onDetachedFromWindow()
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        disconnect()
        target?.release()
        texture = st
        target = Surface(st)
        pixelWidth = width
        pixelHeight = height
        connect()
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        if (texture !== st || (pixelWidth == width && pixelHeight == height)) return
        pixelWidth = width
        pixelHeight = height
        connect()
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        if (texture === st) {
            disconnect()
            target?.release()
            target = null
            texture = null
        }
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
}
