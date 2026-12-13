package dev.omalauncher.widgets.runtime

import android.os.FileObserver
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import dev.omalauncher.system.readUpTo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream

private const val MAX_FILE_BYTES = 1 shl 20

/** Editors and `jq ... > tmp && mv` save by a rename, which inotify sees only on the folder. */
fun watchFile(file: File): Flow<String> = watchFile { file }

fun watchFile(locate: () -> File?): Flow<String> = watchChanges(locate) { it?.let(::read).orEmpty() }

internal fun watchLocalFile(locate: () -> File?): Flow<String?> = watchChanges(locate) { it?.let(::readLocal) }

private fun <T> watchChanges(locate: () -> File?, load: (File?) -> T): Flow<T> =
    callbackFlow {
        val changed = Channel<Unit>(Channel.CONFLATED)
        var observer: FileObserver? = null
        var watched: File? = null

        fun watch(file: File?) {
            if (observer != null && watched == file && file?.parentFile?.isDirectory == true) return
            observer?.stopWatching()
            observer = null
            watched = null
            val dir = file?.parentFile ?: return
            if (!dir.isDirectory) return
            val name = file.name
            val mask = FileObserver.CLOSE_WRITE or FileObserver.MODIFY or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.CREATE or FileObserver.DELETE
            observer =
                object : FileObserver(dir, mask) {
                    override fun onEvent(
                        event: Int,
                        path: String?,
                    ) {
                        if (path == name) changed.trySend(Unit)
                    }
                }.also { it.startWatching() }
            watched = file
        }

        val loop =
            launch {
                var stamp: Pair<String, Pair<Long, Long>>? = null
                var force = true
                while (isActive) {
                    val file = locate()
                    watch(file)
                    val now = file?.let { it.path to (it.lastModified() to it.length()) }
                    if (force || now != stamp) {
                        stamp = now
                        send(load(file))
                    }
                    force = withTimeoutOrNull(if (observer != null) 30_000L else 5_000L) { changed.receive() } != null
                    if (force) delay(100)
                }
            }
        awaitClose {
            loop.cancel()
            observer?.stopWatching()
        }
    }.flowOn(Dispatchers.IO).distinctUntilChanged()

private fun read(file: File): String =
    runCatching {
        if (!file.isFile) return ""
        String(file.inputStream().use { it.readUpTo(MAX_FILE_BYTES) }, Charsets.UTF_8).trimEnd()
    }.getOrDefault("")

private fun readLocal(file: File): String? = readLocalBytes(file, MAX_FILE_BYTES)?.toString(Charsets.UTF_8)?.trimEnd()

internal fun readLocalBytes(file: File, limit: Int): ByteArray? {
    val flags = OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC
    fun directory(path: String): ParcelFileDescriptor {
        val fd = Os.open(path, O_PATH or flags, 0)
        return try {
            require(OsConstants.S_ISDIR(Os.fstat(fd).st_mode))
            ParcelFileDescriptor.dup(fd)
        } finally {
            Os.close(fd)
        }
    }
    return try {
        var parent = directory("/")
        try {
            for (part in file.toPath().parent) {
                val old = parent
                parent = directory("/proc/self/fd/${old.fd}/$part")
                old.close()
            }
            val fd = Os.open("/proc/self/fd/${parent.fd}/${file.name}", OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or flags, 0)
            try {
                val stat = Os.fstat(fd)
                if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_nlink != 1L) return null
                FileInputStream(fd).use { it.readUpTo(limit) }
            } finally {
                if (fd.valid()) Os.close(fd)
            }
        } finally {
            parent.close()
        }
    } catch (e: ErrnoException) {
        if (e.errno == OsConstants.ENOENT) byteArrayOf() else null
    } catch (_: Exception) {
        null
    }
}

private const val O_PATH = 0x200000
