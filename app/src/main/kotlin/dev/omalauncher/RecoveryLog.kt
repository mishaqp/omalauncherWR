package dev.omalauncher

internal enum class RecoveryEvent {
    PROCESS, CREATE, START, RESUME, PAUSE, STOP, DESTROY, READY, HOME_INTENT,
    SCREEN_ON, SCREEN_OFF, UNLOCK, FOCUS_IN, FOCUS_OUT, FIRST_COMMIT, FIRST_DRAW,
    START_TO_FOCUS, RESUME_TO_FRAME, START_TO_FRAME, UNLOCK_TO_FRAME, INPUT_DELAY, SLOW_TOUCH,
    EDGE_DOWN, EDGE_UP, EDGE_CANCEL, INPUT_INTERRUPTED, MAIN_QUEUE, STALL_BINDER, STALL_RENDER,
    STALL_LOCK, STALL_LAYOUT, STALL_IO, STALL_OTHER, DISPLAY_SHOW, DISPLAY_HIDE, DISPLAY_ERROR,
    DISPLAY_CANCEL, LINUX_RETIRE, LINUX_RELEASED, TOP_RESUMED, TOP_LOST, FOCUS_PENDING,
    ICON_LAUNCH, QUICKSTEP_REQUEST, QUICKSTEP_REPLY,
}

internal enum class HomeMode { UNKNOWN, OML, HYPR, ANDROID, LINUX, BOTH }

internal data class RecoverySample(
    val at: Long,
    val event: RecoveryEvent,
    val mode: HomeMode,
    val ms: Long,
    val flags: Int,
) {
    fun row() = "$at $event $mode $ms $flags"

    companion object {
        fun read(line: String): RecoverySample? = runCatching {
            val parts = line.split(' ')
            require(parts.size == 5)
            val time = parts[0].toLong()
            val duration = parts[3].toLong()
            val flags = parts[4].toInt()
            require(time >= 0 && duration >= 0 && flags in 0..255)
            RecoverySample(time, RecoveryEvent.valueOf(parts[1]), HomeMode.valueOf(parts[2]), duration, flags)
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
