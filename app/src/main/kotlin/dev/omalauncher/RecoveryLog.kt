package dev.omalauncher

import dev.omalauncher.apps.IconSource
import dev.omalauncher.apps.IconMatch
import dev.omalauncher.apps.QuickstepResult

internal data class QuickstepTrace(
    val number: Int,
    val source: IconSource?,
    val destination: IconSource? = null,
    val match: IconMatch? = null,
    val result: QuickstepResult? = null,
) {
    fun row() = "q=$number from=${source ?: "-"} to=${destination ?: "-"} match=${match ?: "-"} result=${result ?: "-"}"

    companion object {
        fun read(parts: List<String>): QuickstepTrace {
            require(parts.size == 10)
            fun value(index: Int) = parts[index].substringAfter('=').takeUnless { it == "-" }
            val trace = QuickstepTrace(
                parts[5].substringAfter('=').toInt(), value(6)?.let(IconSource::valueOf), value(7)?.let(IconSource::valueOf),
                value(8)?.let(IconMatch::valueOf), value(9)?.let(QuickstepResult::valueOf),
            )
            require(trace.number >= 0 && trace.row() == parts.drop(5).joinToString(" "))
            return trace
        }
    }
}

internal enum class RecoveryEvent {
    PROCESS, CREATE, START, RESUME, PAUSE, STOP, DESTROY, READY, HOME_INTENT,
    SCREEN_ON, SCREEN_OFF, UNLOCK, FOCUS_IN, FOCUS_OUT, FIRST_COMMIT, FIRST_DRAW,
    START_TO_FOCUS, RESUME_TO_FRAME, START_TO_FRAME, UNLOCK_TO_FRAME, INPUT_DELAY, SLOW_TOUCH,
    EDGE_DOWN, EDGE_UP, EDGE_CANCEL, INPUT_INTERRUPTED, MAIN_QUEUE, STALL_BINDER, STALL_RENDER,
    STALL_LOCK, STALL_LAYOUT, STALL_IO, STALL_OTHER, DISPLAY_SHOW, DISPLAY_HIDE, DISPLAY_ERROR,
    DISPLAY_CANCEL, LINUX_RETIRE, LINUX_RELEASED, TOP_RESUMED, TOP_LOST, FOCUS_PENDING,
    ICON_LAUNCH, QUICKSTEP_REQUEST, QUICKSTEP_REPLY, QUICKSTEP_SKIP, HOME_WITHOUT_CONTRACT,
}

internal enum class HomeMode { UNKNOWN, OML, HYPR, ANDROID, LINUX, BOTH }

internal data class RecoverySample(
    val at: Long,
    val event: RecoveryEvent,
    val mode: HomeMode,
    val ms: Long,
    val flags: Int,
    val trace: QuickstepTrace? = null,
) {
    fun row() = "$at $event $mode $ms $flags" + (trace?.let { " ${it.row()}" } ?: "")

    companion object {
        fun read(line: String): RecoverySample? = runCatching {
            val parts = line.split(' ')
            val trace = if (parts.size == 5) null else QuickstepTrace.read(parts)
            val time = parts[0].toLong()
            val duration = parts[3].toLong()
            val flags = parts[4].toInt()
            require(time >= 0 && duration >= 0 && flags in 0..255)
            RecoverySample(time, RecoveryEvent.valueOf(parts[1]), HomeMode.valueOf(parts[2]), duration, flags, trace)
        }.getOrNull()
    }
}

internal class RecoveryLog {
    private val rows = ArrayDeque<RecoverySample>()

    @Synchronized fun add(sample: RecoverySample) {
        if (rows.size == LIMIT) rows.removeFirst()
        rows.addLast(sample)
    }

    @Synchronized fun snapshot() = rows.toList()

    companion object {
        const val LIMIT = 240

        fun classify(trace: Array<StackTraceElement>): RecoveryEvent {
            fun matches(fragment: String) = trace.any { fragment in it.className }
            return when {
                matches("android.os.BinderProxy") -> RecoveryEvent.STALL_BINDER
                matches("WindowRenderer") || matches("ThreadedRenderer") || matches("SurfaceTexture") -> RecoveryEvent.STALL_RENDER
                matches("java.util.concurrent.locks") || matches("CountDownLatch") -> RecoveryEvent.STALL_LOCK
                matches("androidx.compose") || matches("android.view.ViewRootImpl") -> RecoveryEvent.STALL_LAYOUT
                matches("java.io.") || matches("android.database.") -> RecoveryEvent.STALL_IO
                else -> RecoveryEvent.STALL_OTHER
            }
        }
    }
}
