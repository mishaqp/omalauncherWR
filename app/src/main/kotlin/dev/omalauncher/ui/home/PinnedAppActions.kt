package dev.omalauncher.ui.home

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Process
import android.os.UserManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntRect
import androidx.lifecycle.lifecycleScope
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.system.SystemActions
import dev.omalauncher.ui.ConfirmDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun canStopPinnedApp(
    enabled: Boolean,
    currentProfile: Boolean,
    ownPackage: String,
    targetPackage: String,
    system: Boolean,
) = enabled && currentProfile && !system && targetPackage.isNotBlank() && targetPackage != ownPackage

private fun Context.stopAllowed(app: AndroidApp): Boolean {
    val target = app.component.packageName
    val current = app.profile == null && !app.clone && app.user == Process.myUserHandle()
    if (!canStopPinnedApp(SystemActions.stopEnabled(this), current, packageName, target, app.system)) return false
    val info = runCatching { packageManager.getApplicationInfo(target, 0) }.getOrNull() ?: return false
    return info.uid != Process.myUid() && info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
}

private fun Context.windowsAvailable() =
    SystemActions.windowsEnabled(this) && packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)

internal fun freeformBounds(visible: IntRect): IntRect? {
    val dx = visible.width / 10
    val dy = visible.height / 8
    if (dx <= 0 || dy <= 0) return null
    return IntRect(visible.left + dx, visible.top + dy, visible.right - dx, visible.bottom - dy)
}

private fun Activity.openInWindow(app: AndroidApp): Boolean =
    runCatching {
        if (!windowsAvailable()) return false
        val users = getSystemService(UserManager::class.java)
        val user = if (app.profile == null) Process.myUserHandle() else users.getUserForSerialNumber(app.profile)
        if (user == null || user != app.user || users.isQuietModeEnabled(user)) return false
        val visible = Rect()
        window.decorView.getWindowVisibleDisplayFrame(visible)
        val bounds = freeformBounds(IntRect(visible.left, visible.top, visible.right, visible.bottom)) ?: return false
        val options = ActivityOptions.makeBasic().setLaunchBounds(Rect(bounds.left, bounds.top, bounds.right, bounds.bottom))
        getSystemService(LauncherApps::class.java).startMainActivity(app.component, user, null, options.toBundle())
        true
    }.getOrDefault(false)

@Composable
internal fun pinnedAppActions(
    runtime: Runtime,
    app: AndroidApp,
    dismiss: () -> Unit,
    opened: () -> Unit,
): List<Pair<String, () -> Unit>> {
    val activity = LocalActivity.current as? ComponentActivity ?: return emptyList()
    val actions = mutableListOf<Pair<String, () -> Unit>>()
    if (!runtime.androidApps.paused(app.profile) && activity.windowsAvailable()) {
        val label = stringResource(R.string.system_app_window)
        actions.add(label to {
            dismiss()
            if (activity.openInWindow(app)) {
                runtime.usage.record(AppHit.Android(app).key)
                opened()
            } else {
                Toast.makeText(activity, R.string.system_app_window_failed, Toast.LENGTH_LONG).show()
            }
        })
    }
    if (activity.stopAllowed(app)) {
        var confirming by remember(app) { mutableStateOf(false) }
        val label = stringResource(R.string.system_app_stop)
        actions.add(label to { confirming = true })
        if (confirming) {
            val target = app.component.packageName
            ConfirmDialog(
                title = stringResource(R.string.system_app_stop_title, app.label),
                message = stringResource(R.string.system_app_stop_warning, target),
                confirm = label,
                onDismiss = { confirming = false },
            ) {
                if (!confirming) return@ConfirmDialog
                confirming = false
                dismiss()
                activity.lifecycleScope.launch {
                    val stopped =
                        try {
                            activity.stopAllowed(app) && SystemActions.stop(activity, target)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            false
                        }
                    if (!stopped) Toast.makeText(activity, R.string.system_app_stop_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    return actions
}
