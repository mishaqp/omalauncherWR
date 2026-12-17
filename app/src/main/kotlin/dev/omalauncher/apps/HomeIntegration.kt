package dev.omalauncher.apps

import android.app.Activity
import android.app.ActivityOptions
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.os.ParcelUuid
import android.os.Process
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserHandle
import android.view.Display
import android.view.View
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.doOnPreDraw
import dev.omalauncher.QuickstepTrace
import androidx.core.os.BundleCompat
import dev.omalauncher.HomeDiagnostics
import dev.omalauncher.RecoveryEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal interface IconAnchor {
    val view: View
    val keys: List<IconKey>
    val source: IconSource
    val token: Any
    fun frame(): IconFrame?
}

private const val CONTRACT = "gesture_nav_contract_v1"
private const val ENABLED = "gesture_nav_contract_enable"
private const val CALLBACK = "android.intent.extra.REMOTE_CALLBACK"
private const val POSITION = "gesture_nav_contract_icon_position"

private fun Activity.permitsRecentsCaller(initial: Boolean, user: UserHandle): Boolean {
    val uid = if (Build.VERSION.SDK_INT < 35) -1 else (if (initial) initialCaller else currentCaller).uid
    return permitsIconReply(uid, user == Process.myUserHandle()) {
        checkPermission("android.permission.START_TASKS_FROM_RECENTS", -1, it) == PackageManager.PERMISSION_GRANTED
    }
}

internal fun AndroidApp.iconKey() = IconKey(component.packageName, profile, component.className)
internal fun AndroidShortcut.iconKey() = IconKey(ref.packageName, profile, shortcut = ref.id)
internal data class IconStart(val launch: IconLaunch<UserHandle>, val rect: Rect?, val options: Bundle?)

private fun IconAnchor.screenBounds(): Rect? {
    if (!view.isAttachedToWindow || view.display?.displayId != Display.DEFAULT_DISPLAY) return null
    val icon = frame() ?: return null
    val offset = IntArray(2)
    view.getLocationOnScreen(offset)
    val x = offset[0] + icon.left
    val y = offset[1] + icon.top
    return Rect(x, y, x + icon.size, y + icon.size)
}

internal class HomeIntegration(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("home_integration", Context.MODE_PRIVATE)
    private var selected by mutableStateOf<Boolean?>(null)
    private var checking: Job? = null
    private val anchors = linkedSetOf<IconAnchor>()
    private var tapping: IconAnchor? = null
    private var panel: IconSource? = null
    private val journey = IconJourney<UserHandle>()
    private var cancelPending: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private var sequence = 0
    var lastResult by mutableStateOf<QuickstepResult?>(null)
        private set
    var requests by mutableIntStateOf(0)
        private set
    var replies by mutableIntStateOf(0)
        private set
    var isHome by mutableStateOf(false)
        private set

    var enabled: Boolean
        get() = selected == true
        set(value) {
            selected = value
            prefs.edit { putBoolean("enabled", value) }
            if (!value) reset() else refresh()
        }

    init {
        scope.launch {
            val active = withContext(Dispatchers.IO) { prefs.getBoolean("enabled", false) }
            if (selected == null) {
                selected = active
                if (active) refresh()
            }
        }
    }

    @MainThread
    fun refresh() {
        checking?.cancel()
        checking = scope.launch {
            isHome = withContext(Dispatchers.IO) {
                runCatching { context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME) }.getOrDefault(false)
            }
            if (!isHome) reset()
        }
    }

    @MainThread
    fun attach(anchor: IconAnchor) { anchors.add(anchor) }

    @MainThread
    fun detach(anchor: IconAnchor) { anchors.remove(anchor) }

    @MainThread
    fun cancelTransition() { cancelPending?.invoke() }

    fun focus() { journey.focus(SystemClock.elapsedRealtime()) }

    fun lock() {
        cancelTransition()
        journey.clear()
    }

    private fun reset() {
        lock()
        lastResult = null
    }

    @MainThread
    fun fromIcon(anchor: IconAnchor, launch: () -> Unit) {
        val previous = tapping
        tapping = anchor
        try {
            launch()
        } finally {
            tapping = previous
        }
    }

    @MainThread
    fun <T> fromPanel(source: IconSource, launch: () -> T): T {
        val previous = panel
        panel = source
        try {
            return launch()
        } finally {
            panel = previous
        }
    }

    @MainThread
    fun prepare(key: IconKey, user: UserHandle): IconStart? {
        if (!enabled || !isHome) return null
        val tap = tapping
        val source = tap?.source ?: panel ?: return null
        if (tap != null && tap.keys.none { it == key || it.pkg == key.pkg && it.profile == key.profile && it.shortcut == key.shortcut }) return null
        val anchor = tap ?: anchors.singleOrNull { it.source == source && key in it.keys && it.view.hasWindowFocus() }
        val record = IconLaunch(key, user, source, anchor?.token, SystemClock.elapsedRealtime())
        val rect = runCatching { anchor?.screenBounds() }.getOrNull()
        val options = if (anchor == null || rect == null) null else runCatching {
            val offset = IntArray(2)
            anchor.view.getLocationOnScreen(offset)
            ActivityOptions.makeScaleUpAnimation(
                anchor.view, rect.left - offset[0], rect.top - offset[1], rect.width(), rect.height(),
            ).toBundle()
        }.getOrNull()
        return IconStart(record, rect, options)
    }

    @MainThread
    fun launched(start: IconStart?) {
        if (!enabled) return
        cancelTransition()
        if (start == null) {
            journey.clear()
            return
        }
        journey.start(start.launch)
        HomeDiagnostics.record(RecoveryEvent.ICON_LAUNCH, trace = QuickstepTrace(0, start.launch.source))
    }

    private fun resolve(decor: View, launch: IconLaunch<UserHandle>, task: String): IconSelection {
        val candidates = ArrayList<IconCandidate>()
        for (anchor in anchors) {
            if (anchor.source == IconSource.DRAWER || anchor.view.rootView !== decor) continue
            val keys = anchor.keys.filter { it.match(launch, task) != null }
            if (keys.isEmpty()) continue
            val rect = runCatching { anchor.screenBounds() }.getOrNull() ?: continue
            val frame = IconFrame(rect.left, rect.top, rect.width())
            for (key in keys) candidates.add(IconCandidate(key, anchor.source, anchor.token, frame))
        }
        return selectIcon(launch, task, candidates)
    }

    private fun finish(trace: QuickstepTrace, result: QuickstepResult, at: Long) {
        lastResult = result
        val event = if (result == QuickstepResult.REPLIED) {
            replies++
            RecoveryEvent.QUICKSTEP_REPLY
        } else RecoveryEvent.QUICKSTEP_SKIP
        HomeDiagnostics.record(event, SystemClock.elapsedRealtime() - at, trace.copy(result = result))
    }

    private fun afterLayout(view: View, source: IconSource, initial: IconSelection, target: () -> IconSelection, send: (IconSelection) -> Unit) {
        var listener: OneShotPreDrawListener? = null
        var last = initial
        var done = false
        val timeout = Runnable {
            if (!done) {
                done = true
                listener?.removeListener()
                cancelPending = null
                send(if (last.icon == null) last else IconSelection(QuickstepResult.LAYOUT_CHANGED))
            }
        }
        fun checkFrame(remaining: Int) {
            listener = view.doOnPreDraw {
                if (done) return@doOnPreDraw
                last = target()
                if (remaining > 1 && last.awaitPlacement(source)) {
                    checkFrame(remaining - 1)
                } else {
                    done = true
                    main.removeCallbacks(timeout)
                    cancelPending = null
                    send(last)
                }
            }
            view.postInvalidateOnAnimation()
        }
        cancelPending = {
            main.removeCallbacks(timeout)
            timeout.run()
        }
        main.postDelayed(timeout, 400L)
        checkFrame(3)
    }

    @MainThread
    fun onHome(activity: Activity, intent: Intent, initial: Boolean, ready: () -> QuickstepResult?): Boolean {
        if (intent.action != Intent.ACTION_MAIN || !intent.hasCategory(Intent.CATEGORY_HOME)) return false
        cancelTransition()
        val hasContract = runCatching { intent.hasExtra(CONTRACT) }.getOrDefault(false)
        if (!hasContract) {
            if (enabled && journey.current != null) {
                journey.homeWithoutContract()
                HomeDiagnostics.record(RecoveryEvent.HOME_WITHOUT_CONTRACT)
            }
            return false
        }
        val start = SystemClock.elapsedRealtime()
        val trace = QuickstepTrace(++sequence, journey.current?.source)
        fun reject(reason: QuickstepResult): Boolean {
            finish(trace, reason, start)
            return false
        }
        try {
            val contract = intent.getBundleExtra(CONTRACT)
            intent.removeExtra(CONTRACT)
            if (contract == null || contract.isEmpty) {
                journey.homeWithoutContract()
                return reject(QuickstepResult.INVALID)
            }
            if (!enabled) return reject(QuickstepResult.DISABLED)
            if (!isHome) return reject(QuickstepResult.NOT_HOME)
            if (!contract.getBoolean(ENABLED, true)) return reject(QuickstepResult.UNSUPPORTED)
            val user = BundleCompat.getParcelable(contract, Intent.EXTRA_USER, UserHandle::class.java) ?: return reject(QuickstepResult.INVALID)
            if (intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK == 0 || intent.component != activity.componentName ||
                !activity.permitsRecentsCaller(initial, user)
            ) return reject(QuickstepResult.CALLER)
            val task = BundleCompat.getParcelable(contract, Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java) ?: return reject(QuickstepResult.INVALID)
            val callback = BundleCompat.getParcelable(contract, CALLBACK, Message::class.java) ?: return reject(QuickstepResult.INVALID)
            val token = callback.obj as? ParcelUuid ?: return reject(QuickstepResult.INVALID)
            val recipient = callback.replyTo ?: return reject(QuickstepResult.INVALID)
            requests++
            HomeDiagnostics.record(RecoveryEvent.QUICKSTEP_REQUEST, trace = trace)
            journey.refusal(task.packageName, user, start)?.let {
                if (it == QuickstepResult.EXPIRED) journey.clear()
                finish(trace, it, start)
                return true
            }
            val launch = journey.current ?: return reject(QuickstepResult.NO_LAUNCH)
            journey.consume(launch)
            val decor = activity.window.decorView
            fun target(): IconSelection {
                if (activity.isFinishing || activity.isDestroyed || !isHome || !enabled) {
                    return IconSelection(QuickstepResult.LAYOUT_CHANGED)
                }
                ready()?.let { return IconSelection(it) }
                return resolve(decor, launch, task.className)
            }
            fun send(choice: IconSelection) {
                val icon = choice.icon ?: return finish(trace, choice.result, start)
                val frame = icon.frame
                val position = RectF(frame.left.toFloat(), frame.top.toFloat(), (frame.left + frame.size).toFloat(), (frame.top + frame.size).toFloat())
                val outcome = try {
                    recipient.send(Message.obtain().apply {
                        obj = token
                        data = Bundle().apply { putParcelable(POSITION, position) }
                    })
                    QuickstepResult.REPLIED
                } catch (_: Exception) {
                    QuickstepResult.SEND_FAILED
                }
                finish(trace.copy(destination = icon.source, match = choice.match), outcome, start)
            }
            val choice = target()
            if (choice.icon == null || choice.icon.source == IconSource.STRIP || launch.source == IconSource.STRIP) {
                afterLayout(decor, launch.source, choice, ::target, ::send)
            } else send(choice)
            return true
        } catch (_: Exception) {
            return reject(QuickstepResult.INVALID)
        }
    }
}
