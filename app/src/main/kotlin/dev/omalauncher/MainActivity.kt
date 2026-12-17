package dev.omalauncher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.Intent
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.content.edit
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import dev.omalauncher.widgets.render.BrowserPages
import dev.omalauncher.ui.ImagePicker
import dev.omalauncher.ui.WidgetAsks
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.KeyIndicated
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.keyPressed
import dev.omalauncher.ui.keysFocused
import dev.omalauncher.ui.keysStartAgain
import dev.omalauncher.ui.movesFocus
import dev.omalauncher.ui.home.panelOf
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.SystemBarsEffect
import dev.omalauncher.ui.applySystemBars
import dev.omalauncher.ui.showStatusBar
import dev.omalauncher.ui.home.LauncherRoot
import dev.omalauncher.ui.home.LauncherState
import dev.omalauncher.ui.home.PromptRequest
import dev.omalauncher.widgets.market.Share
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.system.AppLanguage
import dev.omalauncher.apps.repeatHome
import dev.omalauncher.apps.QuickstepResult

class MainActivity : ComponentActivity() {
    private val runtime get() = (application as App).runtime
    private val integration get() = runtime.androidApps.openAnimation.integration
    private val state = LauncherState()
    private var recovery: HomeRecovery? = null
    private val imagePicker = ImagePicker(this) { runtime }
    private val asks = WidgetAsks(this)

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        AppLanguage.applyTo(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // While a backup or device transfer runs, Android gives the process a plain Application, and Home starts this activity in it anyway.
        if (application !is App) {
            finish()
            return
        }
        applySystemBars(this, Palette.isLight)
        recovery = HomeRecovery(window.decorView, runtime, state)
        runtime.start()
        state.onSettings = { page, homePage -> runtime.openSettings(page, homePage) }
        setContent {
            KeyIndicated { LauncherDirection { LauncherRoot(runtime, state) } }
            SystemBarsEffect(this@MainActivity)
            val fullScreen by remember { derivedStateOf { state.fullScreen && runtime.widgets.openScreen == null } }
            val statusBar = LauncherStyle.style[Style.STATUS_BAR_SHOWN] && !fullScreen
            LaunchedEffect(statusBar) { showStatusBar(this@MainActivity, statusBar) }
        }
        if (savedInstanceState == null) integration.onHome(this, intent, initial = true, ::iconBlocker)
        handleDebugExec(intent)
        handleSharedWidget(intent)
        lifecycleScope.launch {
            snapshotFlow { runtime.launcherReady }.first { it }
            recovery?.event(RecoveryEvent.READY)
            withResumed { requestHomeRole() }
        }
    }

    private fun requestHomeRole() {
        val roles = getSystemService(RoleManager::class.java)
        if (!roles.isRoleAvailable(RoleManager.ROLE_HOME) || roles.isRoleHeld(RoleManager.ROLE_HOME)) return
        val prefs = LauncherData.prefs(this)
        if (prefs.getBoolean("home_role_asked", false)) return
        prefs.edit { putBoolean("home_role_asked", true) }
        @Suppress("DEPRECATION")
        startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_HOME), 1)
    }

    /** Debug builds: `--es exec foot`, or `--es theme kanagawa` (scripts/collage-captures.sh). */
    private fun handleDebugExec(intent: Intent) {
        if (!BuildConfig.DEBUG) return
        intent.getStringExtra("exec")?.let(runtime::launchApp)
        intent.getStringExtra("theme")?.let { name ->
            lifecycleScope.launch {
                snapshotFlow { runtime.themes.loaded }.first { it }
                runtime.themes.themes.firstOrNull { it.name == name }?.let { runtime.themes.apply(it) }
                    ?: Log.w("debug", "no theme $name")
            }
        }
    }

    /** The store page's "open in Omalauncher" button can't keep a widget link's fragment: it passes the data as the `widget` extra. */
    private fun handleSharedWidget(intent: Intent) {
        if (intent.action != Intent.ACTION_VIEW) return
        val data = intent.data
        val link =
            intent.getStringExtra("widget")
                ?: data?.takeIf { it.host == Share.HOST && it.path.orEmpty().startsWith(Share.PATH) }?.toString()
                ?: return
        state.shared = link
    }

    override fun onResume() {
        recovery?.event(RecoveryEvent.RESUME)
        super.onResume()
        away = false
        if (integration.enabled) integration.refresh()
        runtime.wm.focus(null)
        runtime.keyboard.imagePicker = imagePicker
        asks.resumed(runtime)
        removeStaleWindowTasks()
        // Android shows pinned shortcuts only to the default home app.
        runtime.androidApps.checkShortcutAccess()
        lifecycleScope.launch { runtime.themes.refreshLiveWallpaper() }
    }

    /** Android's task list goes through the system for each task, a few ms each. */
    private fun removeStaleWindowTasks() {
        lifecycleScope.launch {
            val windows =
                withContext(Dispatchers.IO) {
                    getSystemService(ActivityManager::class.java).appTasks.mapNotNull { task ->
                        val data = runCatching { task.taskInfo?.baseIntent?.data }.getOrNull() ?: return@mapNotNull null
                        if (data.scheme == "omarchy" && data.host == "window") task to data.lastPathSegment else null
                    }
                }
            val stale = windows.filter { (_, handle) -> runtime.wm.windowByHandle(handle) == null }.map { it.first }
            // Android throws on finishing a task that's already gone.
            if (stale.isNotEmpty()) withContext(Dispatchers.IO) { stale.forEach { runCatching { it.finishAndRemoveTask() } } }
        }
    }

    private var away = false

    private fun iconBlocker(): QuickstepResult? = when {
        state.etaPanelOpen || !state.drawerClosed || state.windowMenuId != null || state.pulled != null || state.homeMenuOpen || state.shared != null ||
            state.sharing != null || runtime.widgets.openScreen != null || state.editing != null -> QuickstepResult.COVERED
        state.homeMoving() || !state.iconLayoutReady() -> QuickstepResult.LAYOUT_CHANGED
        else -> null
    }

    override fun onNewIntent(intent: Intent) {
        if (intent.hasCategory(Intent.CATEGORY_HOME)) recovery?.event(RecoveryEvent.HOME_INTENT)
        super.onNewIntent(intent)
        val nothingOpen =
            !state.etaPanelOpen && state.drawer.value == 0f && state.windowMenuId == null && state.pulled == null && !state.homeMenuOpen && state.shared == null &&
                state.sharing == null && runtime.widgets.openScreen == null && state.editing == null
        val home = intent.hasCategory(Intent.CATEGORY_HOME)
        val returning = integration.onHome(this, intent, initial = false, ::iconBlocker)
        if (home && nothingOpen && repeatHome(away, hasWindowFocus(), intent.flags, returning)) state.onHomeAgain()
        if (home && !away) {
            runtime.terminals.deactivate()
            currentFocus?.let {
                getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
                it.clearFocus()
            }
        }
        state.close()
        if (!away) state.closePull()
        state.closeScreens()
        runtime.widgets.openScreen = null
        state.editing = null
        handleDebugExec(intent)
        handleSharedWidget(intent)
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        recovery?.event(if (isTopResumedActivity) RecoveryEvent.TOP_RESUMED else RecoveryEvent.TOP_LOST)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        recovery?.event(if (hasFocus) RecoveryEvent.FOCUS_IN else RecoveryEvent.FOCUS_OUT)
        if (hasFocus && recovery != null) integration.focus()
        super.onWindowFocusChanged(hasFocus)
    }

    override fun onDestroy() {
        recovery?.event(RecoveryEvent.DESTROY)
        recovery = null
        super.onDestroy()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val started = SystemClock.uptimeMillis()
        recovery?.touch(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) integration.cancelTransition()
        runtime.androidApps.openAnimation.touched(window.decorView, event)
        val handled = super.dispatchTouchEvent(event)
        val time = SystemClock.uptimeMillis() - started
        if (time >= 80) HomeDiagnostics.record(RecoveryEvent.SLOW_TOUCH, time)
        return handled
    }

    // Lint flags super.dispatchKeyEvent: ComponentActivity marks its override @RestrictTo, but Activity's is public API.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) keyPressed(window.decorView)
        if (state.windowMenuId != null) return super.dispatchKeyEvent(event) || escapeAsBack(event)
        if (event.isMetaPressed && event.action == KeyEvent.ACTION_DOWN && shortcut(event.keyCode)) return true
        if (event.keyCode != KeyEvent.KEYCODE_BACK && runtime.terminals.terminalInput && runtime.keyboard.handle(event)) return true
        if (movesFocus(event.keyCode) && event.action == KeyEvent.ACTION_DOWN) {
            if (keysStartAgain(window.decorView) || !keysFocused(window.decorView) && state.focusHome()) return true
        }
        return super.dispatchKeyEvent(event) || escapeAsBack(event)
    }

    override fun onStart() {
        recovery?.event(RecoveryEvent.START)
        super.onStart()
        runtime.widgets.homeStarted()
        runtime.etaHomeCapture.started(window)
        runtime.screenStarted()
        BrowserPages.started(true)
    }

    /** Android sends the lift of keys held as home goes, like Super, elsewhere. */
    override fun onPause() {
        recovery?.event(RecoveryEvent.PAUSE)
        super.onPause()
        if (runtime.terminals.linuxInput) runtime.terminals.deactivate()
        runtime.windowSessions.blur()
        runtime.keyboard.releaseHeld()
        if (runtime.keyboard.imagePicker === imagePicker) runtime.keyboard.imagePicker = null
        asks.paused(runtime)
    }

    override fun onStop() {
        recovery?.event(RecoveryEvent.STOP)
        super.onStop()
        away = true
        integration.cancelTransition()
        state.closeNow()
        runtime.usage.settle()
        runtime.widgets.homeStopped()
        runtime.etaHomeCapture.stopped(window)
        runtime.screenStopped()
        BrowserPages.started(false)
    }

    private fun shortcut(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_ESCAPE -> if (runtime.terminals.terminalInput) runtime.terminals.deactivate() else return false
            // Android keeps Super+Space (the Assistant on a Pixel) and Super+Enter (Home) for itself.
            KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_SPACE -> state.toggle()
            KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_ENTER -> runtime.terminal(null, "Terminal")
            KeyEvent.KEYCODE_DPAD_DOWN ->
                if (state.pulled != null) {
                    state.closePull()
                } else {
                    state.openPull(runtime.panelOf(runtime.gestures.swipeDown) ?: return false)
                }
            KeyEvent.KEYCODE_A -> state.promptRequest = PromptRequest.Type
            in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 -> state.requestedPage = keyCode - KeyEvent.KEYCODE_0
            else -> return false
        }
        return true
    }
}
