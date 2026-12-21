package dev.omalauncher.diagnostics

import android.app.Activity
import android.app.Application
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.ViewTreeObserver
import android.view.Window
import androidx.core.view.doOnAttach
import dev.omalauncher.EditorActivity
import dev.omalauncher.FilesActivity
import dev.omalauncher.LinuxWindowActivity
import dev.omalauncher.MainActivity
import dev.omalauncher.OwlAppActivity
import dev.omalauncher.PickActivity
import dev.omalauncher.SettingsActivity
import dev.omalauncher.SpeakNowActivity
import dev.omalauncher.VoiceActivity
import dev.omalauncher.diagnostics.LauncherDiagnostics.clock
import dev.omalauncher.diagnostics.LauncherDiagnostics.event
import org.json.JSONArray
import org.json.JSONObject

private val Activity.area: Area get() = when (this) {
    is MainActivity -> Area.Home
    is dev.omalauncher.eta.EtaChatActivity -> Area.Eta
    is LinuxWindowActivity -> Area.LinuxWindow
    is SettingsActivity -> Area.Settings
    is SpeakNowActivity, is VoiceActivity -> Area.Voice
    is FilesActivity -> Area.Files
    is EditorActivity -> Area.Editor
    is OwlAppActivity -> Area.Owl
    is PickActivity -> Area.Picker
    else -> Area.Activity
}

internal class LauncherWindows : Application.ActivityLifecycleCallbacks, DisplayManager.DisplayListener {
    private val completed = CompletedFrames()
    private val active = mutableMapOf<Activity, VisibleWindow>()
    private val starting = mutableMapOf<Activity, Long>()
    private var thread: HandlerThread? = null
    private var displays: DisplayManager? = null

    override fun onDisplayAdded(displayId: Int) = Unit
    override fun onDisplayRemoved(displayId: Int) = Unit

    override fun onDisplayChanged(displayId: Int) {
        for (window in active.values) window.refreshRateChanged(displayId)
    }

    private fun watchDisplays() {
        if (displays != null) return
        val app = active.keys.first().applicationContext
        val manager = app.getSystemService(DisplayManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 36) {
            manager.registerDisplayListener(app.mainExecutor,
                DisplayManager.EVENT_TYPE_DISPLAY_CHANGED or DisplayManager.EVENT_TYPE_DISPLAY_REFRESH_RATE, this)
        } else manager.registerDisplayListener(this, null)
        displays = manager
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) =
        event(activity.area, Signal.Create, if (savedInstanceState == null) 0 else 1)

    override fun onActivityPreStarted(activity: Activity) {
        starting[activity] = clock()
    }

    override fun onActivityStarted(activity: Activity) = event(activity.area, Signal.Start, since = starting[activity])

    override fun onActivityResumed(activity: Activity) {
        event(activity.area, Signal.Resume)
        val door = VisibleWindow(activity, starting.remove(activity) ?: clock(), completed)
        active.put(activity, door)?.close()
        activity.window.decorView.doOnAttach {
            if (active[activity] === door) {
                door.attach()
                syncRecording()
            }
        }
    }

    fun homeTouch(activity: Activity, cancelled: Boolean, delayMs: Long) {
        active[activity]?.input?.record(cancelled, delayMs)
    }

    fun completedFrames() = completed.json()

    fun frameStats(): JSONArray = JSONArray(active.values.mapNotNull { it.frameStats() })

    fun endSegment(publish: (Area, Signal, Int) -> Unit) {
        for (item in active.values) item.stopMeasuring(emit = publish)
    }

    fun syncRecording(reset: Boolean = false) {
        if (reset) completed.clear()
        if (reset) for (item in active.values) item.stopMeasuring(publish = false)
        if (active.isNotEmpty() && LauncherDiagnostics.recording) {
            try {
                val worker = thread ?: HandlerThread("OML frames").apply { start() }.also { thread = it }
                val handler = Handler(worker.looper)
                for (item in active.values) item.measure(handler)
                watchDisplays()
            } catch (failure: RuntimeException) {
                LauncherDiagnostics.failure(Area.Frames, failure)
            }
        } else {
            displays?.let {
                try {
                    it.unregisterDisplayListener(this)
                    displays = null
                } catch (failure: RuntimeException) {
                    LauncherDiagnostics.failure(Area.Frames, failure)
                }
            }
            for (item in active.values) item.stopMeasuring()
            thread?.quitSafely()
            thread = null
        }
    }

    override fun onActivityPaused(activity: Activity) {
        active.remove(activity)?.close()
        syncRecording()
        event(activity.area, Signal.Pause)
    }

    override fun onActivityStopped(activity: Activity) {
        starting.remove(activity)
        event(activity.area, Signal.Stop)
        if (active.isEmpty()) LauncherDiagnostics.backgrounded()
    }

    override fun onActivityDestroyed(activity: Activity) {
        starting.remove(activity)
        active.remove(activity)?.close()
        syncRecording()
        event(activity.area, Signal.Destroy)
    }

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}

private class VisibleWindow(private val activity: Activity, private val started: Long, private val completed: CompletedFrames) {
    private var startHz = 0
    private var capture: ProblemWindow? = null
    private val area = activity.area
    private val framesArea = if (area == Area.Eta) Area.EtaFrames else Area.Frames
    private val decor = activity.window.decorView
    private var attached = false
    private var focused: Boolean? = null
    private var wasFocused = false
    private var listener: Window.OnFrameMetricsAvailableListener? = null
    private lateinit var counts: FrameCounts
    var input = InputCounts()
        private set
    private val commit = Runnable {
        if (attached) event(area, Signal.FirstFrame, since = started)
    }
    private val focus = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
        if (attached && focused != hasFocus) {
            focused = hasFocus
            if (hasFocus && !wasFocused) {
                wasFocused = true
                event(area, Signal.FirstFocus, since = started)
            } else {
                event(area, if (hasFocus) Signal.FocusIn else Signal.FocusOut)
            }
        }
    }

    fun attach() {
        val tree = decor.viewTreeObserver
        if (!tree.isAlive) return
        attached = true
        tree.addOnWindowFocusChangeListener(focus)
        if (decor.hasWindowFocus()) focus.onWindowFocusChanged(true)
        if (decor.isHardwareAccelerated) tree.registerFrameCommitCallback(commit)
    }

    fun refreshRateChanged(displayId: Int) {
        if (listener == null) return
        val display = decor.display ?: return
        if (display.displayId == displayId) counts.refreshRate(display.refreshRate)
    }

    fun measure(handler: Handler) {
        if (!attached) return
        val window = LauncherDiagnostics.activeWindow()
        if (listener != null) {
            if (capture === window) return
            stopMeasuring { area, signal, value -> LauncherDiagnostics.frameEvent(capture, area, signal, value) }
        }
        val hz = decor.display?.refreshRate?.takeIf { it.isFinite() && it > 0 } ?: 0f
        val batch = FrameCounts()
        batch.refreshRate(hz)
        val limit = window?.let { ProblemFrames(it, LauncherDiagnostics::expireProblem) }
        val metrics = Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
            if (limit != null && !limit.accepts(System.currentTimeMillis(), clock())) return@OnFrameMetricsAvailableListener
            val deadline = if (Build.VERSION.SDK_INT >= 31) frame.getMetric(FrameMetrics.DEADLINE) else 0L
            batch.add(frame.getMetric(FrameMetrics.TOTAL_DURATION), deadline, dropped,
                frame.getMetric(FrameMetrics.INPUT_HANDLING_DURATION), frame.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION),
                frame.getMetric(FrameMetrics.DRAW_DURATION), if (Build.VERSION.SDK_INT >= 31) frame.getMetric(FrameMetrics.GPU_DURATION) else -1)
        }
        runCatching {
            activity.window.addOnFrameMetricsAvailableListener(metrics, handler)
            counts = batch
            listener = metrics
            capture = window
            startHz = Math.round(hz)
            event(framesArea, Signal.Start, startHz)
        }.onFailure { LauncherDiagnostics.failure(framesArea, it) }
    }

    fun frameStats(): JSONObject? {
        if (listener == null) return null
        val stats = counts.snapshot()
        return JSONObject().put("area", area.name).put("drawn", stats.drawn).put("late", stats.overBudget)
            .put("frozen", stats.frozen).put("missed_samples", stats.missedSamples).put("longest_ms", stats.longestMs)
            .put("max_input_ms", stats.inputMs).put("max_layout_ms", stats.layoutMs)
            .put("max_draw_ms", stats.drawMs).putOpt("max_gpu_ms", stats.gpuMs)
            .put("by_refresh_hz", JSONArray(stats.byHz.map(FrameRateTotals::json)))
            .put("gestures", input.gestures).put("cancelled", input.cancelled).put("max_delivery_ms", input.maxDelayMs)
    }

    fun stopMeasuring(publish: Boolean = true, emit: (Area, Signal, Int) -> Unit = { area, signal, value ->
        event(area, signal, value)
    }) {
        if (publish && input.gestures > 0) {
            emit(Area.Input, Signal.Count, input.gestures)
            emit(Area.Input, Signal.Cancel, input.cancelled)
            emit(Area.Input, Signal.Slow, input.maxDelayMs)
        }
        input = InputCounts()
        val metrics = listener ?: return
        listener = null
        try {
            activity.window.removeOnFrameMetricsAvailableListener(metrics)
        } catch (error: RuntimeException) {
            LauncherDiagnostics.failure(framesArea, error)
        }
        val stats = counts.snapshot()
        if (publish && stats.drawn > 0) {
            if (LauncherDiagnostics.keepFrameTotals) completed.record(area, startHz, stats)
            LauncherDiagnostics.recordFrames(capture, area, stats.byHz)
            emit(framesArea, Signal.Count, stats.drawn)
            emit(framesArea, Signal.Slow, stats.overBudget)
            emit(framesArea, Signal.Frozen, stats.frozen)
            emit(framesArea, Signal.SamplesLost, stats.missedSamples)
            if (stats.overBudget > 0) {
                emit(framesArea, Signal.Input, stats.inputMs)
                emit(framesArea, Signal.Layout, stats.layoutMs)
                emit(framesArea, Signal.Draw, stats.drawMs)
                stats.gpuMs?.let { emit(framesArea, Signal.Gpu, it) }
            }
            emit(framesArea, Signal.Stop, stats.longestMs)
        }
    }

    fun close() {
        stopMeasuring()
        attached = false
        val tree = decor.viewTreeObserver
        if (tree.isAlive) {
            tree.removeOnWindowFocusChangeListener(focus)
            tree.unregisterFrameCommitCallback(commit)
        }
    }
}
