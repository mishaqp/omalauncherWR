package dev.omalauncher.diagnostics

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

internal const val PROBLEM_WINDOW_MS = 5 * 60_000L

internal data class ProblemWindow(val started: Long, val elapsed: Long, val duration: Long? = null) {
    fun remaining(wall: Long, uptime: Long): Long {
        if (duration != null || wall < started || uptime < elapsed) return 0
        return (PROBLEM_WINDOW_MS - maxOf(wall - started, uptime - elapsed)).coerceAtLeast(0)
    }

    fun json() = JSONObject().put("started_at_ms", started).put("elapsed_ms", elapsed).putOpt("duration_ms", duration)

    companion object {
        fun read(data: JSONObject): ProblemWindow? {
            val start = data.optLong("started_at_ms", -1)
            val elapsed = data.optLong("elapsed_ms", -1)
            val duration = if (data.has("duration_ms")) data.optLong("duration_ms", -1) else null
            if (start <= 0 || elapsed < 0 || duration != null && duration !in 0L..PROBLEM_WINDOW_MS) return null
            return ProblemWindow(start, elapsed, duration)
        }
    }
}

internal class ProblemFrames(private val window: ProblemWindow, private val expire: (ProblemWindow) -> Unit) {
    private var ended = false

    fun accepts(wall: Long, elapsed: Long): Boolean {
        if (ended) return false
        if (window.remaining(wall, elapsed) > 0) return true
        ended = true
        expire(window)
        return false
    }
}

internal data class ProblemReport(val window: ProblemWindow, val sessions: List<LauncherSession>) {
    fun json(includeEta: Boolean) = JSONObject().put("schema", 1)
        .put("started_at_ms", window.started).putOpt("duration_ms", window.duration)
        .put("sessions", JSONArray(sessions.map { it.json(includeEta) }))
}

internal class ProblemCapture(root: File, private val build: Int, private val sdk: Int) {
    val directory = File(root, "oml-problem-v1")
    private val marker = File(directory, "window.json")
    private val history = LauncherHistory(directory)
    @Volatile private var log: LauncherBuffer? = null
    @Volatile var window: ProblemWindow? = null
        private set

    fun load() {
        if (!marker.exists()) {
            if (directory.exists()) clear()
            return
        }
        val current = if (marker.length() in 1..512L)
            runCatching { ProblemWindow.read(JSONObject(marker.readText())) }.getOrNull()
        else null
        if (current == null || !history.load()) {
            clear()
            return
        }
        window = current
        if (current.duration == null) log = LauncherBuffer()
    }

    private fun commit(current: ProblemWindow) {
        val temp = File(directory, "pending")
        temp.writeText(current.json().toString())
        Files.move(temp.toPath(), marker.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun start(current: ProblemWindow) {
        check(window == null)
        check(directory.isDirectory || directory.mkdirs())
        val buffer = LauncherBuffer()
        history.enable(buffer.session(build, sdk))
        commit(current)
        log = buffer
        window = current
    }

    fun record(active: ProblemWindow, event: LauncherEvent) {
        val buffer = log ?: return
        if (active === window && active.duration == null) buffer.record(event)
    }

    fun recordFrames(active: ProblemWindow, area: Area, rates: List<FrameRateTotals>) {
        val buffer = log ?: return
        if (active === window && active.duration == null) buffer.recordFrames(area, rates)
    }

    fun save() {
        log?.let { history.write(it.session(build, sdk)) }
    }

    fun crash(error: Throwable) {
        val session = log?.session(build, sdk) ?: return
        history.crash(runCatching { session.withCrashSites(error) }.getOrDefault(session))
    }

    fun finish(wall: Long, uptime: Long) {
        val active = window?.takeIf { it.duration == null } ?: return
        val ended = active.copy(duration = PROBLEM_WINDOW_MS - active.remaining(wall, uptime))
        window = ended
        try {
            commit(ended)
        } catch (error: IOException) {
            Files.deleteIfExists(marker.toPath())
            throw error
        }
        save()
    }

    fun report(): ProblemReport? {
        val stamp = window ?: return null
        return ProblemReport(stamp, history.previous + listOfNotNull(log?.session(build, sdk)))
    }

    fun clear() {
        window = null
        log = null
        Files.deleteIfExists(marker.toPath())
        history.disable()
        check(directory.deleteRecursively())
    }
}
