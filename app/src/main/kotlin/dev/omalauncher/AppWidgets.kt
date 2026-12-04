package dev.omalauncher

import android.app.Activity
import android.app.ActivityManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.LauncherApps
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.util.Log
import android.util.SizeF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import kotlin.math.abs
import java.lang.ref.WeakReference
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.createBitmap
import dev.omalauncher.upgrade.writeAtomically
import dev.omalauncher.widgets.AndroidWidget
import dev.omalauncher.widgets.KwgtHomeFrames
import dev.omalauncher.widgets.Screen
import dev.omalauncher.widgets.WidgetLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil

class AppWidgetCatalog(
    private val context: Context,
) {
    private val manager = AppWidgetManager.getInstance(context)
    private val views = mutableMapOf<Int, WeakReference<HomeWidgetView>>()
    internal val homeFrames = KwgtHomeFrames()
    private val host = object : AppWidgetHost(context, HOST_ID) {
        override fun onProvidersChanged() = reload()
        override fun onCreateView(context: Context, appWidgetId: Int, appWidget: AppWidgetProviderInfo): AppWidgetHostView =
            HomeWidgetView(context).also { views[appWidgetId] = WeakReference(it) }

        fun releaseViews() = clearViews()
    }
    private val me = Process.myUserHandle()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var started = false
    private var visibleHomes = 0
    private var refreshing: Job? = null
    private val pending = File(context.noBackupFilesDir, "pending-app-widgets")
    var loaded by mutableStateOf(false)
        private set

    var providers by mutableStateOf(emptyList<AppWidgetProviderInfo>())
        private set

    fun start() {
        if (started) return
        started = true
        context.getSystemService(LauncherApps::class.java)?.registerCallback(
            object : LauncherApps.Callback() {
                override fun onPackageAdded(packageName: String, user: UserHandle) = changed(user)

                override fun onPackageRemoved(packageName: String, user: UserHandle) = changed(user)

                override fun onPackageChanged(packageName: String, user: UserHandle) = changed(user)

                override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = changed(user)

                override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) = changed(user)
            },
        )
        reload()
    }

    private fun changed(user: UserHandle) {
        if (user == me) reload()
    }

    private fun reload() {
        refreshing?.cancel()
        refreshing = scope.launch {
            val listed = withContext(Dispatchers.IO) {
                runCatching { manager.getInstalledProvidersForProfile(me).filter(::homeProvider) }
                    .onFailure { Log.w(TAG, "cannot list widgets", it) }.getOrNull()
            }
            if (listed != null) providers = listed
            loaded = true
        }
    }

    private fun homeProvider(info: AppWidgetProviderInfo) =
        info.profile == me && info.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 && info.provider.packageName != context.packageName

    internal fun resolve(component: ComponentName): AppWidgetProviderInfo? =
        runCatching { manager.getInstalledProvidersForPackage(component.packageName, me).firstOrNull { it.provider == component && homeProvider(it) } }.getOrNull()

    internal fun reserved(request: String): Int? =
        File(pending, request).takeIf { it.isFile }?.readText()?.toIntOrNull()?.takeIf { it > 0 }

    internal fun reserve(request: String): Int {
        reserved(request)?.let { return it }
        val id = host.allocateAppWidgetId()
        try {
            writeAtomically(File(pending, request), id.toString().toByteArray())
        } catch (e: Exception) {
            delete(id)
            throw e
        }
        return id
    }

    internal fun finishRequest(request: String, id: Int, placed: Boolean) {
        runCatching {
            if (reserved(request) != id) return
            if (!placed) host.deleteAppWidgetId(id)
            File(pending, request).delete()
        }.onFailure { Log.w(TAG, "cannot finish a widget reservation", it) }
    }

    fun cleanExpiredRequests(keep: Set<Int>) {
        val tasks = context.getSystemService(ActivityManager::class.java) ?: return
        val adding = runCatching {
            tasks.appTasks.any {
                val info = it.taskInfo
                info == null || info.baseIntent?.component?.className == AddWidgetActivity::class.java.name
            }
        }.getOrNull()
        if (adding != false) return
        val now = System.currentTimeMillis()
        for (record in pending.listFiles().orEmpty()) {
            if (now - record.lastModified() < MAX_PENDING_AGE) continue
            runCatching {
                val id = record.readText().toIntOrNull()?.takeIf { it > 0 }
                if (id != null && id !in keep) host.deleteAppWidgetId(id)
                record.delete()
            }.onFailure { Log.w(TAG, "cannot clean up a widget reservation", it) }
        }
    }

    fun startListening(window: Window) {
        homeFrames.start(window)
        if (visibleHomes++ > 0) return
        runCatching { host.startListening() }.onFailure { Log.w(TAG, "cannot listen for widget updates", it) }
    }

    fun stopListening(window: Window) {
        homeFrames.stop(window)
        visibleHomes = (visibleHomes - 1).coerceAtLeast(0)
        if (visibleHomes != 0) return
        runCatching { host.stopListening() }
    }

    fun homeDestroyed() {
        if (visibleHomes != 0) return
        host.releaseViews()
        views.clear()
    }

    internal fun liveWidget(id: Int): AppWidgetHostView? = views[id]?.get()

    fun info(id: Int): AppWidgetProviderInfo? = runCatching { manager.getAppWidgetInfo(id) }.getOrNull()

    fun provider(component: ComponentName) = providers.firstOrNull { it.provider == component }

    fun boundInfo(widget: AndroidWidget): AppWidgetProviderInfo? =
        info(widget.id)?.takeIf { it.provider == widget.provider && it.profile == me }

    fun cancelTouch(id: Int) {
        views[id]?.get()?.cancelTouch()
    }

    fun delete(id: Int) {
        views.remove(id)
        if (id > 0) runCatching { host.deleteAppWidgetId(id) }.onFailure { Log.w(TAG, "cannot delete widget $id", it) }
    }

    fun bind(
        id: Int,
        info: AppWidgetProviderInfo,
    ): Boolean = runCatching { manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null) }.getOrDefault(false)

    fun bindIntent(
        id: Int,
        info: AppWidgetProviderInfo,
    ): Intent? {
        val intent = Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)
        val pm = context.packageManager
        val flags = PackageManager.MATCH_SYSTEM_ONLY or PackageManager.MATCH_DEFAULT_ONLY
        val candidates = pm.queryIntentActivities(intent, flags).mapNotNull { match ->
            val activity = match.activityInfo ?: return@mapNotNull null
            val appFlags = activity.applicationInfo.flags
            if (!activity.exported || appFlags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0) return@mapNotNull null
            ComponentName(activity.packageName, activity.name)
        }.distinct()
        val handler = candidates.singleOrNull() ?: pm.resolveActivity(intent, flags)?.activityInfo?.let {
            ComponentName(it.packageName, it.name).takeIf(candidates::contains)
        } ?: return null
        return intent.setComponent(handler)
    }

    fun needsConfiguring(info: AppWidgetProviderInfo) = needsAppWidgetConfiguration(info, Build.VERSION.SDK_INT)

    fun reconfigurable(info: AppWidgetProviderInfo) = info.configure != null && info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0

    fun configure(
        activity: Activity,
        id: Int,
        requestCode: Int,
    ): Boolean =
        runCatching { host.startAppWidgetConfigureActivityForResult(activity, id, 0, requestCode, null) }
            .onFailure { Log.w(TAG, "cannot configure widget $id", it) }
            .isSuccess

    fun createView(
        context: Context,
        id: Int,
        info: AppWidgetProviderInfo,
    ): AppWidgetHostView = host.createView(context, id, info)

    suspend fun preview(
        info: AppWidgetProviderInfo,
        maxPx: Int,
    ): ImageBitmap? =
        withContext(Dispatchers.IO) {
            val density = context.resources.displayMetrics.densityDpi
            runCatching { (info.loadPreviewImage(context, density) ?: info.loadIcon(context, density))?.let { bitmap(it, maxPx) } }.getOrNull()
        }

    private fun bitmap(
        d: Drawable,
        maxPx: Int,
    ): ImageBitmap {
        val w = d.intrinsicWidth.takeIf { it > 0 } ?: maxPx
        val h = d.intrinsicHeight.takeIf { it > 0 } ?: maxPx
        val scale = minOf(1f, maxPx.toFloat() / maxOf(w, h))
        val bmp = createBitmap((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
        d.setBounds(0, 0, bmp.width, bmp.height)
        d.draw(Canvas(bmp))
        return bmp.asImageBitmap()
    }

    fun item(
        id: Int,
        info: AppWidgetProviderInfo,
        page: Int,
        layout: WidgetLayout,
        screen: Screen = layout.screen,
    ): AndroidWidget {
        val metrics = context.resources.displayMetrics
        val columns = layout.columnsOf(screen)
        val current = layout.screen == screen
        val geometry =
            layout.geometry.takeIf { current } ?: run {
                val gap = Math.round(6 * metrics.density)
                val cell = (metrics.widthPixels - gap) / columns.toFloat()
                Triple(cell, cell, gap)
            }
        val rows = layout.grid?.second?.takeIf { current && it > 0 } ?: Int.MAX_VALUE
        val padding = Rect()
        AppWidgetHostView.getDefaultPaddingForWidget(context, info.provider, padding)
        val size = widgetGridSize(
            info, geometry, columns to rows, current && layout.turned,
            (padding.left + padding.right) to (padding.top + padding.bottom),
            target = if (Build.VERSION.SDK_INT >= 31) info.targetCellWidth to info.targetCellHeight else null,
            maxResize = if (Build.VERSION.SDK_INT >= 31) info.maxResizeWidth to info.maxResizeHeight else null,
        )
        return AndroidWidget(id, page, info.provider, label(info), size.initial, size.minimum)
    }

    fun label(info: AppWidgetProviderInfo): String = runCatching { info.loadLabel(context.packageManager) }.getOrNull() ?: info.provider.shortClassName

    companion object {
        private const val TAG = "AppWidgets"

        private const val HOST_ID = 1024
        private const val MAX_PENDING_AGE = 24 * 60 * 60 * 1000L
    }
}

internal fun needsAppWidgetConfiguration(info: AppWidgetProviderInfo, sdk: Int): Boolean {
    val optional = AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL or AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
    return info.configure != null && (sdk < 31 || info.widgetFeatures and optional != optional)
}

internal data class WidgetGridSize(
    val initial: Pair<Int, Int>,
    val minimum: Pair<Int, Int>,
)

internal fun widgetGridSize(
    info: AppWidgetProviderInfo,
    geometry: Triple<Float, Float, Int>,
    grid: Pair<Int, Int>,
    turned: Boolean,
    padding: Pair<Int, Int>,
    target: Pair<Int, Int>? = null,
    maxResize: Pair<Int, Int>? = null,
): WidgetGridSize {
    val (cellW, cellH, gap) = geometry
    val (columns, rows) = grid
    val (widthLimit, heightLimit) = if (turned) rows to columns else grid
    fun span(px: Int, pad: Int, cell: Float) = ceil((px.toDouble() + pad + gap) / cell.coerceAtLeast(1f)).toInt().coerceAtLeast(1)
    fun width(px: Int) = span(px, padding.first, cellW)
    fun height(px: Int) = span(px, padding.second, cellH)
    fun logical(w: Int, h: Int) = if (turned) minOf(h, columns) to minOf(w, rows) else minOf(w, columns) to minOf(h, rows)

    val horizontal = info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0
    val vertical = info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0
    val minW = width(info.minResizeWidth.takeIf { horizontal && it in 1..info.minWidth } ?: info.minWidth)
    val minH = height(info.minResizeHeight.takeIf { vertical && it in 1..info.minHeight } ?: info.minHeight)
    val maxW = maxResize?.first?.takeIf { horizontal && it > 0 && it >= info.minWidth }?.let(::width) ?: widthLimit
    val maxH = maxResize?.second?.takeIf { vertical && it > 0 && it >= info.minHeight }?.let(::height) ?: heightLimit
    val (w, h) = target?.takeIf { (w, h) -> w in minW..minOf(maxW, widthLimit) && h in minH..minOf(maxH, heightLimit) }
        ?: (width(info.minWidth) to height(info.minHeight))
    return WidgetGridSize(logical(w, h), logical(minOf(minW, w), minOf(minH, h)))
}

private class HomeWidgetView(context: Context) : AppWidgetHostView(context) {
    private var touchStarted: Long? = null
    private var cancelled = false
    private var axes = 0
    private var downX = 0f
    private var downY = 0f

    private fun scrollAxes(view: View, x: Float, y: Float): Int {
        if (view.visibility != View.VISIBLE || x < 0 || y < 0 || x >= view.width || y >= view.height) return 0
        var result = if (view.canScrollVertically(-1) || view.canScrollVertically(1)) VERTICAL else 0
        if (view.canScrollHorizontally(-1) || view.canScrollHorizontally(1)) result = result or HORIZONTAL
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                val childX = x + view.scrollX - child.x
                val childY = y + view.scrollY - child.y
                if (child.visibility != View.VISIBLE || childX < 0 || childY < 0 || childX >= child.width || childY >= child.height) continue
                result = result or scrollAxes(child, childX, childY)
                break
            }
        }
        return result
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touchStarted = event.downTime
            cancelled = false
            downX = event.x
            downY = event.y
            axes = scrollAxes(this, downX, downY)
            if (axes != 0) parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (cancelled) return true
        if (event.actionMasked == MotionEvent.ACTION_MOVE && axes != 0) {
            val dx = abs(event.x - downX)
            val dy = abs(event.y - downY)
            val axis = if (dx > dy) HORIZONTAL else VERTICAL
            if (maxOf(dx, dy) > android.view.ViewConfiguration.get(context).scaledTouchSlop && axes and axis == 0) {
                parent?.requestDisallowInterceptTouchEvent(false)
                axes = 0
            }
        }
        val handled = super.dispatchTouchEvent(event)
        if (!handled || event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            touchStarted = null
            if (axes != 0) parent?.requestDisallowInterceptTouchEvent(false)
            axes = 0
        }
        return handled
    }

    fun cancelTouch() {
        val down = touchStarted ?: return
        touchStarted = null
        cancelled = true
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, downX, downY, 0)
        try {
            super.dispatchTouchEvent(event)
        } finally {
            event.recycle()
            if (axes != 0) parent?.requestDisallowInterceptTouchEvent(false)
            axes = 0
        }
    }

    companion object {
        private const val HORIZONTAL = 1
        private const val VERTICAL = 2
    }
}

fun sizeWidget(
    view: AppWidgetHostView,
    width: Float,
    height: Float,
) {
    if (Build.VERSION.SDK_INT >= 31) {
        view.updateAppWidgetSize(Bundle(), listOf(SizeF(width, height)))
    } else {
        @Suppress("DEPRECATION")
        view.updateAppWidgetSize(null, width.toInt(), height.toInt(), width.toInt(), height.toInt())
    }
}
