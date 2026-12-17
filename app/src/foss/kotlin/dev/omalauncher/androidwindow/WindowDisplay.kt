package dev.omalauncher.androidwindow

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.util.Log
import android.view.Display
import android.view.Surface
import java.lang.reflect.Proxy

private const val SHELL = "com.android.shell"
private const val SUPPORTS_TOUCH = 1 shl 6
private const val DESTROY_ON_REMOVAL = 1 shl 8
private const val TRUSTED = 1 shl 10
private const val USER_RANGE = 100000
private const val MOVE_TO_PRIMARY = 1
private const val DESTROY_CONTENT = 2

private fun diagnostic(code: String, e: Throwable) {
    Log.w("WindowDisplay", "$code API ${Build.VERSION.SDK_INT} ${(e.cause ?: e).javaClass.name}")
}

private inline fun <T> platform(code: String, action: () -> T): T = try {
    action()
} catch (e: Exception) {
    diagnostic(code, e)
    throw IllegalStateException(code, e)
} catch (e: LinkageError) {
    diagnostic(code, e)
    throw IllegalStateException(code, e)
}

@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
internal fun recoverReturnedTask(context: Context, task: RecentWindow, token: IBinder): Boolean {
    if (Build.VERSION.SDK_INT < 37 || task.taskId <= 0 ||
        (Process.myUid() != Process.ROOT_UID && Process.myUid() != Process.SHELL_UID) ||
        !Process.isApplicationUid(task.uid) || task.uid == context.applicationInfo.uid ||
        task.component.packageName == context.packageName
    ) return false
    return runCatching {
        val user = ActivityManager::class.java.getMethod("getCurrentUser").invoke(null) as Int
        if (context.applicationInfo.uid / USER_RANGE != user || task.uid / USER_RANGE != user) return false
        val tracker = DisplayTasks(Display.DEFAULT_DISPLAY, user)
        val current = tracker.windows().singleOrNull {
            it.matchesRecovery(task.taskId, task.component.packageName, task.uid)
        } ?: return false
        if (current.binder !== token) return false
        tracker.setHidden(checkNotNull(current.token), false)
        true
    }.onFailure { diagnostic("TASK_RECOVERY", it) }.getOrDefault(false)
}

@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
internal class WindowDisplay(
    private val context: Context,
    private val onOwned: () -> Unit,
    private val onClosed: (String?) -> Unit,
) {
    private val handler = Handler(checkNotNull(Looper.myLooper()))
    private var display: VirtualDisplay? = null
    private var tasks: DisplayTasks? = null
    private var owner: DisplayTask? = null
    private var borrowed: DisplayTask? = null
    private var hiddenToken: Any? = null
    private var attached = false
    private var active = false
    private var reported = false
    private var target = ""
    private var targetUid = -1
    private val changed = Runnable { inspect(false) }
    private val verify = Runnable { inspect(true) }

    val displayId: Int get() = display?.display?.displayId ?: Display.INVALID_DISPLAY
    val taskId: Int? get() = owner?.leaf
    val recoveryToken: IBinder? get() = if (Build.VERSION.SDK_INT >= 37) borrowed?.binder else null
    fun acceptsInput(start: Boolean): Boolean {
        if (start && attached && !active && !reported && owner != null) inspect(false)
        return attached && active && !reported
    }

    private fun finish(reason: String?) {
        if (display == null || reported) return
        reported = true
        onClosed(reason)
    }

    private fun inspect(deadline: Boolean) {
        val tracker = tasks ?: return
        if (reported) return
        val visible = try {
            platform("TASK_QUERY") { tracker.windows() }
        } catch (_: Exception) {
            active = false
            if (!deadline && !handler.hasCallbacks(verify)) handler.postDelayed(verify, 250)
            if (owner == null) finish("TASK_QUERY")
            return
        }
        val previous = owner
        val current = if (previous == null) {
            visible.firstOrNull { it.matchesLaunch(target, targetUid) }
        } else {
            visible.firstOrNull { previous.sameTask(it) }
        }
        if (current == null) {
            active = false
            if (previous != null && visible.isEmpty()) {
                if (deadline) finish(null)
                else if (!handler.hasCallbacks(verify)) handler.postDelayed(verify, 250)
            } else if (previous == null && deadline) finish("TARGET_DISPLAY")
            return
        }
        handler.removeCallbacks(verify)
        if (previous == null) {
            owner = current
        }
        if (!attached) hideTask(current)
        active = attached && visible.first() === current && current.topPackage != null
        if (previous == null) onOwned()
    }

    private fun validate(component: ComponentName, recent: RecentWindow?): Pair<Int, Boolean> {
        val user = platform("PROFILE") {
            ActivityManager::class.java.getMethod("getCurrentUser").invoke(null) as Int
        }
        check(context.applicationInfo.uid / USER_RANGE == user) { "PROFILE" }
        check(component.packageName != context.packageName) { "APP_DENIED" }
        val activity = platform("APP_QUERY") {
            val filter = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(component.packageName)
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentActivities(filter, 0).firstOrNull { match ->
                val info = match.activityInfo ?: return@firstOrNull false
                val app = info.applicationInfo ?: return@firstOrNull false
                component.packageName == info.packageName && component.className == info.name &&
                    info.enabled && info.exported && info.permission.isNullOrEmpty() &&
                    app.enabled && app.flags and ApplicationInfo.FLAG_SUSPENDED == 0 &&
                    app.uid != context.applicationInfo.uid && Process.isApplicationUid(app.uid) && app.uid / USER_RANGE == user
            }?.activityInfo
        }
        checkNotNull(activity) { "APP_DENIED" }
        targetUid = checkNotNull(activity.applicationInfo).uid
        if (recent != null) {
            check(recent.component == component && recent.taskId > 0 && recent.uid == targetUid) { "TASK_DENIED" }
        }
        val mayReuse = activity.launchMode == ActivityInfo.LAUNCH_SINGLE_TASK ||
            activity.launchMode == ActivityInfo.LAUNCH_SINGLE_INSTANCE ||
            activity.documentLaunchMode == ActivityInfo.DOCUMENT_LAUNCH_NEVER
        return user to mayReuse
    }

    @SuppressLint("WrongConstant")
    private fun create(surface: Surface, width: Int, height: Int, dpi: Int, refresh: Int, transfer: Boolean): VirtualDisplay {
        val process = Process.myUid()
        check(process == Process.SHELL_UID || process == Process.ROOT_UID) { "PRIVILEGE" }
        val authority = if (process == Process.SHELL_UID) context.createPackageContext(SHELL, 0) else context
        val dm = checkNotNull(authority.getSystemService(DisplayManager::class.java))
        val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or SUPPORTS_TOUCH or
            (if (transfer) 0 else DESTROY_ON_REMOVAL) or
            (if (Build.VERSION.SDK_INT >= 33) TRUSTED else 0) or
            (if (Build.VERSION.SDK_INT >= 34) (1 shl 14) else 0)
        val name = if (transfer) "OML Hyprland · Recents" else "OML Hyprland"
        val callback = object : VirtualDisplay.Callback() {
            override fun onStopped() = finish("DISPLAY_STOPPED")
        }
        val vd = if (Build.VERSION.SDK_INT >= 34 && refresh != 0) {
            val config = VirtualDisplayConfig.Builder(name, width, height, dpi)
                .setFlags(flags).setSurface(surface).setRequestedRefreshRate(refresh.toFloat()).build()
            dm.createVirtualDisplay(config, handler, callback)
        } else {
            dm.createVirtualDisplay(name, width, height, dpi, surface, flags, callback, handler)
        }
        return checkNotNull(vd)
    }

    private fun onRemoval(vd: VirtualDisplay, mode: Int) {
        val screen = vd.display
        val id = screen.displayId
        check(id > Display.DEFAULT_DISPLAY && screen.isValid && screen.flags and Display.FLAG_PRIVATE != 0 &&
            Display::class.java.getMethod("getOwnerUid").invoke(screen) == Process.myUid())
        val wm = windowManagerService()
        val api = Class.forName("android.view.IWindowManager")
        val get = api.getMethod("getRemoveContentMode", Integer.TYPE)
        if (get.invoke(wm, id) == mode) return
        api.getMethod("setRemoveContentMode", Integer.TYPE, Integer.TYPE).invoke(wm, id, mode)
        check(get.invoke(wm, id) == mode)
    }

    fun open(
        component: ComponentName,
        surface: Surface,
        width: Int,
        height: Int,
        dpi: Int,
        refresh: Int,
        recent: RecentWindow? = null,
        prepareInput: (Int) -> Unit,
    ) {
        check(display == null && !reported) { "ALREADY_OPEN" }
        check(surface.isValid) { "SURFACE" }
        dimensions(width, height, dpi)
        check(refresh == 0 || refresh == 30 || refresh == 60 || refresh == 90 || refresh == 120) { "REFRESH" }
        val (user, mayReuse) = validate(component, recent)
        target = component.packageName
        try {
            val vd = platform("DISPLAY_CREATE") { create(surface, width, height, dpi, refresh, recent != null) }
            display = vd
            val id = displayId
            check(id > Display.DEFAULT_DISPLAY && vd.display.flags and Display.FLAG_SECURE == 0 &&
                vd.display.flags and Display.FLAG_PRIVATE != 0) { "DISPLAY_POLICY" }
            val tracker = platform("TASK_API") {
                DisplayTasks(id, user) {
                    if (!handler.hasCallbacks(changed)) handler.postDelayed(changed, 190)
                }
            }
            tasks = tracker
            platform("TASK_OBSERVER") {
                check(tracker.windows().isEmpty())
                tracker.observe()
            }
            prepareInput(id)
            val intent = Intent.makeMainActivity(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            check(platform("DISPLAY_POLICY") {
                val am = checkNotNull(context.getSystemService(ActivityManager::class.java))
                am.isActivityStartAllowedOnDisplay(context, id, intent)
            }) { "DISPLAY_POLICY" }
            if (recent != null) {
                platform("TRANSFER_POLICY") { onRemoval(vd, MOVE_TO_PRIMARY) }
                check(platform("TASK_QUERY") { RecentTasks.validate(context, recent) }) { "TASK_UNAVAILABLE" }
                val origin = platform("TASK_UNAVAILABLE") { tracker.findSource(recent) }
                check(Build.VERSION.SDK_INT < 37 || origin.binder != null) { "TRANSFER_POLICY" }
                borrowed = origin
                owner = platform("TRANSFER_FAILED") { tracker.take(origin) }
                active = true
            } else {
                if (mayReuse) {
                    check(!platform("TASK_QUERY") { tracker.alreadyRunning(target) }) { "APP_ALREADY_RUNNING" }
                }
                platform("APP_LAUNCH") { launch(intent, id, user) }
                handler.postDelayed(verify, 1800)
            }
            attached = true
            if (owner == null) handler.post { inspect(false) }
            tracker.schedule()
        } catch (e: Exception) {
            close(restore = true)
            throw e
        }
    }

    private fun launch(intent: Intent, id: Int, user: Int) {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(id)
        val am = ActivityManager::class.java.getMethod("getService").invoke(null)
        val start = Class.forName("android.app.IActivityManager").getMethod(
            "startActivityAsUser",
            Class.forName("android.app.IApplicationThread"), String::class.java, Intent::class.java, String::class.java,
            IBinder::class.java, String::class.java, Integer.TYPE, Integer.TYPE, Class.forName("android.app.ProfilerInfo"),
            android.os.Bundle::class.java, Integer.TYPE,
        )
        val caller = if (Process.myUid() == Process.SHELL_UID) SHELL else context.packageName
        val result = start.invoke(am, null, caller, intent, null, null, null, -1, 0, null, options.toBundle(), user) as Int
        check(result in 0..99)
    }

    private fun dimensions(width: Int, height: Int, dpi: Int) {
        check(width in 32..4096 && height in 32..4096 && dpi in 60..960) { "DISPLAY_SIZE" }
    }

    fun resize(width: Int, height: Int, dpi: Int) {
        dimensions(width, height, dpi)
        platform("DISPLAY_RESIZE") { checkNotNull(display).resize(width, height, dpi) }
    }

    private fun hideTask(known: DisplayTask? = null) {
        if (Build.VERSION.SDK_INT < 37 || hiddenToken != null) return
        val tracker = tasks ?: return
        val previous = owner ?: return
        runCatching {
            val root = known ?: tracker.windows().singleOrNull { previous.sameTask(it) } ?: return
            if (!previous.sameTask(root) || !root.belongsTo(target)) return
            val token = root.token ?: return
            tracker.setHidden(token, true)
            hiddenToken = token
        }.onFailure { diagnostic("TASK_HIDE", it) }
    }

    private fun showTask() {
        val token = hiddenToken ?: return
        platform("TASK_SHOW") { checkNotNull(tasks).setHidden(token, false) }
        hiddenToken = null
    }

    fun surface(surface: Surface?) {
        check(surface == null || surface.isValid) { "SURFACE" }
        active = false
        attached = surface != null
        if (!attached) {
            if (owner == null) inspect(false) else hideTask()
        }
        platform("DISPLAY_SURFACE") { checkNotNull(display).surface = surface }
        if (attached) {
            showTask()
            tasks?.schedule()
        }
    }

    fun returnToPhone(onTop: Boolean) {
        platform(if (onTop) "FULLSCREEN_UNAVAILABLE" else "TASK_RESTORE") {
            val tracker = checkNotNull(tasks)
            val current = checkNotNull(owner)
            showTask()
            try {
                tracker.moveToMain(current, onTop)
            } finally {
                if (!attached) hideTask()
            }
        }
    }

    fun close(restore: Boolean = false) {
        val vd = display
        display = null
        reported = true
        val tracker = tasks
        runCatching { showTask() }
        runCatching { tracker?.stop() }.exceptionOrNull()?.let { diagnostic("TASK_RELEASE", it) }
        tasks = null
        handler.removeCallbacks(changed)
        handler.removeCallbacks(verify)
        if (vd != null && tracker != null && (borrowed != null || restore)) {
            runCatching {
                val current = tracker.windows().singleOrNull() ?: return@runCatching
                val origin = owner ?: borrowed ?: current.takeIf { it.matchesLaunch(target, targetUid) } ?: return@runCatching
                if (!origin.sameTask(current)) return@runCatching
                if (restore) {
                    if (borrowed == null && origin.canReturn(current)) {
                        runCatching { onRemoval(vd, MOVE_TO_PRIMARY) }.onFailure { diagnostic("RESTORE_POLICY", it) }
                    }
                    tracker.moveToMain(origin, onTop = false)
                } else {
                    onRemoval(vd, DESTROY_CONTENT)
                }
            }.onFailure { diagnostic(if (restore) "TASK_RESTORE" else "TASK_CLOSE", it) }
        }
        runCatching { vd?.release() }.exceptionOrNull()?.let { diagnostic("DISPLAY_RELEASE", it) }
    }
}

internal class DisplayTask(
    val id: Int,
    val topPackage: String?,
    val basePackage: String?,
    val leaf: Int?,
    val uid: Int?,
    val token: Any?,
) {
    val binder: IBinder?
        get() = token?.let { runCatching { it.javaClass.getMethod("asBinder").invoke(it) as? IBinder }.getOrNull() }

    fun matchesRecovery(taskId: Int, pkg: String, expectedUid: Int) =
        id == taskId && leaf == taskId && uid == expectedUid && basePackage == pkg && token != null

    fun belongsTo(target: String) = basePackage == target || (basePackage == null && topPackage == target)

    fun matchesLaunch(target: String, targetUid: Int) =
        leaf != null && (uid == null || uid == targetUid) && belongsTo(target)

    fun sameTask(other: DisplayTask) = leaf != null && leaf == other.leaf && id == other.id &&
        token == other.token && uid == other.uid && (basePackage ?: topPackage)?.let { other.belongsTo(it) } == true

    fun canReturn(current: DisplayTask) =
        sameTask(current) && current.topPackage == (basePackage ?: topPackage)

    fun returnVerified(source: () -> List<DisplayTask>, move: (Int) -> Unit, primary: () -> List<DisplayTask>): Boolean {
        val roots = source()
        if (roots.isNotEmpty()) {
            if (roots.singleOrNull()?.let(::canReturn) != true) return false
            move(id)
        }
        return primary().any(::sameTask) && source().isEmpty()
    }
}

@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
private class DisplayTasks(
    private val display: Int,
    private val user: Int,
    private val onChanged: (() -> Unit)? = null,
) {
    private val modern = Build.VERSION.SDK_INT >= 31
    private val api = Class.forName("android.app.IActivityTaskManager")
    private val service = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
    private val list = when {
        modern -> api.getMethod("getAllRootTaskInfosOnDisplay", Integer.TYPE)
        Build.VERSION.SDK_INT == 30 -> api.getMethod("getAllStackInfosOnDisplay", Integer.TYPE)
        else -> api.getMethod("getAllStackInfos")
    }
    private val listener = Class.forName("android.app.ITaskStackListener")
    @Volatile private var watching = false
    private val token = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code !in IBinder.FIRST_CALL_TRANSACTION..IBinder.LAST_CALL_TRANSACTION) {
                return super.onTransact(code, data, reply, flags)
            }
            if (Binder.getCallingUid() == Process.SYSTEM_UID) schedule()
            return true
        }
    }
    private val observer = Proxy.newProxyInstance(listener.classLoader, arrayOf(listener)) { proxy, method, args ->
        when (method.name) {
            "asBinder" -> token
            "hashCode" -> System.identityHashCode(proxy)
            "equals" -> proxy === args?.firstOrNull()
            else -> null
        }
    }

    fun observe() {
        api.getMethod("registerTaskStackListener", listener).invoke(service, observer)
        watching = true
    }

    fun schedule() {
        if (watching) onChanged?.invoke()
    }

    fun stop() {
        if (!watching) return
        watching = false
        api.getMethod("unregisterTaskStackListener", listener).invoke(service, observer)
    }

    fun alreadyRunning(target: String): Boolean {
        val method = if (modern) "getAllRootTaskInfos" else "getAllStackInfos"
        val all = api.getMethod(method).invoke(service) as List<*>
        return all.any { root ->
            checkNotNull(root)
            fun field(key: String) = root.javaClass.getField(key).get(root)
            if (field("displayId") == display) return@any false
            if (field("userId") == user) {
                if ((field("topActivity") as? ComponentName)?.packageName == target) return@any true
                if (modern && (field("baseActivity") as? ComponentName)?.packageName == target) return@any true
            }
            val names = field(if (modern) "childTaskNames" else "taskNames") as Array<*>
            val users = field(if (modern) "childTaskUserIds" else "taskUserIds") as IntArray
            names.indices.any { i -> users[i] == user && (names[i] as String).substringBefore('/') == target }
        }
    }

    fun windows(onDisplay: Int = display): List<DisplayTask> {
        val all = if (Build.VERSION.SDK_INT >= 30) list.invoke(service, onDisplay) else list.invoke(service)
        return (all as List<*>).mapNotNull { root ->
            if (root == null) return@mapNotNull null
            val type = root.javaClass
            fun field(key: String) = type.getField(key).get(root)
            if (field("displayId") != onDisplay || field("userId") != user) return@mapNotNull null
            val ids = field(if (modern) "childTaskIds" else "taskIds") as? IntArray
            if (ids == null || ids.isEmpty()) return@mapNotNull null
            val id = field(if (modern) "taskId" else "stackId") as Int
            val top = field("topActivity") as? ComponentName
            val base = if (modern) field("baseActivity") as? ComponentName else null
            if (top == null && base == null) return@mapNotNull null
            val users = field(if (modern) "childTaskUserIds" else "taskUserIds") as? IntArray
            val leaf = ids.singleOrNull()?.takeIf { users?.singleOrNull() == user }
            val pkg = base?.packageName ?: run {
                val names = field(if (modern) "childTaskNames" else "taskNames") as? Array<*>
                (names?.singleOrNull() as? String)?.substringBefore('/')?.takeUnless { it == "unknown" }
            }
            val uid = if (Build.VERSION.SDK_INT >= 36) field("effectiveUid") as Int else null
            val token = if (modern) runCatching { field("token") }.getOrNull() else null
            DisplayTask(id, top?.packageName, pkg, leaf, uid, token)
        }
    }

    fun setHidden(token: Any, hidden: Boolean) {
        val type = Class.forName("android.window.WindowContainerTransaction")
        val transaction = type.getConstructor().newInstance()
        type.getMethod("setHidden", Class.forName("android.window.WindowContainerToken"), java.lang.Boolean.TYPE)
            .invoke(transaction, token, hidden)
        val organizer = api.getMethod("getWindowOrganizerController").invoke(service)
        Class.forName("android.window.IWindowOrganizerController").getMethod("applyTransaction", type)
            .invoke(organizer, transaction)
    }

    fun findSource(recent: RecentWindow): DisplayTask {
        val source = windows(Display.DEFAULT_DISPLAY).single { it.leaf == recent.taskId }
        val pkg = recent.component.packageName
        check(!modern || source.id == recent.taskId)
        check(source.uid == null || source.uid == recent.uid)
        check(source.topPackage == pkg && source.belongsTo(pkg))
        return source
    }

    fun take(origin: DisplayTask): DisplayTask {
        move(origin.id, display, onTop = true)
        val current = windows().single()
        check(origin.sameTask(current) && current.topPackage == origin.topPackage)
        return current
    }

    fun moveToMain(origin: DisplayTask, onTop: Boolean) {
        check(origin.returnVerified(
            source = { windows() },
            move = { id -> move(id, Display.DEFAULT_DISPLAY, onTop) },
            primary = { windows(Display.DEFAULT_DISPLAY) },
        ))
    }

    private fun move(root: Int, destination: Int, onTop: Boolean) {
        if (!onTop && Build.VERSION.SDK_INT >= 37) {
            api.getMethod("moveRootTaskToDisplayOnTopOrBottom", Integer.TYPE, Integer.TYPE, java.lang.Boolean.TYPE)
                .invoke(service, root, destination, false)
        } else {
            val method = if (modern) "moveRootTaskToDisplay" else "moveStackToDisplay"
            api.getMethod(method, Integer.TYPE, Integer.TYPE).invoke(service, root, destination)
        }
    }
}
