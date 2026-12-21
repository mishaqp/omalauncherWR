package dev.omalauncher.diagnostics

import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeoutException
import org.json.JSONArray
import org.json.JSONObject

internal const val SESSION_LIMIT = 512
internal const val HISTORY_LIMIT = 4

internal enum class Area {
    App, Home, LinuxWindow, Picker, Voice, Activity, Screen, Memory, Frames, Pages, Settings,
    AndroidApps, LinuxApps, Linux, Terminal, Wayland, Owl, Store, Files, Editor, Backup, Update,
    Wallpaper, Eta, EtaFrames, Tasks, Service, Input;

    val belongsToEta get() = this == Eta || this == EtaFrames || this == Tasks || this == Service
}

internal enum class Signal {
    Start, Ready, Create, Resume, Pause, Stop, Destroy, FocusIn, FocusOut, FirstFrame, FirstFocus, HomeIntent,
    On, Off, Unlocked, Configuration, Trim, Load, Save, Import, Export, Launch, Exit, Cancel,
    Connected, Disconnected, Selected, Request, Refresh, Done, Paused, Waiting,
    Failure, Network, IO, Timeout, Denied, Invalid, Crash, Slow, Frozen, Count, SamplesLost, Input, Layout, Draw, Gpu,
    MemoryLimit, Missing, Linkage, InvalidState, NullValue, Bounds, Concurrency, Corrupt, Unsupported, StackLimit, Mark,
}

internal fun launcherProblem(error: Throwable): Signal {
    var current = error
    repeat(6) {
        when (current) {
            is SocketTimeoutException, is TimeoutException -> return Signal.Timeout
            is SocketException, is UnknownHostException, is javax.net.ssl.SSLException -> return Signal.Network
            is java.io.FileNotFoundException, is java.nio.file.NoSuchFileException -> return Signal.Missing
            is java.util.zip.ZipException, is java.io.EOFException, is org.json.JSONException -> return Signal.Corrupt
            is SecurityException, is java.nio.file.AccessDeniedException -> return Signal.Denied
            is CancellationException -> return Signal.Cancel
            is OutOfMemoryError -> return Signal.MemoryLimit
            is StackOverflowError -> return Signal.StackLimit
            is LinkageError -> return Signal.Linkage
            is NullPointerException -> return Signal.NullValue
            is IndexOutOfBoundsException -> return Signal.Bounds
            is ConcurrentModificationException -> return Signal.Concurrency
            is UnsupportedOperationException -> return Signal.Unsupported
            is IllegalArgumentException -> return Signal.Invalid
            is IllegalStateException -> return Signal.InvalidState
            else -> current = current.cause ?: return if (current is IOException) Signal.IO else Signal.Failure
        }
    }
    return Signal.Failure
}

internal data class LauncherEvent(
    val elapsed: Long, val area: Area, val signal: Signal, val duration: Long? = null, val value: Int? = null,
) {
    fun json(): JSONObject = JSONObject().put("process_ms", elapsed).put("area", area.name).put("event", signal.name)
        .putOpt("duration_ms", duration).putOpt("value", value)

    companion object {
        fun read(row: JSONObject?): LauncherEvent? {
            if (row == null) return null
            val time = row.optLong("process_ms", -1L).takeIf { it >= 0 } ?: return null
            val area = Area.entries.firstOrNull { it.name == row.opt("area") } ?: return null
            val signal = Signal.entries.firstOrNull { it.name == row.opt("event") } ?: return null
            return LauncherEvent(time, area, signal, row.optLong("duration_ms", -1L).takeIf { it >= 0 },
                (row.opt("value") as? Number)?.toInt())
        }
    }
}

internal data class CrashSite(val methodId: Int, val line: Int) {
    fun json() = JSONObject().put("method_id", methodId).put("line", line)

    companion object {
        const val LIMIT = 8

        fun read(row: JSONObject?): CrashSite? {
            val id = row?.opt("method_id") as? Int ?: return null
            return CrashSite(id, row.opt("line") as? Int ?: return null)
        }
    }
}

internal data class LauncherSession(
    val build: Int, val sdk: Int, val dropped: Int, val events: List<LauncherEvent>,
    val sites: List<CrashSite> = emptyList(),
    val frameRates: Map<Area, List<FrameRateTotals>> = emptyMap(),
) {
    fun withCrashSites(error: Throwable): LauncherSession {
        if (error is VirtualMachineError) return this
        val causes = mutableListOf<Throwable>()
        var next: Throwable? = error
        while (next != null && causes.size < 6 && causes.none { it === next }) {
            causes += next
            next = next.cause
        }
        val frames = causes.asReversed().asSequence().flatMap { it.stackTrace.asSequence() }
            .take(CrashSite.LIMIT).map { CrashSite((it.className + "#" + it.methodName).hashCode(), it.lineNumber) }
        return copy(sites = frames.toList())
    }

    fun json(includeEta: Boolean = true): JSONObject {
        val selected = if (includeEta) events else events.filterNot { it.area.belongsToEta }
        return JSONObject().put("schema", 1).put("app_version_code", build).put("sdk", sdk)
            .put("dropped", dropped).put("events", JSONArray(selected.map(LauncherEvent::json)))
            .apply {
                if (sites.isNotEmpty()) put("crash_sites", JSONArray(sites.map(CrashSite::json)))
                if (frameRates.isNotEmpty()) {
                    val groups = JSONObject()
                    for ((area, rates) in frameRates) {
                        if (includeEta || !area.belongsToEta) groups.put(area.name, JSONArray(rates.map(FrameRateTotals::json)))
                    }
                    if (groups.length() > 0) put("frame_rates", groups)
                }
            }
    }

    companion object {
        fun read(row: JSONObject?): LauncherSession? {
            if (row == null || row.optInt("schema") != 1) return null
            val build = row.optInt("app_version_code").takeIf { it > 0 } ?: return null
            val sdk = row.optInt("sdk").takeIf { it > 0 } ?: return null
            val events = row.optJSONArray("events") ?: return null
            val start = (events.length() - SESSION_LIMIT).coerceAtLeast(0)
            val sites = row.optJSONArray("crash_sites")?.let { data ->
                (0 until minOf(data.length(), CrashSite.LIMIT)).mapNotNull { CrashSite.read(data.optJSONObject(it)) }
            }.orEmpty()
            val rates = row.optJSONObject("frame_rates")?.let { groups ->
                buildMap {
                    for (area in Area.entries) {
                        val values = FrameRates.read(groups.optJSONArray(area.name) ?: continue)
                        if (values.isNotEmpty()) put(area, values)
                    }
                }
            }.orEmpty()
            return LauncherSession(build, sdk, row.optInt("dropped").coerceAtLeast(0),
                (start until events.length()).mapNotNull { LauncherEvent.read(events.optJSONObject(it)) }, sites, rates)
        }
    }
}

internal fun launcherHistory(rows: JSONArray): List<LauncherSession> =
    (rows.length() - 1 downTo 0).asSequence().mapNotNull { LauncherSession.read(rows.optJSONObject(it)) }
        .take(HISTORY_LIMIT).toList().asReversed()

internal class LauncherBuffer {
    private val events = ArrayDeque<LauncherEvent>(SESSION_LIMIT)
    private val frameRates = mutableMapOf<Area, FrameRates>()
    private var dropped = 0

    @Synchronized fun record(event: LauncherEvent) {
        if (events.size == SESSION_LIMIT) {
            events.removeFirst()
            dropped++
        }
        events.addLast(event)
    }

    @Synchronized fun clear() {
        events.clear()
        frameRates.clear()
        dropped = 0
    }

    @Synchronized fun recordFrames(area: Area, rates: List<FrameRateTotals>) {
        if (rates.isNotEmpty()) frameRates.getOrPut(area) { FrameRates() }.merge(rates)
    }

    @Synchronized fun session(build: Int, sdk: Int) = LauncherSession(build, sdk, dropped, events.toList(),
        frameRates = frameRates.mapValues { it.value.snapshot() })
}

internal class InputCounts {
    var gestures = 0
        private set
    var cancelled = 0
        private set
    var maxDelayMs = 0
        private set

    fun record(cancel: Boolean, latencyMs: Long) {
        gestures++
        if (cancel) cancelled++
        maxDelayMs = maxOf(maxDelayMs, latencyMs.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
    }
}

internal class FrameCounts {
    data class Totals(
        val drawn: Int, val overBudget: Int, val frozen: Int, val missedSamples: Int, val longestMs: Int,
        val inputMs: Int, val layoutMs: Int, val drawMs: Int, val gpuMs: Int?,
        val byHz: List<FrameRateTotals> = emptyList(),
    )

    private val rates = FrameRates()
    private var current: FrameRateTotals? = null
    private var interval = 0L

    @Synchronized fun refreshRate(hz: Float) {
        val known = hz.isFinite() && hz > 0
        interval = Math.round(1_000_000_000.0 / if (known) hz.toDouble() else 60.0)
        current = rates.bucket(if (known) Math.round(hz) else 0)
    }

    private var drawn = 0
    private var over = 0
    private var frozen = 0
    private var lost = 0
    private var longest = 0L
    private var input = 0L
    private var layout = 0L
    private var draw = 0L
    private var gpu = -1L

    @Synchronized fun add(
        frameNs: Long, deadlineNs: Long, missedSamples: Int,
        inputNs: Long = 0, layoutNs: Long = 0, drawNs: Long = 0, gpuNs: Long = -1,
    ) {
        lost += missedSamples.coerceAtLeast(0)
        val budget = if (deadlineNs > 0) deadlineNs else interval
        if (frameNs <= 0 || budget <= 0) return
        drawn++
        val late = frameNs > budget
        if (late) over++
        current?.record(late, frameNs, inputNs, layoutNs, drawNs, gpuNs)
        if (frameNs >= 700_000_000) frozen++
        longest = maxOf(longest, frameNs)
        input = maxOf(input, inputNs)
        layout = maxOf(layout, layoutNs)
        draw = maxOf(draw, drawNs)
        gpu = maxOf(gpu, gpuNs)
    }

    private fun Long.millis() = (this / 1_000_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    @Synchronized fun snapshot() = Totals(drawn, over, frozen, lost, longest.millis(),
        input.millis(), layout.millis(), draw.millis(), gpu.takeIf { it >= 0 }?.millis(), rates.snapshot())
}

internal class CompletedFrames {
    private class Summary {
        val rates = FrameRates()
        var segments = 0L
        var drawn = 0L
        var late = 0L
        var frozen = 0L
        var lost = 0L
        var minHz = Int.MAX_VALUE
        var maxHz = 0
        var longest = 0
        var input = 0
        var layout = 0
        var draw = 0
        var gpu = -1
    }

    private val byArea = mutableMapOf<Area, Summary>()

    fun record(area: Area, startHz: Int, batch: FrameCounts.Totals) {
        if (batch.drawn == 0) return
        with(byArea.getOrPut(area) { Summary() }) {
            segments++
            drawn += batch.drawn
            late += batch.overBudget
            frozen += batch.frozen
            lost += batch.missedSamples
            minHz = minOf(minHz, startHz)
            maxHz = maxOf(maxHz, startHz)
            longest = maxOf(longest, batch.longestMs)
            input = maxOf(input, batch.inputMs)
            layout = maxOf(layout, batch.layoutMs)
            draw = maxOf(draw, batch.drawMs)
            gpu = maxOf(gpu, batch.gpuMs ?: -1)
            rates.merge(batch.byHz)
        }
    }

    fun clear() = byArea.clear()

    fun json() = JSONArray(byArea.map { (area, item) ->
        JSONObject().put("area", area.name).put("segments", item.segments)
            .put("drawn", item.drawn).put("late", item.late).put("frozen", item.frozen)
            .put("missed_samples", item.lost).put("min_start_hz", item.minHz).put("max_start_hz", item.maxHz)
            .put("longest_ms", item.longest).put("max_input_ms", item.input).put("max_layout_ms", item.layout)
            .put("max_draw_ms", item.draw).putOpt("max_gpu_ms", item.gpu.takeIf { it >= 0 })
            .put("by_refresh_hz", JSONArray(item.rates.snapshot().map(FrameRateTotals::json)))
    })
}
