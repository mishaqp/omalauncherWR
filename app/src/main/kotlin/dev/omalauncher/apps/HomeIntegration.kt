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
    val packageName: String
    fun frame(): IconFrame?
}

private const val CONTRACT = "gesture_nav_contract_v1"
private const val ENABLED = "gesture_nav_contract_enable"
private const val CALLBACK = "android.intent.extra.REMOTE_CALLBACK"
private const val POSITION = "gesture_nav_contract_icon_position"

private fun Activity.permitsRecentsCaller(): Boolean {
    if (Build.VERSION.SDK_INT < 35) return true
    val uid = currentCaller.uid
    return uid == -1 || checkPermission("android.permission.START_TASKS_FROM_RECENTS", -1, uid) == PackageManager.PERMISSION_GRANTED
}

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
    private var tapping: IconAnchor? = null
    private val journey = IconJourney<IconAnchor>()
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

    fun regainedFocus() {
        journey.regainedFocus(SystemClock.elapsedRealtime())
    }

    fun reset() {
        tapping = null
        journey.clear()
    }

    @MainThread
    fun fromIcon(anchor: IconAnchor, launch: () -> Unit) {
        tapping = anchor
        try {
            launch()
        } finally {
            tapping = null
        }
    }

    @MainThread
    fun prepare(intent: Intent, component: ComponentName): Bundle? {
        val anchor = tapping ?: return null
        tapping = null
        if (!enabled || !isHome || anchor.packageName != component.packageName) return null
        return runCatching {
            val rect = anchor.screenBounds() ?: return null
            val offset = IntArray(2)
            anchor.view.getLocationOnScreen(offset)
            val opts = ActivityOptions.makeScaleUpAnimation(
                anchor.view, rect.left - offset[0], rect.top - offset[1], rect.width(), rect.height(),
            ).toBundle()
            intent.sourceBounds = rect
            journey.start(component.packageName, SystemClock.elapsedRealtime(), anchor)
            opts
        }.getOrNull()
    }

    @MainThread
    fun onHome(activity: Activity, intent: Intent, visiblePage: Boolean): Boolean {
        if (!enabled || !isHome || intent.action != Intent.ACTION_MAIN || !intent.hasCategory(Intent.CATEGORY_HOME) ||
            intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK == 0 || intent.component != activity.componentName
        ) {
            reset()
            return false
        }
        var returning = false
        try {
            val contract = intent.getBundleExtra(CONTRACT) ?: return false
            intent.removeExtra(CONTRACT)
            if (!contract.getBoolean(ENABLED, true)) return false
            val user = BundleCompat.getParcelable(contract, Intent.EXTRA_USER, UserHandle::class.java)
            if (user != Process.myUserHandle()) return false
            val task = BundleCompat.getParcelable(contract, Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java) ?: return false
            val callback = BundleCompat.getParcelable(contract, CALLBACK, Message::class.java) ?: return false
            val token = callback.obj as? ParcelUuid ?: return false
            val recipient = callback.replyTo ?: return false
            if (!activity.permitsRecentsCaller()) return false
            returning = true
            requests++
            HomeDiagnostics.record(RecoveryEvent.QUICKSTEP_REQUEST)
            val anchor = journey.take(task.packageName, SystemClock.elapsedRealtime()) ?: return true
            if (!visiblePage || anchor.view.rootView !== activity.window.decorView) return true
            val rect = anchor.screenBounds() ?: return true
            val reply = Message.obtain().apply {
                obj = token
                data = Bundle().apply { putParcelable(POSITION, RectF(rect)) }
            }
            recipient.send(reply)
            replies++
            HomeDiagnostics.record(RecoveryEvent.QUICKSTEP_REPLY)
        } catch (_: Exception) {
            return returning
        } finally {
            reset()
        }
        return returning
    }
}
