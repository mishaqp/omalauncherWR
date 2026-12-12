package dev.omalauncher.system

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.R

internal enum class SystemGesture(val id: String, val title: Int, private val action: Int) {
    Recents("system:recents", R.string.gestures_recents, AccessibilityService.GLOBAL_ACTION_RECENTS),
    Notifications("system:notifications", R.string.gestures_notifications, AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS),
    QuickSettings("system:quick-settings", R.string.gestures_quick_settings, AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS),
    ;

    fun perform(declared: Boolean, disabled: Boolean, send: ((Int) -> Boolean)?): GestureResult {
        if (!declared) return GestureResult.Unavailable
        if (disabled) return GestureResult.Disabled
        if (send == null) return GestureResult.NeedsAccess
        return if (runCatching { send(action) }.getOrDefault(false)) GestureResult.Done else GestureResult.Unavailable
    }

    companion object {
        fun named(id: String?) = entries.firstOrNull { it.id == id }
    }
}

internal enum class GestureResult { Done, Disabled, NeedsAccess, Unavailable }

class ScreenLock : AccessibilityService() {
    @MainThread
    override fun onServiceConnected() {
        connected = this
    }

    @MainThread
    override fun onUnbind(intent: Intent?): Boolean {
        if (connected === this) connected = null
        return super.onUnbind(intent)
    }

    @MainThread
    override fun onDestroy() {
        if (connected === this) connected = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    companion object {
        private var connected by mutableStateOf<ScreenLock?>(null)

        @Volatile private var declaredHere: Boolean? = null

        val on: Boolean get() = connected != null

        fun declared(context: Context): Boolean =
            declaredHere ?: runCatching { context.packageManager.getServiceInfo(ComponentName(context, ScreenLock::class.java), 0) }.isSuccess.also { declaredHere = it }

        @MainThread
        fun lock(): Boolean = runCatching { connected?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true }.getOrDefault(false)

        @MainThread
        internal fun perform(context: Context, gesture: SystemGesture): GestureResult =
            gesture.perform(declared(context), SystemSafety.disabled(context), connected?.let { it::performGlobalAction })

        fun settings(): Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
