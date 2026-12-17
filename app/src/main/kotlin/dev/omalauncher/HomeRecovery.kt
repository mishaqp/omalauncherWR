package dev.omalauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import androidx.core.content.ContextCompat
import dev.omalauncher.RecoveryEvent.*
import dev.omalauncher.ui.home.LauncherState

internal class HomeRecovery(
    private val view: View,
    private val runtime: Runtime,
    private val state: LauncherState,
) : BroadcastReceiver() {
    private var start = 0L
    private var resume = 0L
    private var needFocus = false
    private var needStartFrame = false
    private var needResumeFrame = false
    private var unlock = 0L
    private var focused = false
    private var touched = false
    private var edge = false
    private var generation = 0
    private var commit: Runnable? = null
    private var draw: ViewTreeObserver.OnDrawListener? = null
    private val focusCheck = Runnable {
        if (needFocus && resume > 0 && !focused) {
            snapshot()
            HomeDiagnostics.record(FOCUS_PENDING, SystemClock.uptimeMillis() - resume)
            HomeDiagnostics.probe()
        }
    }

    init {
        HomeDiagnostics.start(view.context)
        ContextCompat.registerReceiver(view.context, this, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(view.context, this, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
        event(CREATE)
    }

    private fun snapshot() {
        val desk = runtime.widgets.hyprLayout(runtime.widgets.activePage)
        val android = desk != null && runtime.androidWindows.tiles.any { it.pageId == desk.id }
        val linux = desk != null && runtime.wm.tile?.pageId == desk.id
        HomeDiagnostics.mode = when {
            !runtime.widgets.loaded -> HomeMode.UNKNOWN
            desk == null -> HomeMode.OML
            android && linux -> HomeMode.BOTH
            android -> HomeMode.ANDROID
            linux -> HomeMode.LINUX
            else -> HomeMode.HYPR
        }
        var flags = 0
        if (focused) flags = flags or 1
        if (Build.VERSION.SDK_INT >= 30 && view.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true) flags = flags or 2
        if (state.homeCovered || state.homeMenuOpen || state.pulled != null || state.drawer.value > 0f ||
            state.editing != null || runtime.terminals.editing || runtime.widgets.openScreen != null
        ) flags = flags or 4
        if (state.homeMoving()) flags = flags or 8
        if (runtime.terminals.typing) flags = flags or 16
        if (runtime.terminals.locked) flags = flags or 32
        if (runtime.hasLiveAndroidWindow) flags = flags or 64
        if (runtime.launcherReady) flags = flags or 128
        HomeDiagnostics.flags = flags
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_SCREEN_OFF -> {
                unlock = 0
                runtime.androidApps.openAnimation.integration.lock()
                event(SCREEN_OFF)
            }
            Intent.ACTION_SCREEN_ON -> event(SCREEN_ON)
            Intent.ACTION_USER_PRESENT -> {
                unlock = SystemClock.uptimeMillis()
                event(UNLOCK)
                if (resume != 0L) frame()
            }
        }
    }

    fun event(kind: RecoveryEvent) {
        val now = SystemClock.uptimeMillis()
        when (kind) {
            START -> {
                start = now
                needStartFrame = true
                needFocus = true
            }
            RESUME -> {
                resume = now
                needResumeFrame = true
                if (needFocus && !focused) view.postDelayed(focusCheck, 1000)
            }
            FOCUS_IN -> {
                focused = true
                view.removeCallbacks(focusCheck)
            }
            FOCUS_OUT -> focused = false
            PAUSE, STOP, DESTROY -> {
                view.removeCallbacks(focusCheck)
                resume = 0
                cancelFrame()
            }
            else -> Unit
        }
        snapshot()
        HomeDiagnostics.record(kind)
        if (kind == FOCUS_IN && start > 0 && needFocus) {
            needFocus = false
            HomeDiagnostics.record(START_TO_FOCUS, now - start)
        }
        if (kind == RESUME) frame()
        if (kind == STOP) {
            start = 0
            unlock = 0
        }
        if (kind == DESTROY) view.context.unregisterReceiver(this)
        if (kind == PAUSE || kind == FOCUS_OUT || kind == STOP || kind == SCREEN_OFF) {
            if (touched) HomeDiagnostics.record(INPUT_INTERRUPTED)
            touched = false
            edge = false
        }
        HomeDiagnostics.probe()
    }

    private fun cancelFrame() {
        generation++
        val tree = view.viewTreeObserver
        commit?.let { tree.unregisterFrameCommitCallback(it) }
        draw?.let { tree.removeOnDrawListener(it) }
        commit = null
        draw = null
    }

    private fun frame() {
        if (commit != null || draw != null) return
        val token = generation
        fun posted(kind: RecoveryEvent) {
            val now = SystemClock.uptimeMillis()
            view.post {
                if (generation != token) return@post
                cancelFrame()
                snapshot()
                HomeDiagnostics.record(kind)
                if (needStartFrame && start > 0) HomeDiagnostics.record(START_TO_FRAME, now - start)
                if (needResumeFrame && resume > 0) HomeDiagnostics.record(RESUME_TO_FRAME, now - resume)
                needStartFrame = false
                needResumeFrame = false
                if (unlock > 0) HomeDiagnostics.record(UNLOCK_TO_FRAME, now - unlock)
                unlock = 0
            }
        }
        view.post {
            if (generation != token || !view.isAttachedToWindow || commit != null || draw != null) return@post
            if (view.isHardwareAccelerated) {
                commit = Runnable { posted(FIRST_COMMIT) }.also { view.viewTreeObserver.registerFrameCommitCallback(it) }
            } else {
                draw = ViewTreeObserver.OnDrawListener { posted(FIRST_DRAW) }.also { view.viewTreeObserver.addOnDrawListener(it) }
            }
            view.postInvalidateOnAnimation()
        }
    }

    fun touch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touched = true
                val delay = SystemClock.uptimeMillis() - event.eventTime
                if (delay >= 80) HomeDiagnostics.record(INPUT_DELAY, delay)
                @Suppress("DEPRECATION")
                val inset = view.rootWindowInsets?.systemGestureInsets ?: return
                edge = event.y >= view.height - inset.bottom || event.x < inset.left || event.x >= view.width - inset.right
                if (edge) {
                    snapshot()
                    HomeDiagnostics.record(EDGE_DOWN)
                    HomeDiagnostics.probe()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (edge) HomeDiagnostics.record(if (event.actionMasked == MotionEvent.ACTION_UP) EDGE_UP else EDGE_CANCEL)
                touched = false
                edge = false
            }
        }
    }
}
