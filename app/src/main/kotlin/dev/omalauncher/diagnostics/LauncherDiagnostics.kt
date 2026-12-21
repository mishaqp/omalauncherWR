package dev.omalauncher.diagnostics

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.os.Build
import android.os.Debug
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import dev.omalauncher.BuildConfig
import dev.omalauncher.system.registerNotExported
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal data class LauncherReport(
    val current: LauncherSession,
    val previous: List<LauncherSession>,
    val runtime: String,
    val recording: Boolean,
    val failed: Boolean,
    val exits: String? = null,
    val revision: Long = DiagnosticShares.revision.value,
    val problem: ProblemReport? = null,
) {
    private fun system(includeEta: Boolean): String {
        if (includeEta) return runtime
        val filtered = JSONObject(runtime)
        for (key in listOf("active_frames", "completed_frames")) {
            val frames = filtered.optJSONArray(key) ?: continue
            for (index in frames.length() - 1 downTo 0) {
                if (frames.optJSONObject(index)?.optString("area") == Area.Eta.name) frames.remove(index)
            }
        }
        return filtered.toString(2)
    }

    fun files(includeHistory: Boolean, includeEta: Boolean): Map<String, String> = buildMap {
        put("oml-runtime.json", system(includeEta))
        put("oml-session.json", current.json(includeEta).toString())
        problem?.let { put("oml-problem.json", it.json(includeEta).toString()) }
        if (includeHistory && exits != null) put("android-exits.json", exits)
        if (includeHistory && previous.isNotEmpty()) {
            put("oml-history.json", JSONArray(previous.map { it.json(includeEta) }).toString())
        }
    }
}

internal object LauncherDiagnostics {
    private val buffer = LauncherBuffer()
    private val io = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val dirty = Channel<Unit>(Channel.CONFLATED)
    private var history: LauncherHistory? = null
    @Volatile private var failed = false
    private val pending = AtomicBoolean()
    private var crashHandler = false
    private var windows: LauncherWindows? = null
    @Volatile private var active = false
    @Volatile private var persistent = false
    @Volatile private var problem: ProblemCapture? = null
    private val timed = MutableStateFlow<ProblemWindow?>(null)
    val problemWindow = timed.asStateFlow()
    internal val keepFrameTotals get() = persistent
    val recording get() = persistent || activeWindow() != null

    internal fun activeWindow() = timed.value?.takeIf {
        it.duration == null && it.remaining(System.currentTimeMillis(), clock()) > 0
    }

    private fun armWindow() {
        val window = problem?.window ?: return
        timed.value = window
        if (window.duration != null) return
        scope.launch {
            val remaining = window.remaining(System.currentTimeMillis(), clock())
            if (remaining > 0) delay(remaining)
            if (timed.value === window) runCatching { endProblem() }.onFailure { failed = true }
        }
    }

    internal fun expireProblem(window: ProblemWindow) {
        scope.launch {
            if (timed.value === window) runCatching { endProblem() }.onFailure { failed = true }
        }
    }

    fun duringProblem(write: (File) -> Unit) {
        val window = activeWindow() ?: return
        scope.launch {
            val target = problem ?: return@launch
            if (target.window === window) runCatching { write(target.directory) }.onFailure { failed = true }
        }
    }

    suspend fun <T> readProblem(read: (File, ProblemWindow) -> T): T? = withContext(io) {
        val target = problem ?: return@withContext null
        target.window?.let { read(target.directory, it) }
    }

    suspend fun startProblem(context: Context) = withContext(NonCancellable + io) {
        val app = context.applicationContext
        val target = checkNotNull(problem)
        if (target.window?.let { it.duration == null } == true) return@withContext
        timed.value = null
        target.clear()
        DiagnosticShares.clear(app.cacheDir)
        val window = ProblemWindow(System.currentTimeMillis(), clock())
        target.start(window)
        if (persistent) withContext(Dispatchers.Main.immediate) {
            if (target.window === window) windows?.endSegment { area, signal, value -> event(area, signal, value) }
        }
        if (target.window !== window) return@withContext
        armWindow()
        installCrashHandler(storage(app))
        event(Area.App, Signal.Mark)
        target.save()
        withContext(Dispatchers.Main.immediate) { windows?.syncRecording() }
    }

    suspend fun stopProblem() = withContext(NonCancellable + io) { endProblem() }

    private suspend fun endProblem() {
        val target = problem ?: return
        val window = target.window ?: return
        if (window.duration != null) return
        withContext(Dispatchers.Main.immediate) {
            if (target.window === window) windows?.endSegment { area, signal, value ->
                emit(area, signal, value, null, window)
            }
        }
        if (target.window !== window) return
        try {
            target.finish(System.currentTimeMillis(), clock())
        } finally {
            timed.value = target.window
            withContext(Dispatchers.Main.immediate) { windows?.syncRecording() }
        }
    }

    internal fun session() = buffer.session(BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)

    fun clock(): Long = if (active) SystemClock.elapsedRealtime() else 0

    fun event(area: Area, signal: Signal, value: Int? = null, since: Long? = null) {
        if (active) emit(area, signal, value, since, activeWindow())
    }

    private fun emit(area: Area, signal: Signal, value: Int?, since: Long?, window: ProblemWindow?) {
        val now = clock()
        val event = LauncherEvent((now - Process.getStartElapsedRealtime()).coerceAtLeast(0),
            area, signal, since?.let { (now - it).coerceAtLeast(0) }, value)
        buffer.record(event)
        if (window != null) {
            problem?.record(window, event)
        } else if (signal == Signal.On || signal == Signal.Resume) {
            val stale = timed.value
            if (stale != null && stale.duration == null) expireProblem(stale)
        }
        if ((persistent || window != null) && !pending.getAndSet(true)) dirty.trySend(Unit)
    }

    fun failure(area: Area, failure: Throwable, since: Long? = null) = event(area, launcherProblem(failure), since = since)

    fun frameEvent(window: ProblemWindow?, area: Area, signal: Signal, value: Int) {
        if (active) emit(area, signal, value, null, window)
    }

    fun recordFrames(window: ProblemWindow?, area: Area, rates: List<FrameRateTotals>) {
        if (window != null) problem?.recordFrames(window, area, rates)
    }

    fun homeTouch(activity: Activity, action: Int, eventTime: Long) {
        if (recording && (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL)) {
            windows?.homeTouch(activity, action == android.view.MotionEvent.ACTION_CANCEL, SystemClock.uptimeMillis() - eventTime)
        }
    }

    fun install(app: Application) {
        if (active) return
        active = true
        event(Area.App, Signal.Start)
        val observer = LauncherWindows()
        windows = observer
        app.registerActivityLifecycleCallbacks(observer)
        runCatching {
            app.registerNotExported(IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }) { intent ->
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> event(Area.Screen, Signal.Off)
                    Intent.ACTION_SCREEN_ON -> event(Area.Screen, Signal.On)
                    Intent.ACTION_USER_PRESENT -> event(Area.Screen, Signal.Unlocked)
                }
            }
        }.onFailure { failure(Area.Screen, it) }
        scope.launch {
            runCatching {
                val store = storage(app)
                persistent = store.load()
                if (persistent) {
                    installCrashHandler(store)
                    store.write(session())
                }
            }.onFailure { failed = true }
            runCatching {
                val target = ProblemCapture(app.noBackupFilesDir, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT)
                problem = target
                target.load()
                armWindow()
                if (activeWindow() != null) {
                    installCrashHandler(storage(app))
                    event(Area.App, Signal.Resume)
                }
            }.onFailure { failed = true }
            if (recording) launch(Dispatchers.Main) { observer.syncRecording() }
            if (runCatching { DiagnosticShares.prune(app.cacheDir) }.isFailure) failed = true
            for (unit in dirty) {
                delay(2_000)
                savePending()
            }
        }
    }

    private fun savePending() {
        if (pending.getAndSet(false)) {
            val failure = persistent && runCatching { history?.write(session()) }.isFailure
            val windowFailure = activeWindow() != null && runCatching { problem?.save() }.isFailure
            failed = failure || windowFailure
        }
    }

    fun backgrounded() {
        if (recording) scope.launch { savePending() }
    }

    suspend fun beforeRestart() {
        if (recording) withContext(NonCancellable + io) { savePending() }
    }

    private fun storage(context: Context) = history ?: LauncherHistory(context.noBackupFilesDir).also { history = it }

    private fun installCrashHandler(store: LauncherHistory) {
        if (crashHandler) return
        val original = Thread.getDefaultUncaughtExceptionHandler() ?: return
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                if (recording) try {
                    val main = thread === Looper.getMainLooper().thread
                    event(Area.App, Signal.Crash, if (main) 1 else 0)
                    failure(if (error is OutOfMemoryError) Area.Memory else Area.App, error)
                    if (persistent) {
                        val summary = session()
                        store.crash(runCatching { summary.withCrashSites(error) }.getOrDefault(summary))
                    }
                    if (activeWindow() != null) problem?.crash(error)
                } catch (_: Throwable) {
                    failed = true
                }
            } finally {
                original.uncaughtException(thread, error)
            }
        }
        crashHandler = true
    }

    suspend fun configure(context: Context, persist: Boolean? = null) {
        withContext(NonCancellable + io) {
            try {
                val store = storage(context.applicationContext)
                val keep = persist ?: persistent
                if (persist != true) {
                    persistent = false
                    timed.value = null
                    pending.set(false)
                    buffer.clear()
                    try {
                        try {
                            store.disable()
                        } finally {
                            problem?.clear()
                        }
                    } finally {
                        DiagnosticShares.clear(context.cacheDir)
                    }
                }
                if (keep) {
                    store.enable(session())
                    persistent = true
                    installCrashHandler(store)
                }
                failed = false
            } catch (error: Exception) {
                failed = true
                throw error
            } finally {
                withContext(Dispatchers.Main.immediate) { windows?.syncRecording(reset = persist != true) }
            }
        }
    }

    suspend fun report(context: Context): LauncherReport = withContext(io) {
        if (timed.value != null && activeWindow() == null) endProblem()
        val app = context.applicationContext
        var exits: String? = null
        val unavailable = JSONArray()
        fun sample(group: String, read: () -> Unit) {
            try {
                read()
            } catch (_: Exception) {
                unavailable.put(group)
            }
        }
        val stats = JSONObject().put("schema", 1).put("app_version_code", BuildConfig.VERSION_CODE)
            .put("sdk", Build.VERSION.SDK_INT).put("process_ms", clock() - Process.getStartElapsedRealtime())
            .put("cpu_ms", Process.getElapsedCpuTime()).put("persistent", persistent)
        sample("memory") {
            val memory = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
            val heap = Runtime.getRuntime()
            stats.put("pss_kib", memory.totalPss).put("private_dirty_kib", memory.totalPrivateDirty)
                .put("native_heap_kib", Debug.getNativeHeapAllocatedSize() / 1024)
                .put("java_heap_kib", (heap.totalMemory() - heap.freeMemory()) / 1024)
                .put("heap_limit_kib", heap.maxMemory() / 1024)
                .putOpt("graphics_kib", memory.getMemoryStat("summary.graphics")?.toLongOrNull()?.takeIf { it >= 0 })
        }
        sample("system") {
            val am = requireNotNull(app.getSystemService(ActivityManager::class.java))
            stats.put("low_ram", am.isLowRamDevice).put("memory_class_mib", am.memoryClass)
            val memory = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            stats.put("low_memory", memory.lowMemory).put("available_mib", memory.availMem / 1048576)
                .put("background_restricted", am.isBackgroundRestricted)
            if (Build.VERSION.SDK_INT >= 30) {
                val past = JSONArray()
                for (exit in am.getHistoricalProcessExitReasons(app.packageName, 0, 12)) {
                    past.put(JSONObject().put("reason", exit.reason).put("status", exit.status)
                        .put("importance", exit.importance).put("pss_kib", exit.pss).put("rss_kib", exit.rss))
                }
                if (past.length() > 0) exits = past.toString(2)
            }
        }
        sample("power") {
            val pm = requireNotNull(app.getSystemService(PowerManager::class.java))
            stats.put("power_saver", pm.isPowerSaveMode).put("idle", pm.isDeviceIdleMode)
                .put("thermal", pm.currentThermalStatus).put("interactive", pm.isInteractive)
        }
        sample("network") {
            val cm = requireNotNull(app.getSystemService(ConnectivityManager::class.java))
            stats.put("online", cm.activeNetwork != null).put("metered", cm.isActiveNetworkMetered)
                .put("data_saver", cm.restrictBackgroundStatus)
        }
        sample("battery") {
            val battery = requireNotNull(app.getSystemService(android.os.BatteryManager::class.java))
            val capacity = battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (capacity in 0..100) stats.put("battery_percent", capacity)
            stats.put("charging", battery.isCharging)
        }
        sample("storage") {
            val volume = StatFs(app.filesDir.path)
            stats.put("usable_mib", volume.availableBytes / 1048576)
                .put("storage_total_mib", volume.totalBytes / 1048576)
        }
        if (unavailable.length() != 0) stats.put("unavailable", unavailable)
        val screen = app.resources.configuration
        stats.put("width_dp", screen.screenWidthDp).put("height_dp", screen.screenHeightDp)
            .put("density_dpi", screen.densityDpi).put("font_percent", (screen.fontScale * 100).toInt())
        if (recording) withContext(Dispatchers.Main.immediate) {
            stats.putOpt("active_frames", windows?.frameStats())
            if (persistent) stats.putOpt("completed_frames", windows?.completedFrames())
        }
        LauncherReport(session(), history?.previous.orEmpty(), stats.toString(2), persistent, failed, exits,
            problem = problem?.report())
    }
}
