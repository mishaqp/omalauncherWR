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
    return EtaExpectedWrite(WIDGET_PREFIX + name, null, etaRecoverySha256(source.toByteArray()), arguments.opt("base_sha256") as? String)
}

internal enum class EtaHistoryMismatch { Modified, Disconnected }

internal data class EtaFileUndoEntry(
    val requestId: String,
    val name: String,
    val at: Long,
    val token: String,
    val before: String?,
    val after: String,
    val currentToken: String,
    val currentSource: String?,
    val mismatch: EtaHistoryMismatch?,
    val selectAfter: Boolean = currentSource == before,
    val currentRequestId: String = requestId,
) {
    val projectFile get() = name.startsWith('/')
    val created get() = before == null
    val undone get() = mismatch == null && currentSource == before
    val selectedSource get() = if (selectAfter) after else before
    val current get() = mismatch == null && currentSource == selectedSource
    val available get() = mismatch == null && !current

    fun ownedBy(owns: (String) -> Boolean) = owns(requestId) && (requestId == currentRequestId || owns(currentRequestId))

    override fun toString() = "EtaFileUndoEntry(token=$token, available=$available)"
}

internal class EtaFileUndoBaseline {
    class Source(val text: String) {
        val bytes = text.toByteArray().size
    }

    class Pending(val id: String, val workspace: String, val file: EtaRecoveryFile, val before: String?)
    var pending: Pending? = null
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
    private val onSavedWidget: ((String, String) -> Unit)? = null,
    private val project: () -> EtaProjectFiles? = { null },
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

    fun record(
        sessionId: String, requestId: String, baseline: EtaFileUndoBaseline, step: EtaRecoveryStep, baseSha256: String? = null,
    ) {
        if (step.name !in setOf("fileChange", "arch_write_file", "owl_write")) return
        for (file in step.files.take(ETA_RECOVERY_FILE_LIMIT)) {
            if (!file.path.startsWith(WIDGET_PREFIX)) {
                if (step.name == "arch_write_file" && step.files.size == 1 && file.expectedSha256 != null) {
                    recordProject(sessionId, requestId, baseline, step, file, baseSha256)
                }
                continue
            }
            val name = file.path.removePrefix(WIDGET_PREFIX)
            if (!editableWidget(name) || !baseline.canTrack(name)) continue
            if (step.name != "fileChange" && file.expectedSha256 == null) continue
            when (step.status) {
                EtaToolStatus.Running -> if (step.name != "fileChange" &&
                    baseline[name]?.let { etaRecoverySha256(it.toByteArray()) } != baseSha256) {
                    baseline.remember(name, null)
                } else if (!matches(name, baseline[name])) {
                    val early = if (step.name == "fileChange") read(name)?.sha else null
                    if (early == null) baseline.remember(name, null) else baseline.observeEarlyResult(name, early)
                }
                EtaToolStatus.Done -> recordWidget(sessionId, requestId, baseline, name, file.expectedSha256)
                else -> Unit
            }
        }
    }

    private fun recordProject(
        sessionId: String, requestId: String, baseline: EtaFileUndoBaseline, step: EtaRecoveryStep, file: EtaRecoveryFile,
        baseSha256: String?,
    ) {
        val projectFiles = project() ?: return
        val pending = baseline.pending
        baseline.pending = null
        if (!validId(requestId)) return
        val revision = projectFiles.read(file.path) ?: return
        if (step.status == EtaToolStatus.Running) {
            if (revision.text?.let { etaRecoverySha256(it.toByteArray()) } != baseSha256) return
            baseline.pending = EtaFileUndoBaseline.Pending(step.id, projectFiles.workspace, file, revision.text)
        } else if (step.status == EtaToolStatus.Done && pending != null && pending.id == step.id &&
            pending.file == file && pending.workspace == projectFiles.workspace) {
            val text = revision.text ?: return
            if (pending.before != text && etaRecoverySha256(text.toByteArray()) == file.expectedSha256) {
                recordVersion(sessionId, requestId, file.path, pending.before, text, projectFiles.workspace)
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
        recordVersion(sessionId, requestId, name, previous, after.text)
        baseline.remember(name, after.text)
        notifyGallery(name, after.text)
    }

    private fun recordVersion(
        sessionId: String, requestId: String, name: String, previous: String?, text: String, workspace: String? = null,
    ) {
        files.locked {
            val rows = load(sessionId, workspace != null)
            val prior = rows.find { it.requestId == requestId && it.name == name && it.workspace == workspace }
            val before = if (prior != null && !prior.undone && prior.after == previous) prior.before else previous
            val next = rows.filter { it !== prior }.map {
                if (it.name == name && it.workspace == workspace) it.copy(active = false) else it
            }.toMutableList()
            if (before != text) {
                next.add(0, Snapshot(requestId, name, before, text, now(), active = true, workspace = workspace))
            } else {
                val index = next.indexOfFirst { it.name == name && it.workspace == workspace && it.contains(text) }
                if (index >= 0) next[index] = next[index].activate(text)
            }
            save(sessionId, next, projects = workspace != null)
        }
    }

    private fun notifyGallery(name: String, source: String) {
        val capture = onSavedWidget ?: return
        if (!matches(name, source)) return
        try {
            capture(name, source)
        } catch (_: Exception) {
            return
        }
    }

    fun entries(sessionId: String): List<EtaFileUndoEntry> {
        val rows = files.locked { readRows(sessionId) }
        return revisions(rows)
    }

    private fun readRows(sessionId: String): List<Snapshot> {
        val widgets = load(sessionId)
        val activeProject = project() ?: return widgets
        val projects = load(sessionId, true).filter {
            it.workspace == activeProject.workspace && activeProject.accepts(it.name)
        }
        return (widgets + projects).sortedByDescending { it.at }
    }

    private fun revisions(rows: List<Snapshot>): List<EtaFileUndoEntry> {
        val histories = rows.groupBy { it.name }.mapValues { History(it.value) }
        return rows.map { histories.getValue(it.name).entry(it) }
    }

    fun restoreGroup(sessionId: String, selected: List<EtaFileUndoEntry>): EtaGroupRestore {
        if (selected.isEmpty() || selected.size > MAX_ROWS * 2 || selected.any { !it.canUndoInGroup } ||
            selected.any { it.requestId != selected.first().requestId } || selected.distinctBy { it.name }.size != selected.size) {
            return EtaGroupRestore.Conflict
        }
        val request = selected.map { it.copy(selectAfter = false) }
        val result = synchronized(EtaOwlFiles.publishLock) {
            files.locked {
                val current = revisions(readRows(sessionId))
                if (request.any { it !in current }) return@locked EtaGroupRestore.Conflict
                val applied = mutableListOf<EtaFileUndoEntry>()
                for (entry in request) {
                    val ok = try {
                        publish(sessionId, entry)
                    } catch (_: Exception) {
                        false
                    }
                    if (!ok) return@locked compensate(sessionId, applied)
                    applied.add(entry)
                }
                EtaGroupRestore.Applied
            }
        }
        if (result == EtaGroupRestore.Applied) {
            for (entry in request) if (!entry.projectFile) entry.before?.let { notifyGallery(entry.name, it) }
        }
        return result
    }

    private fun compensate(sessionId: String, applied: List<EtaFileUndoEntry>): EtaGroupRestore {
        var complete = true
        for (entry in applied.asReversed()) {
            val restored = try {
                val rows = readRows(sessionId).filter { it.name == entry.name }
                val undo = revisions(rows).singleOrNull { it.requestId == entry.requestId && it.currentToken == it.token }
                undo != null && undo.undone && undo.before == entry.before && undo.after == entry.after &&
                    publish(sessionId, undo.copy(selectAfter = true))
            } catch (_: Exception) {
                false
            }
            if (!restored) complete = false
        }
        return if (complete) EtaGroupRestore.Conflict else EtaGroupRestore.Partial
    }

    private fun activeSnapshot(rows: List<Snapshot>): Snapshot {
        rows.firstOrNull { it.active }?.let { return it }
        var legacy = rows.first()
        for (older in rows.drop(1)) {
            if (!legacy.undone || legacy.before != older.after) break
            legacy = older
        }
        return legacy
    }

    private inner class History(rows: List<Snapshot>) {
        val head = activeSnapshot(rows)
        private val connected = mutableSetOf<String>()
        private val modified: Boolean

        init {
            modified = if (head.workspace != null) {
                val current = project()?.takeIf { it.workspace == head.workspace }?.read(head.name)
                current == null || current.text != head.expected
            } else !matches(head.name, head.expected)
            connected.add(head.after)
            head.before?.let(connected::add)
            do {
                val previous = connected.size
                for (row in rows) {
                    if (row.after in connected || row.before in connected) {
                        connected.add(row.after)
                        row.before?.let(connected::add)
                    }
                }
            } while (connected.size != previous)
        }

        fun entry(row: Snapshot): EtaFileUndoEntry {
            val mismatch = when {
                modified -> EtaHistoryMismatch.Modified
                row.after !in connected -> EtaHistoryMismatch.Disconnected
                else -> null
            }
            return EtaFileUndoEntry(row.requestId, row.name, row.at, row.token, row.before, row.after,
                head.token, head.expected, mismatch, currentRequestId = head.requestId)
        }
    }

    @Synchronized
    fun clear(sessionId: String) {
        cached = emptyMap()
        files.locked {
            files.delete(key(sessionId))
            files.delete(key(sessionId, true))
        }
    }

    fun restore(sessionId: String, entry: EtaFileUndoEntry): Boolean {
        if (!entry.available) return false
        if (entry.projectFile) return files.locked { publish(sessionId, entry) }
        val restored = synchronized(EtaOwlFiles.publishLock) {
            files.locked { publish(sessionId, entry) }
        }
        if (restored) entry.selectedSource?.let { notifyGallery(entry.name, it) }
        return restored
    }

    private fun publish(sessionId: String, entry: EtaFileUndoEntry): Boolean {
        val projectFiles = if (entry.projectFile) project() ?: return false else null
        val rows = load(sessionId, entry.projectFile)
        val versions = rows.filter { it.name == entry.name && it.workspace == projectFiles?.workspace }
        val row = versions.singleOrNull { it.token == entry.token } ?: return false
        val history = History(versions)
        if (history.entry(row).copy(selectAfter = entry.selectAfter) != entry) return false
        val expected = history.head.expected
        val source = entry.selectedSource
        val updated = row.activate(source)
        fun updateHistory() {
            save(sessionId, rows.map {
                when {
                    it === row -> updated
                    it.name == row.name && it.workspace == row.workspace -> it.copy(active = false)
                    else -> it
                }
            }, keepAll = true, projects = entry.projectFile)
        }
        if (projectFiles != null) {
            updateHistory()
            var published = false
            try {
                published = projectFiles.replace(row.name, expected, source)
                return published
            } finally {
                if (!published) save(sessionId, rows, keepAll = true, projects = true)
            }
        }
        val target = dir.resolve(row.name)
        val staged = Files.createTempFile(dir, ".eta-undo-", ".tmp")
        try {
            if (source != null) {
                FileChannel.open(staged, WRITE, NOFOLLOW_LINKS).use { file ->
                    val buffer = ByteBuffer.wrap(source.toByteArray())
                    while (buffer.hasRemaining()) file.write(buffer)
                    file.force(true)
                }
                if (expected != null) {
                    val before = Files.getLastModifiedTime(target, NOFOLLOW_LINKS).toMillis()
                    if (Files.getLastModifiedTime(staged, NOFOLLOW_LINKS).toMillis() == before) {
                        Files.setLastModifiedTime(staged, FileTime.fromMillis(before + 1))
                    }
                }
            }
            updateHistory()
            var published = false
            try {
                if (!matches(row.name, expected)) return false
                when {
                    source == null -> Files.move(target, staged, ATOMIC_MOVE, REPLACE_EXISTING)
                    expected == null -> Files.createLink(target, staged)
                    else -> Files.move(staged, target, ATOMIC_MOVE, REPLACE_EXISTING)
                }
                published = true
            } finally {
                if (!published) save(sessionId, rows, keepAll = true)
            }
            return true
        } finally {
            Files.deleteIfExists(staged)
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
        val active: Boolean = false,
        val workspace: String? = null,
    ) {
        val expected get() = if (undone) before else after

        fun contains(source: String?) = before == source || after == source

        fun activate(source: String?): Snapshot {
            require(contains(source))
            return copy(undone = before == source, active = true, token = UUID.randomUUID().toString())
        }

        fun json() = JSONObject().put("requestId", requestId).put("name", name).put("before", before ?: JSONObject.NULL)
            .put("after", after).put("at", at).put("undone", undone).put("token", token)
            .apply { if (active) put("active", true) }.putOpt("workspace", workspace)
    }

    private fun validId(id: String) = id.length in 1..256 && id.none(Char::isISOControl) && Charsets.UTF_8.newEncoder().canEncode(id)

    private fun key(sessionId: String, projects: Boolean = false): String {
        require(validId(sessionId))
        val prefix = if (projects) "projects" else "widgets"
        return "$prefix-${etaRecoverySha256(sessionId.toByteArray())}.bin"
    }

    private fun load(sessionId: String, projects: Boolean = false): List<Snapshot> {
        val key = key(sessionId, projects)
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
                    row.get("after") as String, row.getLong("at"), row.get("undone") as Boolean, row.get("token") as String,
                    if (row.has("active")) row.get("active") as Boolean else false,
                    if (projects) row.get("workspace") as String else null)
                if (projects) {
                    require(etaReviewablePath(snapshot.name) &&
                        etaRecoveryGuestPath(snapshot.name, requireNotNull(snapshot.workspace)) == snapshot.name)
                } else require(editableWidget(snapshot.name))
                require(validId(snapshot.requestId) && validId(snapshot.token))
                require((before == null || validSource(before)) && validSource(snapshot.after) && before != snapshot.after)
                snapshot
            }.also { list ->
                require(list.distinctBy { Triple(it.requestId, it.name, it.workspace) }.size == list.size)
                require(list.distinctBy { it.token }.size == list.size)
                require(list.groupBy { it.workspace to it.name }.values.all { versions -> versions.count { it.active } <= 1 })
            }
        } catch (e: Exception) {
            throw IOException("Invalid widget undo history", e)
        }
    }

    private class Encoded(val snapshot: Snapshot) {
        val json = snapshot.json()
        val bytes = json.toString().toByteArray().size + if (snapshot.undone) 2 else 1
    }

    private fun save(sessionId: String, snapshots: List<Snapshot>, keepAll: Boolean = false, projects: Boolean = false) {
        val key = key(sessionId, projects)
        if (snapshots.isEmpty()) return files.delete(key)
        val rows = snapshots.map(::Encoded).toMutableList()
        var bytes = 256 + rows.sumOf { it.bytes }
        while (rows.size > MAX_ROWS || bytes > MAX_TOTAL_BYTES) {
            if (keepAll) throw IOException("Widget history size limit")
            var drop = rows.lastIndex
            val oldest = rows.last().snapshot
            val versions = rows.map { it.snapshot }.filter { it.name == oldest.name && it.workspace == oldest.workspace }
            if (versions.size > 1 && activeSnapshot(versions) === oldest) {
                val index = rows.indexOfFirst {
                    it.snapshot.name == oldest.name && it.snapshot.workspace == oldest.workspace && it.snapshot.contains(oldest.expected)
                }
                if (oldest.expected != null && index != drop) {
                    val updated = Encoded(rows[index].snapshot.activate(oldest.expected))
                    bytes += updated.bytes - rows[index].bytes
                    rows[index] = updated
                } else {
                    drop = rows.indexOfLast { it.snapshot.name == oldest.name && it.snapshot.workspace == oldest.workspace && it.snapshot !== oldest }
                }
            }
            bytes -= rows.removeAt(drop).bytes
        }
        require(rows.isNotEmpty())
        val payload = JSONObject().put("scope", key).put("rows", JSONArray(rows.map { it.json }))
        files.write(key, Versioned.write(1, payload).toByteArray())
    }
}
