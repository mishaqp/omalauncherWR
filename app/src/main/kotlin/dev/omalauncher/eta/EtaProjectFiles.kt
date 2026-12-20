package dev.omalauncher.eta

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SecureDirectoryStream
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

private val privateProjectNames = setOf("id_rsa", "id_ed25519", "id_ecdsa", "id_dsa", "credentials", "credentials.json",
    "auth.json", "shadow", "environ", "secrets", "secrets.json", "google-services.json", "local.properties", "gradle.properties", "keystore.properties")
private val privateProjectExtensions = setOf("pem", "pfx", "p12", "key", "keystore", "jks", "kdbx", "env", "asc", "gpg")

internal fun etaReviewablePath(path: String): Boolean {
    if (etaRecoveryGuestPath(path, EtaWorkspace.HOME) != path) return false
    val parts = path.removePrefix(EtaWorkspace.HOME + "/").lowercase().split('/')
    return parts.size <= 32 && parts.none { it.startsWith('.') || it in privateProjectNames } &&
        parts.last().substringAfterLast('.', "") !in privateProjectExtensions
}

internal class EtaProjectFiles(
    val workspace: String, private val storage: EtaRecoveryStorage,
    private val flush: (FileChannel) -> Unit = { it.force(true) },
) {
    class Revision(val text: String?, val mode: Set<PosixFilePermission>? = null, val key: Any? = null)

    fun accepts(path: String) = etaReviewablePath(path) && etaRecoveryGuestPath(path, workspace) == path

    fun read(path: String): Revision? = atFile(path, ::observe)

    fun replace(path: String, expected: String?, source: String?): Boolean = atFile(path) { directory, file ->
        val current = observe(directory, file) ?: return@atFile false
        if (current.text != expected || source == expected) return@atFile false
        if (source == null) {
            directory.deleteFile(file)
            return@atFile true
        }
        val destination = if (expected == null) file else file.resolveSibling(".eta-restore-${UUID.randomUUID()}")
        val view = directory.getFileAttributeView(destination, PosixFileAttributeView::class.java, NOFOLLOW_LINKS)
            ?: return@atFile false
        val privateMode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
        val bytes = ByteBuffer.wrap(source.toByteArray())
        var created: Any? = null
        var published = false
        try {
            directory.newByteChannel(destination, setOf(CREATE_NEW, WRITE, NOFOLLOW_LINKS), privateMode).use { channel ->
                created = view.readAttributes().fileKey() ?: throw IOException("Unknown project file identity")
                while (bytes.hasRemaining()) if (channel.write(bytes) <= 0) throw IOException("Incomplete project write")
                if (channel is FileChannel) flush(channel)
            }
            val written = observe(directory, destination)
            if (written?.text != source || written.key != created) return@atFile false
            if (expected != null) {
                val actual = observe(directory, file)
                if (actual?.text != expected || actual.key != current.key || actual.mode != current.mode) return@atFile false
                view.setPermissions(current.mode ?: return@atFile false)
                directory.move(destination, directory, file)
            }
            published = true
            true
        } finally {
            if (!published && created != null) discardPartial(directory, destination, created, bytes)
        }
    } == true

    private fun discardPartial(directory: SecureDirectoryStream<Path>, path: Path, key: Any?, expected: ByteBuffer) {
        val view = directory.getFileAttributeView(path, BasicFileAttributeView::class.java, NOFOLLOW_LINKS) ?: return
        val before = view.readAttributes()
        if (!before.isRegularFile || before.fileKey() != key || before.size() != expected.position().toLong()) return
        val observed = ByteBuffer.allocate(expected.position())
        directory.newByteChannel(path, setOf(READ, NOFOLLOW_LINKS)).use { channel ->
            while (observed.hasRemaining()) if (channel.read(observed) <= 0) return
        }
        val after = view.readAttributes()
        if (after.fileKey() == key && before.size() == after.size() && before.lastModifiedTime() == after.lastModifiedTime() &&
            observed.flip() == expected.flip()) directory.deleteFile(path)
    }

    private fun observe(directory: SecureDirectoryStream<Path>, file: Path): Revision? {
        val view = directory.getFileAttributeView(file, PosixFileAttributeView::class.java, NOFOLLOW_LINKS) ?: return null
        val before = try {
            view.readAttributes()
        } catch (_: NoSuchFileException) {
            return Revision(null)
        }
        if (!before.isRegularFile || before.fileKey() == null || before.size() !in 0L..48L * 1024) return null
        val bytes = ByteBuffer.allocate(before.size().toInt())
        directory.newByteChannel(file, setOf(READ, NOFOLLOW_LINKS)).use { channel ->
            while (bytes.hasRemaining()) if (channel.read(bytes) <= 0) return null
            if (channel.size() != before.size()) return null
        }
        val after = view.readAttributes()
        if (after.fileKey() != before.fileKey() || after.size() != before.size() ||
            after.lastModifiedTime() != before.lastModifiedTime() || after.permissions() != before.permissions()) return null
        if (0.toByte() in bytes.array()) return null
        return Revision(bytes.array().decodeToString(throwOnInvalidSequence = true), after.permissions(), after.fileKey())
    }

    private fun <T> atFile(path: String, action: (SecureDirectoryStream<Path>, Path) -> T?): T? {
        if (!accepts(path)) return null
        return try {
            val root = storage.host(EtaWorkspace.HOME) ?: return null
            val relative = root.fileSystem.getPath(path.removePrefix(EtaWorkspace.HOME + "/"))
            if (root.resolve(relative) != storage.host(path) || !Files.isDirectory(root, NOFOLLOW_LINKS)) return null
            val key = Files.getFileAttributeView(root, BasicFileAttributeView::class.java, NOFOLLOW_LINKS)
                .readAttributes().fileKey() ?: return null
            fun descend(dir: SecureDirectoryStream<Path>, index: Int): T? {
                val name = relative.getName(index)
                if (index + 1 == relative.nameCount) return action(dir, name)
                return dir.newDirectoryStream(name, NOFOLLOW_LINKS).use { descend(it, index + 1) }
            }
            Files.newDirectoryStream(root).use { dir ->
                if (dir !is SecureDirectoryStream<Path>) return null
                if (dir.getFileAttributeView(BasicFileAttributeView::class.java).readAttributes().fileKey() != key) return null
                descend(dir, 0)
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        }
    }
}
