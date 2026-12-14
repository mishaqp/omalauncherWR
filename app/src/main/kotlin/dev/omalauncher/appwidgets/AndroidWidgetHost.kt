package dev.omalauncher.appwidgets

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.widgets.AndroidWidgetItem
import java.io.File

internal enum class PlanBinding { Bound, Cancelled, Failed }

@MainThread
class AndroidWidgetHost(context: Context) {
    private val app = context.applicationContext
    private val users = app.getSystemService(UserManager::class.java)
    private val manager = app.getSystemService(AppWidgetManager::class.java)
    private val bindings = WidgetBindings(File(app.noBackupFilesDir, "android-widget-ids.json"))
    private val host by lazy {
        object : AppWidgetHost(app, 0x4f4d4c) {
            override fun onCreateView(context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo) = AndroidTileView(context)

            override fun onProvidersChanged() {
                generation++
            }

            override fun onAppWidgetRemoved(appWidgetId: Int) {
                generation++
            }

            fun detach() {
                try {
                    stopListening()
                } finally {
                    clearViews()
                }
            }
        }
    }

    private var plannedResult: ((PlanBinding) -> Boolean)? = null
    private var starts = 0
    private var listening = false
    private var completed by mutableStateOf(bindings.ready)
    var generation by mutableIntStateOf(0)
        private set
    var failed by mutableStateOf(false)
    val ready: AndroidWidgetItem? get() = completed

    fun consume() {
        runCatching { bindings.consume() }
            .onSuccess { completed = null }
            .onFailure { failed = true }
    }

    fun start() {
        if (++starts > 1) return
        if (bindings.ids.isNotEmpty()) listen()
        generation++
    }

    private fun listen() {
        if (starts == 0 || listening || manager == null) return
        listening = runCatching { host.startListening() }.isSuccess
    }

    fun stop() {
        if (starts == 0 || --starts > 0) return
        if (listening) runCatching { host.detach() }.onFailure { Log.w("widgets", "Unable to stop widget updates", it) }
        listening = false
        generation++
    }

    fun recover(restoring: Boolean) {
        if (!bindings.readable || manager == null) return
        if (plannedResult == null && (!restoring || bindings.pending?.planned == true)) cancel()
        val known = bindings.ids
        runCatching { host.appWidgetIds }.getOrNull()?.forEach { id ->
            if (id !in known) delete(id)
        }
    }

    fun hasUnusedBindings(keys: Set<String>) = bindings.hasUnusedBindings(keys)

    fun reconcile(keys: Set<String>) {
        runCatching { bindings.retain(keys) }
            .onSuccess { removed -> removed.forEach(::delete) }
            .onFailure { failed = true }
    }

    private fun delete(id: Int) {
        runCatching {
            if (id in host.appWidgetIds) host.deleteAppWidgetId(id)
        }.onFailure { Log.w("widgets", "Unable to release a widget ID", it) }
    }

    private fun cancel(reason: PlanBinding = PlanBinding.Cancelled) {
        runCatching { bindings.cancel() }.onSuccess { it?.let(::delete) }.onFailure { failed = true }
        val report = plannedResult
        plannedResult = null
        report?.invoke(reason)
    }

    private fun profile(serial: Long): UserHandle {
        val user = requireNotNull(users.getUserForSerialNumber(serial))
        check(users.isUserUnlocked(user) && !users.isQuietModeEnabled(user))
        return user
    }

    private fun info(item: AndroidWidgetItem, id: Int): AppWidgetProviderInfo {
        check(id in host.appWidgetIds)
        val info = requireNotNull(manager?.getAppWidgetInfo(id))
        check(info.provider == ComponentName.unflattenFromString(item.provider) && info.profile == profile(item.profile))
        return info
    }

    internal fun dimensions(item: AndroidWidgetItem): WidgetDimensions? {
        val id = bindings.id(item) ?: return null
        return runCatching { info(item, id).dimensions(app) }.getOrNull()
    }

    fun view(context: Context, item: AndroidWidgetItem): AppWidgetHostView? {
        if (!listening) return null
        val id = bindings.id(item) ?: return null
        return runCatching { host.createView(context, id, info(item, id)) }.getOrNull()
    }

    internal fun bindPlanned(activity: Activity, item: AndroidWidgetItem, result: (PlanBinding) -> Boolean) {
        require(bindings.readable && bindings.pending == null && plannedResult == null && bindings.id(item) == null) {
            "Finish the pending Android widget setup first."
        }
        plannedResult = result
        begin(activity, item)
    }

    internal fun cancelPlanned(key: String) {
        if (bindings.pending?.item?.key == key && plannedResult != null) cancel()
    }

    fun bind(activity: Activity, item: AndroidWidgetItem) {
        if (bindings.ready != null || plannedResult != null) {
            failed = true
            generation++
            return
        }
        if (bindings.pending != null) cancel()
        begin(activity, item)
    }

    @Suppress("DEPRECATION")
    private fun begin(activity: Activity, item: AndroidWidgetItem) {
        failed = false
        var allocated = 0
        try {
            val service = checkNotNull(manager)
            check(bindings.readable)
            val component = requireNotNull(ComponentName.unflattenFromString(item.provider))
            val user = profile(item.profile)
            check(service.getInstalledProvidersForPackage(component.packageName, user).any {
                it.provider == component && it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 &&
                    (plannedResult == null || it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0)
            })
            val prior = bindings.id(item)
            if (prior != null && prior in host.appWidgetIds) {
                val current = service.getAppWidgetInfo(prior)
                if (current != null && current.provider == component && current.profile == user) {
                    listen()
                    generation++
                    failed = !listening
                    return
                }
            }
            allocated = host.allocateAppWidgetId()
            val attempt = bindings.begin(item, allocated, planned = plannedResult != null)
            val options = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
            }
            val allowed = try {
                service.bindAppWidgetIdIfAllowed(allocated, user, component, options)
            } catch (_: SecurityException) {
                false
            }
            if (allowed) {
                advance(activity, attempt)
            } else {
                val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, allocated)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, component)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, user)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options)
                activity.startActivityForResult(intent, attempt.request)
            }
        } catch (_: Exception) {
            if (allocated > 0 && allocated !in bindings.ids) delete(allocated)
            cancel(PlanBinding.Failed)
            failed = true
        }
    }

    fun result(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        val attempt = bindings.awaiting(requestCode) ?: return false
        try {
            if (resultCode != Activity.RESULT_OK || attempt.planned && plannedResult == null) {
                cancel()
            } else {
                val returnedId = data?.takeIf { it.hasExtra(AppWidgetManager.EXTRA_APPWIDGET_ID) }
                    ?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
                check(attempt.accepts(returnedId))
                advance(activity, attempt)
            }
        } catch (_: Exception) {
            cancel(PlanBinding.Failed)
            failed = true
        }
        return true
    }

    private fun advance(activity: Activity, attempt: BindingAttempt) {
        val info = info(attempt.item, attempt.id)
        if (attempt.stage == BindingStage.Bind && info.configure != null) {
            val configure = bindings.configure()
            host.startAppWidgetConfigureActivityForResult(activity, configure.id, 0, configure.request, null)
            return
        }
        bindings.finish()?.let(::delete)
        listen()
        generation++
        if (attempt.planned) {
            val report = plannedResult
            plannedResult = null
            val placed = runCatching { report?.invoke(PlanBinding.Bound) == true }.getOrDefault(false)
            if (!placed) bindings.discard(attempt.binding)?.let(::delete)
        } else completed = attempt.item
    }
}
