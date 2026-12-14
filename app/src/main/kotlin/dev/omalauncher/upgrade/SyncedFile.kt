package dev.omalauncher.upgrade

import android.util.Log
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.system.readUpTo
import dev.omalauncher.widgets.runtime.watchFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE

private const val MAX_FILE_BYTES = 1024 * 1024

private fun writeStaged(path: Path, bytes: ByteArray) {
    FileChannel.open(path, WRITE, NOFOLLOW_LINKS).use { channel ->
        val buffer = ByteBuffer.wrap(bytes)
        while (buffer.hasRemaining()) channel.write(buffer)
        channel.force(true)
    }
}

private inline fun tryFile(action: () -> Boolean): Boolean = try {
    action()
} catch (_: IOException) {
    false
} catch (_: SecurityException) {
    false
}

private class StagedFile(private val path: Path) {
    private var staged: Path? = null
    private var backup: Path? = null
    private lateinit var original: Map<String, Any>
    private lateinit var replacement: Map<String, Any>
    private lateinit var backupStamp: Map<String, Any>

    private fun bytes(file: Path) = Files.newInputStream(file, NOFOLLOW_LINKS).use { it.readUpTo(MAX_FILE_BYTES + 1) }

    private fun stamp(file: Path): Map<String, Any> {
        if ("unix" in file.fileSystem.supportedFileAttributeViews()) {
            return Files.readAttributes(file, "unix:dev,ino,ctime,lastModifiedTime,size,isRegularFile", NOFOLLOW_LINKS)
        }
        val basic = Files.readAttributes(file, "basic:fileKey,lastModifiedTime,size,isRegularFile", NOFOLLOW_LINKS)
        if (basic["isRegularFile"] != true || basic["size"] as Long > MAX_FILE_BYTES) return basic
        return basic + ("content" to ByteBuffer.wrap(bytes(file)))
    }

    fun prepare(expected: String?, text: String, keepOriginal: Boolean): Boolean {
        original = stamp(path)
        if (original["isRegularFile"] != true || original["size"] as Long > MAX_FILE_BYTES) return false
        val bytes = bytes(path)
        if (bytes.size > MAX_FILE_BYTES || bytes.decodeToString(throwOnInvalidSequence = true).trimEnd() != expected) return false
        val next = text.encodeToByteArray(throwOnInvalidSequence = true)
        if (next.size > MAX_FILE_BYTES) return false
        val temp = Files.createTempFile(path.parent, ".restore-", ".tmp")
        staged = temp
        writeStaged(temp, next)
        replacement = stamp(temp)
        if (replacement["isRegularFile"] != true) return false
        if (keepOriginal) {
            val saved = Files.createTempFile(path.parent, ".restore-", ".bak")
            backup = saved
            writeStaged(saved, bytes)
            backupStamp = stamp(saved)
            if (backupStamp["isRegularFile"] != true) return false
        }
        return true
    }

    fun install() = tryFile {
        val source = checkNotNull(staged)
        if (stamp(source) != replacement || stamp(path) != original) return@tryFile false
        Files.move(source, path, ATOMIC_MOVE, REPLACE_EXISTING)
        staged = null
        true
    }

    fun restore(text: String) {
        val saved = checkNotNull(backup)
        backup = null
        if (stamp(path) - "ctime" != replacement - "ctime" || !bytes(path).contentEquals(text.toByteArray())) return
        if (stamp(saved) != backupStamp) throw IOException("Changed backup: $saved")
        Files.move(saved, path, ATOMIC_MOVE, REPLACE_EXISTING)
    }

    fun discard() {
        staged?.let(Files::deleteIfExists)
        backup?.let(Files::deleteIfExists)
    }
}

/** Never writes over an edit it hasn't read, or over a file that didn't parse. */
@MainThread
class SyncedFile(
    val file: File,
    private val errorsFile: File,
    private val what: String,
    private val render: () -> String,
) {
    private val tag = file.name

    private var problems = emptyList<String>()
    private val reported = LinkedHashSet<String>()

    var errors by mutableStateOf(emptyList<String>())
        private set

    /** A write's change can arrive after the next write. */
    private val ours = ArrayDeque<String>()

    /**
     * The file's text as we last knew it, written or read, without its end. A save finding something
     * else there leaves it be: someone wrote it since, and the watch will read it.
     */
    @Volatile private var onDisk: String? = null

    @Volatile private var external = 0

    /** Whether the file parsed when last read. Until it does, nothing is saved over it: it holds the user's work. */
    var readable = true

    var onWritten: (String) -> Unit = {}

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val writing = Mutex()
    private var saving: Job? = null
    private var watching: Job? = null

    fun open(): String? {
        errors = runCatching { errorsFile.takeIf { it.isFile }?.readLines()?.filter { it.isNotBlank() } }.getOrNull().orEmpty()
        val text = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull() ?: return null
        synchronized(ours) { ours += text }
        onDisk = text.trimEnd()
        return text
    }

    /** Writes the file now, once: the watch started next mustn't take a missing file for one deleted. */
    fun create() {
        val written = render()
        runCatching {
            file.parentFile?.mkdirs()
            writeAtomically(file, written.toByteArray())
        }.onSuccess { onWritten(written) }
            .onFailure { Log.w(tag, "can't save $what", it) }
        synchronized(ours) { ours += written }
        onDisk = written.trimEnd()
        saveErrors()
    }

    fun start(changed: (String) -> Unit) {
        if (watching != null) return
        watching =
            scope.launch {
                watchFile(file).collect { text ->
                    // watchFile trims the end.
                    val mine =
                        synchronized(ours) {
                            val i = ours.indexOfFirst { it.trimEnd() == text }
                            repeat(i + 1) { ours.removeFirst() }
                            i >= 0
                        }
                    if (mine) return@collect
                    // The file is theirs now; a save waiting to go out, or already going, would overwrite it.
                    external++
                    saving?.cancel()
                    onDisk = text
                    reported.clear()
                    changed(text)
                }
            }
    }

    suspend fun settle() {
        if (watching == null) return
        withTimeoutOrNull(SETTLE_MS) {
            while (withContext(Dispatchers.IO) { runCatching { file.readText().trimEnd() }.getOrNull() } != onDisk) delay(SETTLE_POLL_MS)
        }
    }

    val exists get() = file.isFile

    fun save() {
        saving?.cancel()
        if (!readable) return
        val since = external
        saving =
            scope.launch {
                delay(SAVE_DELAY_MS)
                val text = render()
                synchronized(ours) {
                    ours += text
                    while (ours.size > MAX_OURS) ours.removeFirst()
                }
                withContext(Dispatchers.IO + NonCancellable) {
                    writing.withLock {
                        val there = runCatching { file.takeIf { it.isFile }?.readText() ?: "" }.getOrNull()?.trimEnd()
                        if (since != external || there != onDisk) {
                            synchronized(ours) { ours.remove(text) }
                            return@withLock
                        }
                        runCatching {
                            file.parentFile?.mkdirs()
                            writeAtomically(file, text.toByteArray())
                        }.onSuccess {
                            onDisk = text.trimEnd()
                            onWritten(text)
                        }.onFailure { Log.w(tag, "can't save $what", it) }
                    }
                }
            }
    }

    internal suspend fun replace(text: String, current: () -> Boolean, apply: () -> Unit): Boolean {
        val since = external
        val pending = saving
        pending?.join()
        fun ready() = readable && saving === pending && since == external && current()
        if (!ready()) return false
        return withContext(NonCancellable) {
            writing.withLock {
                val path = file.toPath()
                val staged = withContext(Dispatchers.IO) { Files.createTempFile(path.parent, ".restore-", ".tmp") }
                var moved = false
                try {
                    val matches = withContext(Dispatchers.IO) {
                        writeStaged(staged, text.encodeToByteArray(throwOnInvalidSequence = true))
                        Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.newInputStream(path, NOFOLLOW_LINKS).use {
                            it.readUpTo(MAX_FILE_BYTES + 1).decodeToString(throwOnInvalidSequence = true).trimEnd() == onDisk
                        }
                    }
                    if (!matches || !ready()) return@withLock false
                    Files.move(staged, path, ATOMIC_MOVE, REPLACE_EXISTING)
                    moved = true
                    remember(text)
                    apply()
                    onWritten(text)
                    true
                } finally {
                    if (!moved) withContext(Dispatchers.IO) { Files.deleteIfExists(staged) }
                }
            }
        }
    }

    private fun remember(text: String) {
        synchronized(ours) {
            ours += text
            while (ours.size > MAX_OURS) ours.removeFirst()
        }
        onDisk = text.trimEnd()
    }

    internal suspend fun replaceTogether(
        text: String,
        other: SyncedFile,
        otherText: String,
        current: () -> Boolean,
        apply: () -> Unit,
    ): Boolean {
        val path = file.toPath().toAbsolutePath().normalize()
        val otherPath = other.file.toPath().toAbsolutePath().normalize()
        if (path == otherPath) return false
        val since = external
        val otherSince = other.external
        val pending = saving
        val otherPending = other.saving
        pending?.join()
        otherPending?.join()
        val expected = onDisk
        val otherExpected = other.onDisk
        fun ready() = readable && other.readable && since == external && otherSince == other.external &&
            saving === pending && other.saving === otherPending && onDisk == expected && other.onDisk == otherExpected && current()
        if (!ready()) return false
        val (first, second) = if (path < otherPath) writing to other.writing else other.writing to writing
        return withContext(NonCancellable) {
            first.withLock {
                second.withLock commit@{
                    val home = StagedFile(path)
                    val style = StagedFile(otherPath)
                    try {
                        val prepared = withContext(Dispatchers.IO) {
                            tryFile {
                                home.prepare(expected, text, keepOriginal = true) &&
                                    style.prepare(otherExpected, otherText, keepOriginal = false) && !Files.isSameFile(path, otherPath)
                            }
                        }
                        if (!prepared || !ready() || !home.install()) return@commit false
                        if (!style.install()) {
                            home.restore(text)
                            return@commit false
                        }
                        remember(text)
                        other.remember(otherText)
                        apply()
                        onWritten(text)
                        other.onWritten(otherText)
                        true
                    } finally {
                        withContext(Dispatchers.IO) {
                            home.discard()
                            style.discard()
                        }
                    }
                }
            }
        }
    }

    fun setProblems(all: List<String>) {
        problems = all
        saveErrors()
    }

    fun report(problem: String) {
        if (reported.add(problem)) saveErrors()
    }

    fun drop(stale: (String) -> Boolean) {
        problems = problems.filterNot(stale)
        reported.removeAll(stale)
        saveErrors()
    }

    private fun saveErrors() {
        val all = problems + reported
        if (all == errors) return
        errors = all
        scope.launch(Dispatchers.IO) {
            writing.withLock {
                runCatching { if (all.isEmpty()) errorsFile.delete() else writeAtomically(errorsFile, (all.joinToString("\n") + "\n").toByteArray()) }
                    .onFailure { Log.w(tag, "can't write the errors of $what", it) }
            }
        }
    }

    private companion object {
        const val SAVE_DELAY_MS = 400L

        const val SETTLE_MS = 3_000L

        const val SETTLE_POLL_MS = 50L

        const val MAX_OURS = 8
    }
}
