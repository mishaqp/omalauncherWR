package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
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
import java.nio.file.attribute.FileTime
import java.util.UUID

private const val WIDGET_PREFIX = "${EtaWorkspace.WIDGETS}/"
private const val MAX_SOURCE_BYTES = 60 * 1024
private const val MAX_TOTAL_BYTES = 1024 * 1024
private const val MAX_ROWS = 12
private const val MAX_WIDGETS = 128
private const val STABLE_AGE_MS = 2_000L

private fun editableWidget(name: String) = EtaOwlFiles.validName(name) &&
    name !in EtaOwlFiles.LAUNCHER_SOURCES && etaRecoveryPathCandidate(name) != null

private fun validSource(source: String) = source.length <= MAX_SOURCE_BYTES &&
    Charsets.UTF_8.newEncoder().canEncode(source) && source.toByteArray().size <= MAX_SOURCE_BYTES

internal fun etaExpectedOwlWrite(arguments: JSONObject): EtaExpectedWrite? {
    val name = (arguments.opt("file") as? String)?.takeIf(::editableWidget) ?: return null
    val source = (arguments.opt("source") as? String)?.takeIf(::validSource) ?: return null
    return EtaExpectedWrite(WIDGET_PREFIX + name, null, etaRecoverySha256(source.toByteArray()))
}

internal data class EtaFileUndoEntry(
    val requestId: String,
    val name: String,
    val created: Boolean,
    val available: Boolean,
    val at: Long,
    val undone: Boolean,
    val token: String,
)

internal class EtaFileUndoBaseline {
    class Source(val text: String) {
        val bytes = text.toByteArray().size
    }

    private val sources = mutableMapOf<String, Source?>()
    private val earlyResults = mutableMapOf<String, String>()
    private var remaining = MAX_TOTAL_BYTES

    fun canTrack(name: String) = if (name in sources) sources[name] != null || name in earlyResults else sources.size < MAX_WIDGETS

    fun fits(bytes: Long) = bytes in 0L..minOf(MAX_SOURCE_BYTES, remaining).toLong()

    operator fun get(name: String): String? = sources[name]?.text

    fun observeEarlyResult(name: String, sha: String) {
        if (name !in sources) remember(name, null)
        earlyResults[name] = sha
    }

    fun earlyResult(name: String): String? = earlyResults[name]

    fun remember(name: String, source: String?) = retain(name, source?.let(::Source))

    fun retain(name: String, source: Source?) {
        check(name in sources || sources.size < MAX_WIDGETS)
        earlyResults.remove(name)
        remaining += sources[name]?.bytes ?: 0
        sources[name] = source?.takeIf { fits(it.bytes.toLong()) }?.also { remaining -= it.bytes }
    }
}

internal class EtaFileUndo(
    private val files: EtaPrivateFiles,
    private val directory: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dir = directory.toPath()
    private val unix = "unix" in dir.fileSystem.supportedFileAttributeViews()
    private var cached = emptyMap<String, Cached>()

    private data class Stamp(val device: Long, val inode: Long, val changed: FileTime, val modified: FileTime, val bytes: Long)
    private data class Cached(val stamp: Stamp, val source: EtaFileUndoBaseline.Source)

    private fun stamp(path: Path): Stamp? {
        if (!unix) return null
        return runCatching {
            val attributes = Files.readAttributes(path, "unix:dev,ino,ctime,lastModifiedTime,size,isRegularFile", NOFOLLOW_LINKS)
            if (attributes["isRegularFile"] != true) return null
            Stamp(attributes["dev"] as Long, attributes["ino"] as Long, attributes["ctime"] as FileTime,
                attributes["lastModifiedTime"] as FileTime, attributes["size"] as Long)
        }.getOrNull()
    }

    @Synchronized
    fun dropCache() {
        cached = emptyMap()
    }

    @Synchronized
    fun capture(): EtaFileUndoBaseline {
        val previous = cached
        cached = emptyMap()
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw IOException("Widget directory unavailable")
        val baseline = EtaFileUndoBaseline()
        val next = mutableMapOf<String, Cached>()
        val stableBefore = now() - STABLE_AGE_MS
        Files.newDirectoryStream(dir).use { paths ->
            for (path in paths) {
                val name = path.fileName.toString()
                if (!editableWidget(name)) continue
                if (!baseline.canTrack(name)) throw IOException("Too many widgets to snapshot")
                val before = stamp(path)
                if (before != null && !baseline.fits(before.bytes)) {
                    baseline.remember(name, null)
                    continue
                }
                val stable = before?.takeIf { it.changed.toMillis() < stableBefore }
                val hit = previous[name]?.takeIf { it.stamp == stable }
                val source = hit?.source ?: read(name)?.text?.let { EtaFileUndoBaseline.Source(it) }
                if (hit == null && before != null && (source?.bytes?.toLong() != before.bytes || stamp(path) != before)) {
                    baseline.remember(name, null)
                    continue
                }
                baseline.retain(name, source)
                if (stable != null && source != null) next[name] = hit ?: Cached(stable, source)
            }
        }
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) throw IOException("Widget directory unavailable")
        cached = next
        return baseline
    }

    fun record(sessionId: String, requestId: String, baseline: EtaFileUndoBaseline, step: EtaRecoveryStep) {
        if (step.name !in setOf("fileChange", "arch_write_file", "owl_write")) return
        for (file in step.files.take(ETA_RECOVERY_FILE_LIMIT)) {
            if (!file.path.startsWith(WIDGET_PREFIX)) continue
            val name = file.path.removePrefix(WIDGET_PREFIX)
            if (!editableWidget(name) || !baseline.canTrack(name)) continue
            if (step.name != "fileChange" && file.expectedSha256 == null) continue
            when (step.status) {
                EtaToolStatus.Running -> if (!matches(name, baseline[name])) {
                    val early = if (step.name == "fileChange") read(name)?.sha else null
                    if (early == null) baseline.remember(name, null) else baseline.observeEarlyResult(name, early)
                }
                EtaToolStatus.Done -> recordWidget(sessionId, requestId, baseline, name, file.expectedSha256)
                else -> Unit
            }
        }
    }

    fun recordWidget(sessionId: String, requestId: String, baseline: EtaFileUndoBaseline, name: String, sha256: String?) {
        if (!editableWidget(name) || !validId(requestId) || !baseline.canTrack(name)) return
        val previous = baseline[name]
        val after = read(name) ?: return
        if ((sha256 != null && after.sha != sha256) || previous == after.text) return
        val early = baseline.earlyResult(name)
        if (early != null && early != after.sha) {
            baseline.remember(name, null)
            return
        }
        files.locked {
            val rows = load(sessionId)
            val prior = rows.find { it.requestId == requestId && it.name == name }
            val before = if (prior != null && !prior.undone && prior.after == previous) prior.before else previous
            val next = rows.filter { it !== prior }.toMutableList()
            if (before != after.text) {
                next.add(0, Snapshot(requestId, name, before, after.text, System.currentTimeMillis()))
            }
            save(sessionId, next)
            baseline.remember(name, after.text)
        }
    }

    fun entries(sessionId: String): List<EtaFileUndoEntry> =
        files.locked { load(sessionId) }.map { it.entry(matches(it.name, it.expected)) }

    @Synchronized
    fun clear(sessionId: String) {
        cached = emptyMap()
        files.locked { files.delete(key(sessionId)) }
    }

    fun restore(sessionId: String, entry: EtaFileUndoEntry): Boolean = synchronized(EtaOwlFiles.publishLock) {
        files.locked {
            val rows = load(sessionId)
            val row = rows.singleOrNull { it.entry(true) == entry } ?: return@locked false
            if (!matches(row.name, row.expected)) return@locked false
            val target = dir.resolve(row.name)
            val staged = Files.createTempFile(dir, ".eta-undo-", ".tmp")
            try {
                val source = if (row.undone) row.after else row.before
                if (source != null) {
                    FileChannel.open(staged, WRITE, NOFOLLOW_LINKS).use { file ->
                        val buffer = ByteBuffer.wrap(source.toByteArray())
                        while (buffer.hasRemaining()) file.write(buffer)
                        file.force(true)
                    }
                    if (row.expected != null) {
                        val before = Files.getLastModifiedTime(target, NOFOLLOW_LINKS).toMillis()
                        if (Files.getLastModifiedTime(staged, NOFOLLOW_LINKS).toMillis() == before) {
                            Files.setLastModifiedTime(staged, FileTime.fromMillis(before + 1))
                        }
                    }
                }
                val updated = row.copy(undone = !row.undone, token = UUID.randomUUID().toString())
                save(sessionId, rows.map { if (it === row) updated else it })
                var published = false
                try {
                    if (!matches(row.name, row.expected)) return@locked false
                    when {
                        source == null -> Files.move(target, staged, ATOMIC_MOVE, REPLACE_EXISTING)
                        row.expected == null -> Files.createLink(target, staged)
                        else -> Files.move(staged, target, ATOMIC_MOVE, REPLACE_EXISTING)
                    }
                    published = true
                } finally {
                    if (!published) save(sessionId, rows)
                }
                true
            } finally {
                Files.deleteIfExists(staged)
            }
        }
    }

    private fun read(name: String) = runCatching { EtaOwlFiles(directory, name).read(name) }.getOrNull()

    private fun matches(name: String, source: String?) =
        if (source == null) Files.isDirectory(dir, NOFOLLOW_LINKS) && Files.notExists(dir.resolve(name), NOFOLLOW_LINKS)
        else read(name)?.sha == etaRecoverySha256(source.toByteArray())

    private data class Snapshot(
        val requestId: String,
        val name: String,
        val before: String?,
        val after: String,
        val at: Long,
        val undone: Boolean = false,
        val token: String = UUID.randomUUID().toString(),
    ) {
        val expected get() = if (undone) before else after

        fun entry(available: Boolean) = EtaFileUndoEntry(requestId, name, before == null, available, at, undone, token)

        fun json() = JSONObject().put("requestId", requestId).put("name", name).put("before", before ?: JSONObject.NULL)
            .put("after", after).put("at", at).put("undone", undone).put("token", token)
    }

    private fun validId(id: String) = id.length in 1..256 && id.none(Char::isISOControl) && Charsets.UTF_8.newEncoder().canEncode(id)

    private fun key(sessionId: String): String {
        require(validId(sessionId))
        return "widgets-${etaRecoverySha256(sessionId.toByteArray())}.bin"
    }

    private fun load(sessionId: String): List<Snapshot> {
        val key = key(sessionId)
        val data = files.read(key, MAX_TOTAL_BYTES) ?: return emptyList()
        try {
            val payload = Versioned.read(data.decodeToString(throwOnInvalidSequence = true), 1) as JSONObject
            require(payload.opt("scope") == key)
            val rows = payload.getJSONArray("rows")
            require(rows.length() <= MAX_ROWS)
            return List(rows.length()) { i ->
                val row = rows.getJSONObject(i)
                val before = row.get("before").let { if (it === JSONObject.NULL) null else it as String }
                val snapshot = Snapshot(row.get("requestId") as String, row.get("name") as String, before,
                    row.get("after") as String, row.getLong("at"), row.get("undone") as Boolean, row.get("token") as String)
                require(editableWidget(snapshot.name) && validId(snapshot.requestId) && validId(snapshot.token))
                require((before == null || validSource(before)) && validSource(snapshot.after) && before != snapshot.after)
                snapshot
            }.also { list -> require(list.distinctBy { it.requestId to it.name }.size == list.size) }
        } catch (e: Exception) {
            throw IOException("Invalid widget undo history", e)
        }
    }

    private fun save(sessionId: String, snapshots: List<Snapshot>) {
        val key = key(sessionId)
        if (snapshots.isEmpty()) return files.delete(key)
        val rows = JSONArray()
        var bytes = 256
        for (snapshot in snapshots.take(MAX_ROWS)) {
            val row = snapshot.json()
            bytes += row.toString().toByteArray().size + if (snapshot.undone) 2 else 1
            if (bytes > MAX_TOTAL_BYTES) break
            rows.put(row)
        }
        require(rows.length() > 0)
        files.write(key, Versioned.write(1, JSONObject().put("scope", key).put("rows", rows)).toByteArray())
    }
}
