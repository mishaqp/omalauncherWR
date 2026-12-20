package dev.omalauncher.eta

import dev.omalauncher.linux.GuestFs
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.lang.hex
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SecureDirectoryStream
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_RECOVERY_STEP_LIMIT = 32
internal const val ETA_RECOVERY_FILE_LIMIT = 6
private const val ETA_RECOVERY_JOURNAL_VERSION = 1
private const val ETA_RECOVERY_JOURNAL_BYTES = 512 * 1024
private const val ETA_RECOVERY_DIGEST_BYTES = 1024 * 1024L
internal const val ETA_RECOVERY_PROBE_LIMIT = 16
private val etaRecoveryStepId = Regex("[a-zA-Z0-9_:.-]{1,128}")
private val etaRecoveryToolName = Regex("[a-zA-Z][a-zA-Z0-9_.-]{0,95}")
private val etaRecoveryDigest = Regex("[0-9a-f]{64}")

internal data class EtaRecoveryStep(
    val id: String,
    val name: String,
    val status: EtaToolStatus,
    val files: List<EtaRecoveryFile> = emptyList(),
    val incomplete: Boolean = false,
    val unresolvedEarlier: Boolean = false,
    val inputs: List<EtaRecoveryFile> = emptyList(),
)

internal data class EtaRecoveryFile(val path: String, val expectedSha256: String? = null)
internal enum class EtaRecoveryFileState { Matches, Different, Missing, Present, Unverified }
internal data class EtaRecoveryFileCheck(val file: EtaRecoveryFile, val state: EtaRecoveryFileState)
internal data class EtaRecoveryCheck(val step: EtaRecoveryStep, val files: List<EtaRecoveryFileCheck>)

internal class EtaRecoveryJournal(private val files: EtaPrivateFiles) {
    fun load(conversationId: String): List<EtaRecoveryStep> = files.locked {
        val scope = etaRecoveryJournalScope(conversationId)
        val bytes = files.read(etaRecoveryJournalName(conversationId), ETA_RECOVERY_JOURNAL_BYTES) ?: return@locked emptyList()
        decodeEtaRecoverySteps(scope, bytes.decodeToString(throwOnInvalidSequence = true))
    }

    fun save(conversationId: String, steps: List<EtaRecoveryStep>) = files.locked {
        val scope = etaRecoveryJournalScope(conversationId)
        val name = etaRecoveryJournalName(conversationId)
        val bounded = boundEtaRecoverySteps(steps)
        if (bounded.isEmpty()) files.delete(name) else files.write(name, encodeEtaRecoverySteps(scope, bounded).toByteArray())
    }
}

internal fun etaRecoveryJournalName(conversationId: String) = "recovery-${etaRecoveryJournalScope(conversationId)}.json"

private fun etaRecoveryJournalScope(conversationId: String): String {
    require(conversationId.length in 1..256 && conversationId.none(Char::isISOControl))
    return etaRecoverySha256(conversationId.toByteArray())
}

internal fun boundEtaRecoverySteps(steps: List<EtaRecoveryStep>): List<EtaRecoveryStep> {
    val tail = steps.takeLast(ETA_RECOVERY_STEP_LIMIT).asReversed().distinctBy(EtaRecoveryStep::id).asReversed()
    val bounded = tail.mapNotNull { step ->
        if (!etaRecoveryStepId.matches(step.id) || !etaRecoveryToolName.matches(step.name)) return@mapNotNull null
        val files = step.files.take(ETA_RECOVERY_FILE_LIMIT).mapNotNull evidence@{ file ->
            val path = file.path.takeIf { it != "/" && it == etaRecoveryAbsolutePath(it) } ?: return@evidence null
            EtaRecoveryFile(path, file.expectedSha256?.takeIf(etaRecoveryDigest::matches))
        }.distinctBy(EtaRecoveryFile::path)
        val reads = if (step.name != "arch_read_file" && step.name != "arch_read_files") emptyList() else {
            step.inputs.take(ETA_RECOVERY_FILE_LIMIT).filter { file ->
                etaReviewablePath(file.path) && file.expectedSha256?.matches(etaRecoveryDigest) == true
            }.distinctBy(EtaRecoveryFile::path)
        }
        step.copy(files = files, inputs = reads, incomplete = step.incomplete || files.size != step.files.size || reads.size != step.inputs.size)
    }
    if (bounded.isEmpty() || steps.size <= ETA_RECOVERY_STEP_LIMIT && bounded.size == tail.size) return bounded
    val unresolved = bounded.first().unresolvedEarlier || bounded.size != tail.size ||
        steps.dropLast(ETA_RECOVERY_STEP_LIMIT).any { it.blocksLocalReplay() }
    return listOf(bounded.first().copy(incomplete = true, unresolvedEarlier = unresolved)) + bounded.drop(1)
}

private fun encodeEtaRecoverySteps(scope: String, steps: List<EtaRecoveryStep>): String {
    val rows = JSONArray(steps.map { step ->
        JSONObject().put("id", step.id).put("name", step.name).put("status", step.status.name).put("incomplete", step.incomplete)
            .put("unresolvedEarlier", step.unresolvedEarlier)
            .apply {
                if (step.inputs.isNotEmpty()) put("inputs", JSONArray(step.inputs.map { file ->
                    JSONObject().put("path", file.path).put("expected_sha256", file.expectedSha256)
                }))
            }
            .put("files", JSONArray(step.files.map { file ->
                JSONObject().put("path", file.path).put("expected_sha256", file.expectedSha256)
            }))
    })
    return Versioned.write(ETA_RECOVERY_JOURNAL_VERSION, JSONObject().put("scope", scope).put("steps", rows))
}

private fun decodeEtaRecoverySteps(scope: String, text: String): List<EtaRecoveryStep> {
    val data = runCatching { Versioned.read(text, ETA_RECOVERY_JOURNAL_VERSION) }.getOrNull() as? JSONObject
        ?: throw IOException("Invalid recovery evidence document")
    if (data.opt("scope") != scope) throw IOException("Recovery evidence scope does not match")
    val rows = data.optJSONArray("steps") ?: throw IOException("Invalid recovery evidence steps")
    return boundEtaRecoverySteps((maxOf(0, rows.length() - ETA_RECOVERY_STEP_LIMIT) until rows.length()).mapNotNull { i ->
        val row = rows.optJSONObject(i) ?: return@mapNotNull null
        val id = row.opt("id") as? String ?: return@mapNotNull null
        val name = row.opt("name") as? String ?: return@mapNotNull null
        val status = EtaToolStatus.entries.firstOrNull { it.name == row.opt("status") } ?: return@mapNotNull null
        val files = row.optJSONArray("files")
        val evidence = (0 until minOf(files?.length() ?: 0, ETA_RECOVERY_FILE_LIMIT)).mapNotNull file@{ index ->
            val entry = files?.optJSONObject(index) ?: return@file null
            val path = entry.opt("path") as? String ?: return@file null
            EtaRecoveryFile(path, entry.opt("expected_sha256") as? String)
        }
        val inputs = row.optJSONArray("inputs")
        val reads = (0 until minOf(inputs?.length() ?: 0, ETA_RECOVERY_FILE_LIMIT)).mapNotNull input@{ index ->
            val entry = inputs?.optJSONObject(index) ?: return@input null
            val path = entry.opt("path") as? String ?: return@input null
            EtaRecoveryFile(path, entry.opt("expected_sha256") as? String)
        }
        val size = files?.length() ?: 0
        val legacyLimit = size == ETA_RECOVERY_FILE_LIMIT || rows.length() >= ETA_RECOVERY_STEP_LIMIT && i == 0
        EtaRecoveryStep(id, name, status, evidence,
            incomplete = row.optBoolean("incomplete", legacyLimit) || size != evidence.size || rows.length() > ETA_RECOVERY_STEP_LIMIT,
            unresolvedEarlier = row.optBoolean("unresolvedEarlier", legacyLimit) || rows.length() > ETA_RECOVERY_STEP_LIMIT,
            inputs = reads)
    })
}

internal fun etaRecoveryPathCandidate(path: String): String? = path.takeIf {
    it.isNotBlank() && EtaWorkspace.valid(if (it.startsWith('/')) it else "/$it") && '\\' !in it &&
        it.codePoints().noneMatch { point -> Character.getType(point) in etaRecoveryInvisibleTypes } &&
        it.split('/').none { part -> part == ".." }
}

private val etaRecoveryInvisibleTypes = setOf(Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt())

private fun etaRecoveryAbsolutePath(path: String): String? = etaRecoveryPathCandidate(path)?.takeIf { it.startsWith('/') }
    ?.split('/')?.filter { it.isNotEmpty() && it != "." }?.joinToString("/", prefix = "/")

internal fun etaRecoveryGuestPath(path: String, workspace: String): String? {
    val root = etaRecoveryAbsolutePath(workspace)?.takeIf { it != "/" } ?: return null
    if (etaRecoveryPathCandidate(path) == null || path.substringAfterLast('/') in setOf("", ".")) return null
    return etaRecoveryAbsolutePath(if (path.startsWith('/')) path else "$root/$path")?.takeIf { it.startsWith("$root/") }
}

internal fun etaRecoverySha256(bytes: ByteArray): String = sha256Hex(bytes)

internal class EtaRecoveryStorage(
    private val resolve: (String) -> File?,
    private val mappedHost: ((String) -> File)? = null,
) {
    constructor(guest: GuestFs, mappedHost: (String) -> File) :
        this({ path -> guest.host(path).takeIf { it == mappedHost(path) } }, mappedHost)

    fun host(path: String): Path? = resolve(path)?.toPath()?.toAbsolutePath()?.normalize()

    fun anchor(workspace: String, path: String): String {
        val mapped = mappedHost ?: return workspace
        var dir = path.substringBeforeLast('/')
        while (dir.length > workspace.length) {
            val parent = dir.substringBeforeLast('/')
            if (mapped(dir) != File(mapped(parent), dir.substringAfterLast('/'))) return dir
            dir = parent
        }
        return workspace
    }
}

internal fun etaReadRecoveryDigest(path: String, workspace: String, storage: EtaRecoveryStorage): String? =
    (probeEtaRecoveryFile(path, workspace, storage, hash = true) as? EtaRecoveryProbe.Digest)?.value

internal fun etaVerifyRecovery(
    steps: List<EtaRecoveryStep>, workspace: String?, storage: EtaRecoveryStorage,
): List<EtaRecoveryCheck> {
    val probes = mutableMapOf<String, EtaRecoveryProbe>()
    val bounded = boundEtaRecoverySteps(steps)
    val paths = bounded.asReversed().flatMap { row -> row.files }
    val latest = paths.distinctBy(EtaRecoveryFile::path)
    val serviceable = (latest.filter { it.expectedSha256 != null } + latest)
        .distinctBy(EtaRecoveryFile::path).take(ETA_RECOVERY_PROBE_LIMIT).map(EtaRecoveryFile::path).toSet()
    val hashPaths = paths.filter { it.expectedSha256 != null }.map(EtaRecoveryFile::path).toSet()
    return bounded.map { step ->
        EtaRecoveryCheck(step, step.files.map { file ->
            val probe = if (workspace == null || file.path !in serviceable) EtaRecoveryProbe.Unverified else {
                probes.getOrPut(file.path) { probeEtaRecoveryFile(file.path, workspace, storage, hash = file.path in hashPaths) }
            }
            val state = when (probe) {
                EtaRecoveryProbe.Missing -> EtaRecoveryFileState.Missing
                EtaRecoveryProbe.Present -> if (file.expectedSha256 == null) EtaRecoveryFileState.Present else EtaRecoveryFileState.Unverified
                EtaRecoveryProbe.Unverified -> EtaRecoveryFileState.Unverified
                is EtaRecoveryProbe.Digest -> when (file.expectedSha256) {
                    null -> EtaRecoveryFileState.Present
                    probe.value -> EtaRecoveryFileState.Matches
                    else -> EtaRecoveryFileState.Different
                }
            }
            EtaRecoveryFileCheck(file, state)
        })
    }
}

private sealed interface EtaRecoveryProbe {
    data class Digest(val value: String) : EtaRecoveryProbe
    data object Missing : EtaRecoveryProbe
    data object Present : EtaRecoveryProbe
    data object Unverified : EtaRecoveryProbe
}

private fun probeEtaRecoveryFile(
    path: String, workspace: String, storage: EtaRecoveryStorage, hash: Boolean,
): EtaRecoveryProbe = runCatching {
    val project = etaRecoveryAbsolutePath(workspace) ?: return EtaRecoveryProbe.Unverified
    if (path != etaRecoveryGuestPath(path, project)) return EtaRecoveryProbe.Unverified
    val root = storage.anchor(project, path)
    val hostRoot = storage.host(root) ?: return EtaRecoveryProbe.Unverified
    val expected = hostRoot.resolve(path.removePrefix("$root/"))
    val host = storage.host(path) ?: return EtaRecoveryProbe.Unverified
    if (host != expected || !host.startsWith(hostRoot) || !Files.isDirectory(hostRoot, NOFOLLOW_LINKS)) {
        return EtaRecoveryProbe.Unverified
    }
    val actualRoot = hostRoot.toRealPath()
    val before = Files.readAttributes(hostRoot, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    Files.newDirectoryStream(actualRoot).use { directory ->
        if (directory !is SecureDirectoryStream<Path>) return EtaRecoveryProbe.Unverified
        val current = directory.getFileAttributeView(BasicFileAttributeView::class.java).readAttributes()
        if (!before.isDirectory || before.fileKey() == null || before.fileKey() != current.fileKey()) return EtaRecoveryProbe.Unverified
        try {
            probeEtaRecoveryFile(directory, hostRoot.relativize(host), hash)
        } catch (_: NoSuchFileException) {
            EtaRecoveryProbe.Missing
        }
    }
}.getOrDefault(EtaRecoveryProbe.Unverified)

private fun probeEtaRecoveryFile(directory: SecureDirectoryStream<Path>, path: Path, hash: Boolean): EtaRecoveryProbe {
    val first = path.getName(0)
    val view = directory.getFileAttributeView(first, BasicFileAttributeView::class.java, NOFOLLOW_LINKS)
    val before = view.readAttributes()
    if (path.nameCount > 1) {
        if (!before.isDirectory) return EtaRecoveryProbe.Unverified
        return directory.newDirectoryStream(first, NOFOLLOW_LINKS).use { child ->
            probeEtaRecoveryFile(child, path.subpath(1, path.nameCount), hash)
        }
    }
    if (!before.isRegularFile) return EtaRecoveryProbe.Unverified
    if (!hash || before.size() > ETA_RECOVERY_DIGEST_BYTES) return EtaRecoveryProbe.Present
    val digest = MessageDigest.getInstance("SHA-256")
    directory.newByteChannel(first, setOf(READ, NOFOLLOW_LINKS)).use { channel ->
        if (channel.size() != before.size() || !before.sameRecoveryFile(view.readAttributes())) return EtaRecoveryProbe.Unverified
        val buffer = ByteBuffer.allocate(8192)
        var remaining = before.size()
        while (remaining > 0) {
            buffer.clear()
            buffer.limit(minOf(buffer.capacity().toLong(), remaining).toInt())
            val read = channel.read(buffer)
            if (read <= 0) return EtaRecoveryProbe.Unverified
            remaining -= read
            buffer.flip()
            digest.update(buffer)
        }
        if (channel.size() != before.size() || !before.sameRecoveryFile(view.readAttributes())) return EtaRecoveryProbe.Unverified
    }
    return EtaRecoveryProbe.Digest(digest.digest().hex())
}

private fun BasicFileAttributes.sameRecoveryFile(other: BasicFileAttributes): Boolean =
    other.isRegularFile && fileKey() != null && fileKey() == other.fileKey() && size() == other.size() &&
        lastModifiedTime() == other.lastModifiedTime()
