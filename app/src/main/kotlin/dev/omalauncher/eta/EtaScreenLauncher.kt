package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Lexer
import dev.omalauncher.widgets.lang.T
import dev.omalauncher.widgets.market.Share
import dev.omalauncher.widgets.market.Shared
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import java.util.UUID

private const val SCREEN_PNG_LIMIT = 12 * 1024 * 1024

private fun screenFile(path: Path, limit: Int): ByteArray {
    require(Files.isDirectory(path.parent.parent, NOFOLLOW_LINKS) && Files.isDirectory(path.parent, NOFOLLOW_LINKS))
    require(Files.isRegularFile(path, NOFOLLOW_LINKS))
    return Files.newByteChannel(path, READ, NOFOLLOW_LINKS).use { channel ->
        val size = channel.size()
        require(size in 1L..limit.toLong())
        val result = ByteBuffer.allocate(size.toInt())
        while (result.hasRemaining()) require(channel.read(result) > 0)
        require(channel.size() == size)
        result.array()
    }
}

internal fun etaSavedScreenPng(directory: File, version: EtaScreenVersion): ByteArray {
    require(EtaOwlFiles.validName(version.name) && version.sha == etaRecoverySha256(version.source.toByteArray()))
    val check = directory.toPath().resolve(".check").resolve("${version.name}.txt")
    val image = directory.toPath().resolve(".preview").resolve("${version.name}.png")
    val request = check.resolveSibling("${version.name}.want")
    val report = screenFile(check, 8192)
    require(Files.notExists(request, NOFOLLOW_LINKS))
    val lines = report.decodeToString(throwOnInvalidSequence = true).lines()
    require(lines.size >= 3 && lines[0] == "sha256 ${version.sha}" && lines[1] == "result ok")
    val preview = lines[2].split(' ')
    require(preview.size == 4 && preview[0] == "preview" && preview[1] == version.sha)
    val bytes = screenFile(image, SCREEN_PNG_LIMIT)
    val png = ByteBuffer.wrap(bytes)
    require(bytes.size >= 33 && png.long == 0x89504e470d0a1a0aUL.toLong() && png.int == 13 && png.int == 0x49484452)
    val width = png.int
    val height = png.int
    require(width in 1..8192 && height in 1..8192 && width.toLong() * height <= 8_500_000 &&
        preview[3] == "${width}x$height")
    require(Files.getLastModifiedTime(image, NOFOLLOW_LINKS) <= Files.getLastModifiedTime(check, NOFOLLOW_LINKS))
    require(report.contentEquals(screenFile(check, 8192)) && Files.notExists(request, NOFOLLOW_LINKS))
    return bytes
}

internal fun etaScreenNeedsLauncher(version: EtaScreenVersion): Boolean {
    val program = Compiler.compile(version.source)
    require(program.isFace && version.sha == etaRecoverySha256(version.source.toByteArray()))
    return try {
        validateEtaVisualProgram(program, version.source)
        false
    } catch (_: IllegalArgumentException) {
        true
    }
}

internal fun etaScreenReviewLink(directory: File, version: EtaScreenVersion): String {
    require(etaScreenNeedsLauncher(version))
    val source = Share.prepare(version.source)
    val tokens = Lexer(source).run()
    require(tokens.first().isId("face"))
    val name = tokens[1]
    val id = UUID.randomUUID().toString().replace("-", "").take(20)
    val label = version.title.filter { it.isLetterOrDigit() || it == ' ' || it == '-' }.etaTextPrefix(48).trim()
    val title = "\"OML $id · $label\" "
    val end = if (name.type == T.Str) name.pos + name.text.length else name.pos
    val copy = source.replaceRange(name.pos, end, title)
    val link = Share.link(copy)
    val shared = Shared(Share.decode(link))
    require(shared.program?.isFace == true && shared.fileName.startsWith("shared-oml-$id") && shared.fileName != version.name)
    val widgets = directory.toPath()
    val review = widgets.resolve(".review")
    require(Files.isDirectory(widgets, NOFOLLOW_LINKS) &&
        (Files.notExists(review, NOFOLLOW_LINKS) || Files.isDirectory(review, NOFOLLOW_LINKS)))
    require(Files.notExists(widgets.resolve(shared.fileName), NOFOLLOW_LINKS) &&
        Files.notExists(review.resolve(shared.fileName), NOFOLLOW_LINKS))
    return link
}
