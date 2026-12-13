package dev.omalauncher.system

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

internal enum class AccessState { MISSING, AVAILABLE, REQUESTING, GRANTED, DENIED, ERROR }
internal enum class XposedStatus { DISCONNECTED, UNSUPPORTED, NO_SCOPE, SCOPED, LOADED, STALE, FAILED }

internal sealed class SystemCommand {
    data class Wifi(val enabled: Boolean) : SystemCommand()

    data class Bluetooth(val enabled: Boolean) : SystemCommand()

    data class Stop(val user: Int, val pkg: String) : SystemCommand() {
        init {
            require(user in 0..21474 && validPackage(pkg))
        }
    }

    fun argv(): List<String> =
        when (this) {
            is Wifi -> listOf("/system/bin/cmd", "wifi", "set-wifi-enabled", if (enabled) "enabled" else "disabled")
            is Bluetooth -> listOf("/system/bin/cmd", "bluetooth_manager", if (enabled) "enable" else "disable")
            is Stop -> listOf("/system/bin/cmd", "activity", "force-stop", "--user", user.toString(), pkg)
        }

    fun encode(): String =
        when (this) {
            is Wifi -> if (enabled) "wifi+" else "wifi-"
            is Bluetooth -> if (enabled) "bt+" else "bt-"
            is Stop -> "stop:$user:$pkg"
        }

    companion object {
        private val part = Regex("[A-Za-z][A-Za-z0-9_]*")

        fun validPackage(name: String): Boolean =
            name.length in 3..255 && '.' in name && name.split('.').all(part::matches)

        fun decode(raw: String): SystemCommand? {
            if (raw.length > 266) return null
            return when (raw) {
                "wifi+" -> Wifi(true)
                "wifi-" -> Wifi(false)
                "bt+" -> Bluetooth(true)
                "bt-" -> Bluetooth(false)
                else -> {
                    val fields = raw.split(':', limit = 3)
                    if (fields.size != 3 || fields[0] != "stop" || !validPackage(fields[2])) return null
                    val user = fields[1].toIntOrNull() ?: return null
                    if (user !in 0..21474 || fields[1] != user.toString()) return null
                    Stop(user, fields[2])
                }
            }
        }
    }
}

internal fun commandReply(input: InputStream, timeoutMillis: Long = 1_000): String? {
    val read = FutureTask { input.readUpTo(129) }
    thread(name = "oml-system-reply", isDaemon = true) { read.run() }
    val bytes = try {
        read.get(timeoutMillis, TimeUnit.MILLISECONDS)
    } catch (_: ExecutionException) {
        return null
    } catch (_: TimeoutException) {
        return null
    } finally {
        read.cancel(true)
    }
    if (bytes.size > 128) return null
    return bytes.toString(Charsets.UTF_8).trim().ifEmpty { null }
}

internal object CommandRunner {
    fun probe(): AccessState =
        try {
            val uid = launch(listOf("su", "-c", "/system/bin/id -u"), capture = true, seconds = 30)
            if (uid == "0") AccessState.GRANTED else AccessState.DENIED
        } catch (_: IOException) {
            AccessState.MISSING
        } catch (_: Exception) {
            AccessState.ERROR
        }

    fun root(action: SystemCommand): Boolean = runCatching {
        launch(listOf("su", "-c", action.argv().joinToString(" "))) != null
    }.getOrDefault(false)

    fun shell(action: SystemCommand): Boolean = runCatching { launch(action.argv()) != null }.getOrDefault(false)

    fun saver(action: SaverCommand): String? = try {
        launch(listOf("su", "-c", action.command), capture = action == SaverCommand.DATA_STATUS)
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun launch(argv: List<String>, capture: Boolean = false, seconds: Long = 6): String? {
        val sink = File("/dev/null")
        val builder = ProcessBuilder(argv).redirectError(sink)
        if (!capture) builder.redirectOutput(sink)
        val proc = builder.start()
        return try {
            proc.outputStream.close()
            if (!proc.waitFor(seconds, TimeUnit.SECONDS) || proc.exitValue() != 0) return null
            if (capture) commandReply(proc.inputStream) else ""
        } finally {
            if (proc.isAlive) proc.destroyForcibly()
            proc.inputStream.close()
            proc.errorStream.close()
        }
    }
}
