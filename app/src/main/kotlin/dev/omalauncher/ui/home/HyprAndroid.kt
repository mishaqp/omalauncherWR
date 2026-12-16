package dev.omalauncher.ui.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import dev.omalauncher.HomeDiagnostics
import dev.omalauncher.RecoveryEvent
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.androidwindow.AndroidRaster
import dev.omalauncher.androidwindow.AndroidStatus
import dev.omalauncher.androidwindow.AndroidTile
import dev.omalauncher.androidwindow.AndroidWindowSettings
import dev.omalauncher.androidwindow.AndroidWindows

private class AppViewport {
    private var width = 0
    private var height = 0

    fun fit(typing: Boolean) = Modifier.layout { measurable, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        if (!typing || width == 0 || height == 0) {
            width = w
            height = h
        }
        val child = measurable.measure(Constraints.fixed(width, height))
        val scale = minOf(w.toFloat() / width.coerceAtLeast(1), h.toFloat() / height.coerceAtLeast(1))
        layout(w, h) {
            val x = (w - child.width) / 2
            val y = (h - child.height) / 2
            if (scale == 1f) child.place(x, y)
            else child.placeWithLayer(x, y) {
                scaleX = scale
                scaleY = scale
            }
        }
    }
}

@Composable
internal fun HyprAndroid(
    runtime: Runtime,
    owner: AndroidTile,
    visible: Boolean,
    interactive: Boolean,
    selected: Boolean,
    keyboard: Boolean,
    modifier: Modifier,
    select: () -> Unit,
) = key(owner.placement) {
    val placement = owner.placement
    val viewport = remember { AppViewport() }
    val windows = runtime.androidWindows
    val ink = LocalWindowInk.current
    val dpi = (LocalDensity.current.density * 160).toInt()
    var started by remember { mutableStateOf(false) }
    var texture by remember { mutableStateOf<AppTexture?>(null) }
    LifecycleStartEffect(owner) {
        started = true
        onStopOrDispose {
            started = false
            texture?.pause()
        }
    }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(owner) {
        resumed = true
        onPauseOrDispose {
            resumed = false
            texture?.endInput()
        }
    }
    val enabled = visible && interactive && owner.live && !owner.returning
    BackHandler(started && resumed && enabled && selected) {
        if (owner.placement === placement) windows.back(owner)
    }
    Box(modifier.testTag("android_tile"), contentAlignment = Alignment.Center) {
        val error = owner.error
        if (windows.status != AndroidStatus.Failed && (error == null || owner.live)) {
            AndroidView(
                factory = { context -> AppTexture(context, windows, owner, placement).also { texture = it } },
                modifier = Modifier.fillMaxSize().then(viewport.fit(keyboard)).testTag("android_surface"),
                onRelease = { it.pause() },
                update = { view ->
                    view.select = select
                    view.update(visible && started, started && resumed && enabled && error == null, windows.settings, dpi)
                },
            )
        }
        if (error != null || !owner.live) {
            Column(
                Modifier.fillMaxWidth().background(ink.surface).verticalScroll(rememberScrollState()).padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val text = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = ink.text)
                val message = if (error == null) stringResource(R.string.hypr_android_waiting)
                    else stringResource(R.string.hypr_android_failed)
                BasicText(message, style = text)
                @Composable
                fun action(id: Int, tag: String, click: () -> Unit) {
                    Box(Modifier.fillMaxWidth().heightIn(min = 40.dp).testTag(tag)
                        .clickable(role = Role.Button, onClick = click), contentAlignment = Alignment.Center) {
                        BasicText(stringResource(id), style = text.copy(color = ink.accent))
                    }
                }
                if (error != null) {
                    BasicText(error, Modifier.testTag("android_reason"), style = text.copy(color = ink.muted, fontSize = 11.sp))
                    if (owner.live) action(R.string.hypr_android_back, "android_continue") { windows.retry(owner) }
                    else action(R.string.hypr_android_retry, "android_retry") { windows.retry(owner) }
                    if (windows.canLaunchNormally(owner)) action(R.string.hypr_android_launch, "android_regular") {
                        windows.restore(owner)
                        runtime.androidApps.open(owner.component, null)
                    }
                }
                action(R.string.hypr_android_close, "android_release") { windows.restore(owner) }
            }
        }
    }
}

@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
private class AppTexture(
    context: Context,
    private val windows: AndroidWindows,
    private val owner: AndroidTile,
    private val placement: AndroidTile.Placement,
) : TextureView(context), TextureView.SurfaceTextureListener {
    var select: () -> Unit = {}
    private var capturing = false
    private var running = false
    private var interactive = false
    private var texture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var raster: AndroidRaster? = null
    private var config: AndroidWindowSettings? = null
    private var hostDpi = 0

    init {
        surfaceTextureListener = this
        isOpaque = true
    }

    fun update(active: Boolean, acceptsInput: Boolean, settings: AndroidWindowSettings, dpi: Int) {
        if (interactive && !acceptsInput) endInput()
        interactive = acceptsInput
        config = settings
        hostDpi = dpi
        if (active) {
            running = true
            attach(width, height)
        } else pause()
    }

    private fun releaseTouch(cancel: Boolean) {
        if (!capturing) return
        capturing = false
        parent?.requestDisallowInterceptTouchEvent(false)
        if (cancel) {
            windows.cancel(owner, this)
            HomeDiagnostics.record(RecoveryEvent.DISPLAY_CANCEL)
        }
    }

    fun endInput() {
        interactive = false
        releaseTouch(cancel = true)
    }

    fun pause() {
        running = false
        endInput()
        windows.hide(owner, this)
        raster = null
    }

    private fun attach(w: Int, h: Int) {
        val output = surface ?: return
        if (!running || owner.placement !== placement || !isAttachedToWindow || w <= 0 || h <= 0) return
        val next = config?.raster(w, h, hostDpi) ?: return
        if (raster == next) return
        raster = next
        texture?.setDefaultBufferSize(next.width, next.height)
        windows.show(owner, this, output, next)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attach(width, height)
    }

    override fun onDetachedFromWindow() {
        releaseTouch(cancel = true)
        windows.hide(owner, this)
        raster = null
        super.onDetachedFromWindow()
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        surface?.release()
        texture = st
        surface = Surface(st)
        raster = null
        attach(width, height)
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        if (st === texture) attach(width, height)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        if (st === texture) {
            releaseTouch(cancel = true)
            windows.hide(owner, this)
            surface?.release()
            surface = null
            raster = null
            texture = null
        }
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interactive || owner.placement !== placement || !isAttachedToWindow) {
            releaseTouch(cancel = true)
            return false
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            releaseTouch(cancel = true)
            capturing = true
            parent?.requestDisallowInterceptTouchEvent(true)
            select()
        } else if (!capturing) return false
        val handled = windows.motion(owner, this, event, width, height)
        if (!handled || event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            releaseTouch(cancel = !handled)
        }
        return handled
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean =
        interactive && owner.placement === placement && windows.motion(owner, this, event, width, height)

    override fun onHoverEvent(event: MotionEvent): Boolean =
        interactive && owner.placement === placement && windows.motion(owner, this, event, width, height)
}
