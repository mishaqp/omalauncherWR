package dev.omalauncher.diagnostics

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray

internal class LauncherHistory(dir: File) {
    private val records = File(dir, "oml-diagnostics-v1.json")
    private val interrupted = File(dir, "oml-diagnostics-crash.json")
    private val temp = File(dir, "oml-diagnostics-pending")
    @Volatile private var enabled = false
    @Volatile private var generation = 0L
    @Volatile var previous: List<LauncherSession> = emptyList()
        private set

    fun load(): Boolean {
        enabled = records.isFile
        if (!enabled) {
            if (interrupted.exists() || temp.exists()) disable()
            return false
        }
        if (records.length() in 1..MAX_BYTES) {
            previous = runCatching { launcherHistory(JSONArray(records.readText())) }.getOrDefault(emptyList())
        }
        if (interrupted.length() in 1..MAX_BYTES) {
            val last = runCatching { launcherHistory(JSONArray(interrupted.readText())) }.getOrNull()
            if (!last.isNullOrEmpty()) {
                Files.move(interrupted.toPath(), records.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                previous = last
            } else interrupted.delete()
        }
        return true
    }

    fun enable(session: LauncherSession) {
        commit(session)
        enabled = true
    }

    @Synchronized fun disable() {
        enabled = false
        generation++
        previous = emptyList()
        Files.deleteIfExists(records.toPath())
        Files.deleteIfExists(interrupted.toPath())
        Files.deleteIfExists(temp.toPath())
    }

    fun write(session: LauncherSession) {
        if (enabled) commit(session)
    }

    private fun encode(session: LauncherSession) =
        JSONArray((previous + session).map { it.json() }).toString().toByteArray().also { require(it.size <= MAX_BYTES) }

    private fun commit(session: LauncherSession) {
        temp.writeBytes(encode(session))
        Files.move(temp.toPath(), records.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun crash(session: LauncherSession) {
        val atStart = generation
        if (!enabled) return
        val data = encode(session)
        synchronized(this) {
            if (enabled && atStart == generation) interrupted.writeBytes(data)
        }
    }

    private companion object {
        const val MAX_BYTES = 512L * 1024
    }
}
