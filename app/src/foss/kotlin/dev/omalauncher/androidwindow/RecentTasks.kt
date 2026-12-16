package dev.omalauncher.androidwindow

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.TaskInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.view.Display
import java.io.ByteArrayOutputStream

@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
internal fun windowManagerService(): Any {
    val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
        .invoke(null, Context.WINDOW_SERVICE) as IBinder
    return Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", IBinder::class.java)
        .invoke(null, binder) ?: error("WINDOW_MANAGER_UNAVAILABLE")
}

@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
internal class RecentTasks(private val context: Context) {
    companion object {
        private const val USER_RANGE = 100000
        private const val STANDARD = 1
        private const val FULLSCREEN = 1
        private const val LOW_RESOLUTION = 2
        private const val MAX_EDGE = 256

        fun validate(context: Context, recent: RecentWindow): Boolean =
            RecentTasks(context).find(recent) != null
    }

    private data class Live(val entry: RecentWindow, val top: ComponentName, val lastActive: Long)

    private val am get() = checkNotNull(context.getSystemService(ActivityManager::class.java))
    private val windowManager by lazy { windowManagerService() }
    private val locked by lazy { Class.forName("android.view.IWindowManager").getMethod("isKeyguardLocked") }

    fun list(): List<RecentWindow> = try {
        query(null).sortedByDescending { it.lastActive }.take(WindowProtocol.MAX_RECENTS).map { it.entry }
    } catch (e: Exception) {
        throw IllegalStateException("RECENTS_UNAVAILABLE", e)
    }

    private fun find(entry: RecentWindow) = try {
        query(entry).singleOrNull()
    } catch (_: Exception) {
        null
    }

    @Suppress("DEPRECATION")
    private fun query(only: RecentWindow?): List<Live> {
        val user = ActivityManager::class.java.getMethod("getCurrentUser").invoke(null) as Int
        if (context.applicationInfo.uid / USER_RANGE != user ||
            am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE ||
            locked.invoke(windowManager) != false
        ) return emptyList()
        val tasks = am.getRecentTasks(64, ActivityManager.RECENT_IGNORE_UNAVAILABLE)
        val running = am.runningAppProcesses.orEmpty()
        return tasks.mapNotNull { task ->
            if (only != null && task.taskId != only.taskId) return@mapNotNull null
            val top = task.topActivity ?: return@mapNotNull null
            val pkg = top.packageName
            if (pkg == context.packageName || task.taskId <= 0 || !task.isRunning || task.numActivities < 1 ||
                task.baseActivity?.packageName != pkg || task.baseIntent.component?.packageName != pkg ||
                task.baseIntent.flags and Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS != 0 ||
                task.field("userId") != user || task.field("displayId") != Display.DEFAULT_DISPLAY ||
                !standard(task)
            ) return@mapNotNull null
            val info = if (Build.VERSION.SDK_INT >= 30) {
                task.field("topActivityInfo") as? ActivityInfo ?: return@mapNotNull null
            } else {
                context.packageManager.getActivityInfo(top, 0)
            }
            val uid = info.applicationInfo.uid
            if (info.packageName != pkg || uid == context.applicationInfo.uid || uid / USER_RANGE != user ||
                !Process.isApplicationUid(uid) || (Build.VERSION.SDK_INT >= 36 && task.field("effectiveUid") != uid) ||
                running.none { it.uid == uid && it.processName == info.processName && it.pkgList?.contains(pkg) == true }
            ) return@mapNotNull null
            val component = launcher(task, pkg, uid) ?: return@mapNotNull null
            val entry = RecentWindow(task.taskId, component, uid)
            if (only != null && entry != only) return@mapNotNull null
            Live(entry, top, task.field("lastActiveTime") as Long)
        }
    }

    private fun standard(task: TaskInfo): Boolean {
        if (Build.VERSION.SDK_INT >= 37 && task.field("isRealActivityAppLockEnabled") != false) return false
        val window = if (Build.VERSION.SDK_INT >= 31) {
            if (task.field("parentTaskId") != -1) return false
            task
        } else {
            task.field("configuration")?.field("windowConfiguration") ?: return false
        }
        return window.get("getActivityType") == STANDARD && window.get("getWindowingMode") == FULLSCREEN
    }

    @Suppress("DEPRECATION")
    private fun launcher(task: TaskInfo, pkg: String, uid: Int): ComponentName? {
        val filter = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val preferred = task.origActivity ?: task.baseIntent.component
        var fallback: ComponentName? = null
        for (match in context.packageManager.queryIntentActivities(filter, 0)) {
            val info = match.activityInfo ?: continue
            val app = info.applicationInfo ?: continue
            if (info.packageName != pkg || app.uid != uid || !app.enabled || !info.enabled ||
                !info.exported || !info.permission.isNullOrEmpty() ||
                app.flags and (ApplicationInfo.FLAG_SUSPENDED or ApplicationInfo.FLAG_STOPPED) != 0 ||
                info.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0
            ) continue
            val component = ComponentName(pkg, info.name)
            if (component == preferred) return component
            if (fallback == null) fallback = component
        }
        return fallback
    }

    fun thumbnail(entry: RecentWindow): ByteArray? {
        val task = find(entry) ?: return null
        return try {
            val snapshot = snapshot(entry.taskId) ?: return null
            val bytes = read(snapshot, task.top) ?: return null
            bytes.takeIf { find(entry)?.top == task.top }
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null
        }
    }

    private fun snapshot(id: Int): Any? {
        val api = Class.forName("android.app.IActivityTaskManager")
        val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
        if (Build.VERSION.SDK_INT >= 37) {
            val manager = api.getMethod("getTaskSnapshotManager").invoke(atm)
            return Class.forName("android.window.ITaskSnapshotManager")
                .getMethod("getTaskSnapshot", Integer.TYPE, java.lang.Long.TYPE, Integer.TYPE)
                .invoke(manager, id, -1L, LOW_RESOLUTION)
        }
        val get = try {
            api.getMethod("getTaskSnapshot", Integer.TYPE, java.lang.Boolean.TYPE)
        } catch (_: NoSuchMethodException) {
            return api.getMethod("getTaskSnapshot", Integer.TYPE, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
                .invoke(atm, id, true, false)
        }
        return get.invoke(atm, id, true)
    }

    private fun read(snapshot: Any, top: ComponentName): ByteArray? {
        fun matches() = snapshot.get("isRealSnapshot") == true && snapshot.get("getTopActivityComponent") == top
        if (Build.VERSION.SDK_INT >= 37) {
            try {
                if (!matches() || snapshot.get("hasProtectedContent") != false) return null
                return encode(snapshot.get("wrapToBitmap") as? Bitmap)
            } finally {
                snapshot.get("closeBuffer")
            }
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val buffer = snapshot.get("getHardwareBuffer") as? HardwareBuffer ?: return null
            buffer.use {
                if (!matches() || buffer.usage and HardwareBuffer.USAGE_PROTECTED_CONTENT != 0L) return null
                return encode(Bitmap.wrapHardwareBuffer(buffer, snapshot.get("getColorSpace") as? ColorSpace))
            }
        }
        val graphic = snapshot.get("getSnapshot") ?: return null
        try {
            val usage = graphic.get("getUsage") as Int
            if (!matches() || usage.toLong() and HardwareBuffer.USAGE_PROTECTED_CONTENT != 0L) return null
            val wrap = Bitmap::class.java.getMethod("wrapHardwareBuffer", graphic.javaClass, ColorSpace::class.java)
            return encode(wrap.invoke(null, graphic, snapshot.get("getColorSpace")) as? Bitmap)
        } finally {
            graphic.get("destroy")
        }
    }

    private fun encode(source: Bitmap?): ByteArray? {
        source ?: return null
        val width = source.width
        val height = source.height
        val bitmap = try {
            if (width !in 2..4096 || height !in 2..4096 || width * height > 4_194_304) return null
            source.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        } finally {
            source.recycle()
        }
        val edge = maxOf(width, height, MAX_EDGE)
        val scaled = try {
            Bitmap.createScaledBitmap(bitmap, (width * MAX_EDGE / edge).coerceAtLeast(1),
                (height * MAX_EDGE / edge).coerceAtLeast(1), true)
        } finally {
            if (edge > MAX_EDGE) bitmap.recycle()
        }
        try {
            val out = ByteArrayOutputStream(16 * 1024)
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, 80, out) || out.size() !in 1..90 * 1024) return null
            return out.toByteArray()
        } finally {
            scaled.recycle()
        }
    }

    private fun Any.field(key: String) = javaClass.getField(key).get(this)
    private fun Any.get(method: String) = javaClass.getMethod(method).invoke(this)
}
