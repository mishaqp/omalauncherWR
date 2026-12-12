package dev.omalauncher.eta

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import dev.omalauncher.linux.GuestFs
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.URI
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Locale
import org.intellij.markdown.MarkdownElementTypes as Md
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.LinkMap
import org.intellij.markdown.parser.MarkdownParser

internal const val ETA_ARTIFACT_MAX_BYTES = 8 * 1024 * 1024
internal const val ETA_ARTIFACT_TEXT_BYTES = 1024 * 1024
internal const val ETA_ARTIFACT_LINK_LIMIT = 12

internal enum class EtaArtifactFormat(val mime: String, val text: Boolean = false, val image: Boolean = false) {
    Text("text/plain", text = true), Markdown("text/markdown", text = true),
    Csv("text/csv", text = true), Json("application/json", text = true),
    Jpeg("image/jpeg", image = true), Png("image/png", image = true), Webp("image/webp", image = true),
    Pdf("application/pdf"), Zip("application/zip"),
    Word("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    Spreadsheet("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    Slides("application/vnd.openxmlformats-officedocument.presentationml.presentation"),
    ;

    val sizeLimit get() = if (text) ETA_ARTIFACT_TEXT_BYTES else ETA_ARTIFACT_MAX_BYTES

    fun matches(bytes: ByteArray): Boolean {
        if (bytes.size !in 1..sizeLimit) return false
        return when (this) {
            Text, Markdown, Csv, Json -> etaArtifactText(bytes) != null
            Jpeg -> bytes.size >= 4 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() &&
                bytes[bytes.lastIndex - 1] == 0xff.toByte() && bytes.last() == 0xd9.toByte()
            Png -> bytes.hasPrefix(byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10))
            Webp -> bytes.size >= 12 && bytes.hasPrefix("RIFF".encodeToByteArray()) && bytes.decodeToString(8, 12) == "WEBP"
            Pdf -> bytes.hasPrefix("%PDF-".encodeToByteArray())
            Zip, Word, Spreadsheet, Slides -> bytes.hasPrefix(byteArrayOf(80, 75, 3, 4)) ||
                bytes.hasPrefix(byteArrayOf(80, 75, 5, 6))
        }
    }

    companion object {
        fun of(name: String): EtaArtifactFormat? = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "txt", "text", "log", "tsv", "yaml", "yml", "toml", "xml", "diff", "patch", "owl",
            "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "css", "c", "h", "cpp", "rs", "go", "sql", "sh", "svg", "html" -> Text
            "md", "markdown" -> Markdown
            "csv" -> Csv
            "json", "geojson", "jsonl", "ndjson" -> Json
            "jpg", "jpeg" -> Jpeg
            "png" -> Png
            "webp" -> Webp
            "pdf" -> Pdf
            "zip" -> Zip
            "docx" -> Word
            "xlsx" -> Spreadsheet
            "pptx" -> Slides
            else -> null
        }
    }
}

internal fun etaArtifactText(bytes: ByteArray): String? {
    if (bytes.size !in 1..ETA_ARTIFACT_TEXT_BYTES) return null
    val value = runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF") }.getOrNull()
    return value?.takeUnless { text -> text.isBlank() || text.any { it.isISOControl() && it !in "\t\r\n" } }
}

private fun ByteArray.hasPrefix(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

internal fun etaArtifactLinkedPaths(answer: String): List<String> {
    val source = answer.etaTextPrefix(64 * 1024).lineSequence().take(768).joinToString("\n")
    if ('(' !in source && '<' !in source && "]:" !in source) return emptyList()
    return try {
        val root = MarkdownParser(GFMFlavourDescriptor(), assertionsEnabled = false, cancellationToken = CancellationToken {})
            .buildMarkdownTreeFromString(source as CharSequence)
        val links = if ("]:" in source) LinkMap.buildLinkMap(root, source) else null
        val paths = LinkedHashSet<String>()
        val pending = ArrayDeque<ASTNode>().apply { add(root) }
        repeat(12_000) {
            val node = pending.removeLastOrNull() ?: return paths.toList()
            fun ASTNode.raw() = source.substring(startOffset, endOffset)
            when (node.type) {
                Md.CODE_FENCE, Md.CODE_BLOCK, Md.CODE_SPAN, Md.HTML_BLOCK -> Unit
                Md.INLINE_LINK, Md.FULL_REFERENCE_LINK, Md.SHORT_REFERENCE_LINK, Md.AUTOLINK -> {
                    val target = if (node.type == Md.AUTOLINK) node.raw() else {
                        node.children.firstOrNull { it.type == Md.LINK_DESTINATION }?.raw()
                            ?: node.children.firstOrNull { it.type == Md.LINK_LABEL }?.raw()
                                ?.let { links?.getLinkInfo(it)?.destination?.toString() }
                    }
                    target?.let(::etaArtifactLinkPath)?.let(paths::add)
                    if (paths.size >= ETA_ARTIFACT_LINK_LIMIT) return paths.toList()
                }
                else -> node.children.asReversed().forEach(pending::addLast)
            }
        }
        paths.toList()
    } catch (_: RuntimeException) {
        emptyList()
    } catch (_: StackOverflowError) {
        emptyList()
    }
}

private val escapedSeparator = Regex("%2f|%5c", RegexOption.IGNORE_CASE)

private fun etaArtifactLinkPath(raw: String): String? {
    if (raw.length > EtaWorkspace.MAX_BYTES || raw.any(Char::isISOControl) || escapedSeparator.containsMatchIn(raw)) return null
    val uri = runCatching { URI(raw.removeSurrounding("<", ">").replace(" ", "%20")) }.getOrNull() ?: return null
    if (uri.rawAuthority != null || uri.rawQuery != null || uri.rawFragment != null || uri.isOpaque) return null
    val path = uri.path ?: return null
    return when (uri.scheme?.lowercase(Locale.ROOT)) {
        null -> path
        "file", "sandbox" -> path.takeIf { it.startsWith('/') }
        else -> null
    }?.takeUnless { '\uFFFD' in it }
}

private val systemRoots = setOf("apex", "boot", "data", "dev", "etc", "proc", "run", "sys", "system", "usr", "var", "vendor")
private val secretParts = Regex("(?:^|[-_. ])(?:auth|credentials?|secrets?|passwords?|tokens?|service[-_ ]?account|(?:private|api)[-_ ]?keys?|authorized[-_ ]?keys|id[-_ ]?(?:rsa|ed25519)|passwd|shadow)(?:$|[-_. ])", RegexOption.IGNORE_CASE)

internal fun etaArtifactWorkspacePath(workspace: String, candidate: String): String? {
    if (!EtaWorkspace.valid(workspace) || candidate.isBlank() || candidate != candidate.trim()) return null
    val root = workspace.trimEnd('/')
    if (root.isEmpty() || root.substringAfter('/').substringBefore('/') in systemRoots) return null
    val path = when {
        candidate.startsWith('/') -> candidate
        candidate.startsWith("~/") -> EtaWorkspace.HOME + candidate.drop(1)
        else -> "$root/${candidate.removePrefix("./")}"
    }
    if (!EtaWorkspace.valid(path) || !path.startsWith("$root/") || '\\' in path || ':' in path) return null
    val trusted = listOf(EtaWorkspace.WIDGETS, EtaWorkspace.STYLE).firstOrNull { root == it || root.startsWith("$it/") }
    val visible = if (trusted == null) path.removePrefix("/") else path.removePrefix("$trusted/")
    if (visible.split('/').any { part ->
        part.isBlank() || part != part.trim() || part.startsWith('.') || secretParts.containsMatchIn(part) ||
            part.any { Character.getType(it) == Character.FORMAT.toInt() }
    }) return null
    return path.takeIf { EtaArtifactFormat.of(it.substringAfterLast('/')) != null }
}

internal fun etaArtifactWorkspaceFile(guest: GuestFs, workspace: String, candidate: String): File? {
    val path = etaArtifactWorkspacePath(workspace, candidate) ?: return null
    val root = workspace.trimEnd('/')
    return runCatching {
        if (guest.resolve(root) != root || guest.resolve(path) != path) return null
        val scope = guest.host(root).canonicalFile
        val file = File(scope, path.removePrefix("$root/"))
        file.takeIf { scope.isDirectory && guest.host(path).canonicalFile == file && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) }
    }.getOrNull()
}

// Android's public OsConstants does not expose Linux O_PATH.
private const val O_PATH = 0x200000

internal fun readEtaArtifactWorkspaceFile(file: File, maxBytes: Int): ByteArray? = runCatching {
    fun directory(path: String): ParcelFileDescriptor {
        val fd = Os.open(path, O_PATH or OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC, 0)
        return try {
            if (!OsConstants.S_ISDIR(Os.fstat(fd).st_mode)) throw IOException("Not an artifact directory")
            ParcelFileDescriptor.dup(fd)
        } finally {
            Os.close(fd)
        }
    }
    var parent = directory("/")
    try {
        for (part in file.toPath().parent) {
            val next = directory("/proc/self/fd/${parent.fd}/$part")
            val old = parent
            parent = next
            old.close()
        }
        val fd = Os.open("/proc/self/fd/${parent.fd}/${file.name}",
            OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0)
        try {
            val before = Os.fstat(fd)
            if (!OsConstants.S_ISREG(before.st_mode) || before.st_nlink != 1L || before.st_size !in 1L..maxBytes.toLong()) return null
            FileInputStream(fd).use { input ->
                val output = ByteArrayOutputStream(before.st_size.toInt())
                copyEtaAttachment(input, output, maxBytes, before.st_size) {}
                val after = Os.fstat(fd)
                if (before.st_mtim != after.st_mtim || before.st_ctim != after.st_ctim || before.st_size != after.st_size) return null
                output.toByteArray()
            }
        } finally {
            if (fd.valid()) Os.close(fd)
        }
    } finally {
        parent.close()
    }
}.getOrNull()

internal fun etaFileBlocks(text: String): List<String> {
    if (text.isEmpty() || text.length > ETA_ARTIFACT_TEXT_BYTES) return emptyList()
    return buildList {
        var offset = 0
        while (offset < text.length) {
            val limit = minOf(text.length, offset + 2048)
            var cursor = offset
            var lines = 0
            var boundary = offset
            while (cursor < limit && lines < 40) {
                if (text[cursor++] == '\n') {
                    lines++
                    boundary = cursor
                }
            }
            if (cursor < text.length && boundary > offset) cursor = boundary
            if (cursor < text.length && (text[cursor - 1].isHighSurrogate() ||
                    text[cursor - 1] == '\r' && text[cursor] == '\n')) cursor--
            add(text.substring(offset, cursor))
            offset = cursor
        }
    }
}
