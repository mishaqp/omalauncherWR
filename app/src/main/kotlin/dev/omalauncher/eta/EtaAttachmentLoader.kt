package dev.omalauncher.eta

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

internal enum class EtaAttachmentFailure { Unsupported, TooLarge, Unreadable }

internal class EtaAttachmentLoadException(val reason: EtaAttachmentFailure) : IOException(reason.name)

private const val IMAGE_LIMIT = 16 * 1024 * 1024
private const val TEXT_LIMIT = 64 * 1024
private const val JPEG_LIMIT = 350 * 1024
private const val MAX_NAME = 96
private const val MAX_SIDE = 1400
private val textExtensions = "txt text md markdown log csv tsv json jsonl ndjson yaml yml toml xml html htm css scss js jsx mjs cjs ts tsx kt kts java swift c h cc cpp hpp cs rs go py rb php sh bash zsh fish sql diff patch owl ini conf cfg properties gradle cmake dart lua pl r srt vtt rst tex proto graphql vue".split(' ').toSet()
private val textBasenames = setOf("readme", "license", "copying", "makefile", "dockerfile", "cmakelists.txt", "changelog")
private val blockedExtensions = "zip apk apks aab jar aar war tar tgz gz bz2 xz zst rar 7z pdf doc docx xls xlsx ppt pptx odt ods exe dll so dex class pyc pyo bin db sqlite ttf otf png jpg jpeg jpe webp gif svg heic heif avif bmp ico tiff tif mp3 mp4 mov mkv avi".split(' ').toSet()
private val validMime = Regex("[a-z0-9][a-z0-9!#$&^_.+-]*/[a-z0-9][a-z0-9!#$&^_.+-]*")
private val textTypes = setOf("application/json", "application/x-ndjson", "application/xml", "application/yaml",
    "application/x-yaml", "application/toml", "application/javascript", "application/ecmascript",
    "application/sql", "application/x-sh", "application/x-shellscript")
private enum class Raster(val mime: String, val extensions: Set<String>) {
    Jpeg("image/jpeg", setOf("jpg", "jpeg", "jpe")),
    Png("image/png", setOf("png")),
    Webp("image/webp", setOf("webp")),
}

private fun fail(reason: EtaAttachmentFailure): Nothing = throw EtaAttachmentLoadException(reason)

private fun basename(name: String?): String {
    if (name == null || name.length > 4096) return ""
    val leaf = name.substringAfterLast('/').substringAfterLast('\\')
    return buildString {
        var offset = 0
        while (offset < leaf.length) {
            val point = leaf.codePointAt(offset)
            val type = Character.getType(point)
            if (!Character.isISOControl(point) && type != Character.FORMAT.toInt() && type != Character.SURROGATE.toInt()) appendCodePoint(point)
            offset += Character.charCount(point)
        }
    }.trim().trimEnd('.')
}

internal fun etaAttachmentName(name: String?, image: Boolean): String {
    val clean = basename(name)
    val rawExtension = clean.substringAfterLast('.', "")
    val preserve = rawExtension.isNotEmpty() && rawExtension.length <= 12 && rawExtension.all { it.isLetterOrDigit() }
    val suffix = when {
        image -> ".jpg"
        preserve -> ".$rawExtension"
        clean.isEmpty() -> ".txt"
        else -> ""
    }
    val stem = (if (preserve) clean.substringBeforeLast('.') else clean).trim('.').trim().ifBlank { "attachment" }
    return stem.etaTextPrefix(MAX_NAME - suffix.length) + suffix
}

internal fun etaRasterAttachment(mime: String?, name: String?, header: ByteArray): Boolean {
    val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
    if (type.isNotEmpty() && !validMime.matches(type)) fail(EtaAttachmentFailure.Unsupported)
    val generic = type.isEmpty() || type == "application/octet-stream"
    val clean = basename(name).lowercase(Locale.ROOT)
    val extension = clean.substringAfterLast('.', "")
    val raster = when {
        header.size >= 3 && header[0] == 0xff.toByte() && header[1] == 0xd8.toByte() && header[2] == 0xff.toByte() -> Raster.Jpeg
        header.size >= 8 && header.copyOf(8).contentEquals(byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)) -> Raster.Png
        header.size >= 12 && header.decodeToString(0, 4) == "RIFF" && header.decodeToString(8, 12) == "WEBP" -> Raster.Webp
        else -> null
    }
    if (raster != null) {
        if ((!generic && type != raster.mime) || (extension.isNotEmpty() && extension !in raster.extensions)) fail(EtaAttachmentFailure.Unsupported)
        return true
    }
    val first = header.toString(Charsets.ISO_8859_1)
    if (extension in blockedExtensions || first.startsWith("%PDF-") || first.startsWith("PK\u0003\u0004") ||
        first.startsWith("GIF87a") || first.startsWith("GIF89a") || first.startsWith("RIFF") || first.startsWith("Rar!")) {
        fail(EtaAttachmentFailure.Unsupported)
    }
    val text = if (generic) extension in textExtensions || clean in textBasenames
        else type.startsWith("text/") || type in textTypes ||
            (type.startsWith("application/") && (type.endsWith("+json") || type.endsWith("+xml")))
    if (!text) fail(EtaAttachmentFailure.Unsupported)
    return false
}

internal fun etaAttachmentText(bytes: ByteArray): String {
    if (bytes.size > TEXT_LIMIT) fail(EtaAttachmentFailure.TooLarge)
    val value = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    } catch (_: CharacterCodingException) {
        fail(EtaAttachmentFailure.Unsupported)
    }
    if (value.codePoints().noneMatch { !Character.isWhitespace(it) && !Character.isSpaceChar(it) && Character.getType(it) != Character.FORMAT.toInt() } ||
        value.any { it.isISOControl() && it !in "\t\r\n" }) fail(EtaAttachmentFailure.Unsupported)
    return value
}

internal fun copyEtaAttachment(input: InputStream, output: OutputStream, limit: Int, expected: Long = -1L, check: () -> Unit): Int {
    if (expected > limit) fail(EtaAttachmentFailure.TooLarge)
    val buffer = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        check()
        val read = input.read(buffer, 0, minOf(buffer.size, limit - total + 1))
        if (read < 0) {
            if (expected >= 0L && expected != total.toLong()) fail(EtaAttachmentFailure.Unreadable)
            return total
        }
        if (read == 0) fail(EtaAttachmentFailure.Unreadable)
        if (read > limit - total) fail(EtaAttachmentFailure.TooLarge)
        output.write(buffer, 0, read)
        total += read
    }
}

internal fun etaAttachmentDimensions(width: Int, height: Int): Pair<Int, Int> {
    if (width <= 0 || height <= 0) fail(EtaAttachmentFailure.Unsupported)
    if (width.toLong() * height > 48_000_000 || maxOf(width, height) > 32768) fail(EtaAttachmentFailure.TooLarge)
    val ratio = minOf(1.0, MAX_SIDE.toDouble() / maxOf(width, height))
    return maxOf(1, (width * ratio).roundToInt()) to maxOf(1, (height * ratio).roundToInt())
}

internal suspend fun loadEtaAttachment(context: Context, uri: Uri): EtaAttachment = withContext(Dispatchers.IO) {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank()) fail(EtaAttachmentFailure.Unsupported)
    suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        val active = AtomicReference<InputStream?>()
        continuation.invokeOnCancellation {
            Dispatchers.IO.dispatch(EmptyCoroutineContext) {
                runCatching { active.getAndSet(null)?.close() }
                runCatching { signal.cancel() }
            }
        }
        val check = { if (!continuation.isActive) throw CancellationException("Attachment import cancelled") }
        try {
            check()
            val resolver = context.contentResolver
            val name = try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null, signal)?.use { cursor ->
                    val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
                }
            } catch (_: UnsupportedOperationException) {
                null
            }
            check()
            val type = resolver.getType(uri)
            val attachment = resolver.openAssetFileDescriptor(uri, "r", signal)?.use { descriptor ->
                if (descriptor.length > IMAGE_LIMIT) fail(EtaAttachmentFailure.TooLarge)
                descriptor.createInputStream().buffered().use { input ->
                    active.set(input)
                    decodeEtaAttachment(context, input, name, type, descriptor.length, check)
                }
            } ?: fail(EtaAttachmentFailure.Unreadable)
            check()
            continuation.resume(attachment)
        } catch (e: Exception) {
            val error = when (e) {
                is CancellationException, is EtaAttachmentLoadException -> e
                is ImageDecoder.DecodeException -> EtaAttachmentLoadException(EtaAttachmentFailure.Unsupported)
                else -> EtaAttachmentLoadException(EtaAttachmentFailure.Unreadable)
            }
            continuation.resumeWithException(error)
        } catch (_: OutOfMemoryError) {
            continuation.resumeWithException(EtaAttachmentLoadException(EtaAttachmentFailure.TooLarge))
        } finally {
            active.set(null)
        }
    }
}

internal suspend fun loadEtaArchAttachment(context: Context, file: File): EtaAttachment = withContext(Dispatchers.IO) {
    val contextJob = coroutineContext
    val check = { contextJob.ensureActive() }
    try {
        val size = file.length()
        if (size > IMAGE_LIMIT) fail(EtaAttachmentFailure.TooLarge)
        file.inputStream().buffered().use { decodeEtaAttachment(context, it, file.name, null, size, check) }
    } catch (e: ImageDecoder.DecodeException) {
        fail(EtaAttachmentFailure.Unsupported)
    } catch (_: OutOfMemoryError) {
        fail(EtaAttachmentFailure.TooLarge)
    }
}

private fun decodeEtaAttachment(
    context: Context, input: InputStream, name: String?, type: String?, expected: Long, check: () -> Unit,
): EtaAttachment {
    check()
    input.mark(16)
    val header = ByteArrayOutputStream(16)
    while (header.size() < 16) {
        check()
        val byte = input.read()
        if (byte < 0) break
        header.write(byte)
    }
    input.reset()
    val image = etaRasterAttachment(type, name, header.toByteArray())
    val limit = if (image) IMAGE_LIMIT else TEXT_LIMIT
    fun copy(output: OutputStream) = copyEtaAttachment(input, output, limit, expected, check)
    val label = etaAttachmentName(name, image)
    return if (!image) {
        val bytes = ByteArrayOutputStream()
        copy(bytes)
        EtaAttachment.Text(label, etaAttachmentText(bytes.toByteArray()))
    } else {
        val temp = File.createTempFile("eta-image-", ".tmp", context.cacheDir)
        try {
            RandomAccessFile(temp, "rw").use { spool ->
                if (!temp.delete()) fail(EtaAttachmentFailure.Unreadable)
                val length = copy(Channels.newOutputStream(spool.channel))
                val source = spool.channel.map(FileChannel.MapMode.READ_ONLY, 0L, length.toLong())
                EtaAttachment.Image(label, normalizeEtaImage(source, check))
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }
}

internal suspend fun cropEtaImage(image: EtaAttachment.Image, selection: EtaImageRegion): EtaAttachment.Image =
    withContext(Dispatchers.Default) {
        ensureActive()
        val decoded = BitmapFactory.decodeByteArray(image.jpeg, 0, image.jpeg.size) ?: fail(EtaAttachmentFailure.Unreadable)
        var cut: Bitmap? = null
        var detail: Bitmap? = null
        try {
            val bounds = selection.pixels(decoded.width, decoded.height) ?: fail(EtaAttachmentFailure.Unreadable)
            val portion = Bitmap.createBitmap(decoded, bounds.x, bounds.y, bounds.width, bounds.height)
            cut = portion
            val scale = (640f / maxOf(portion.width, portion.height)).coerceAtLeast(1f)
            val output = if (scale == 1f) portion else Bitmap.createScaledBitmap(
                portion, (portion.width * scale).roundToInt(), (portion.height * scale).roundToInt(), true,
            )
            detail = output
            val stem = image.name.substringBeforeLast('.').etaTextPrefix(80)
            val jpeg = encodeEtaJpeg(output) { ensureActive() }
            EtaAttachment.Image(etaAttachmentName("$stem-detail.jpg", image = true), jpeg)
        } finally {
            detail?.takeUnless { it === cut || it === decoded }?.recycle()
            cut?.takeUnless { it === decoded }?.recycle()
            decoded.recycle()
        }
    }

private fun normalizeEtaImage(source: ByteBuffer, check: () -> Unit): ByteArray {
    check()
    var bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
        check()
        val (width, height) = etaAttachmentDimensions(info.size.width, info.size.height)
        decoder.setTargetSize(width, height)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    }
    try {
        check()
        val decoded = bitmap
        bitmap = Bitmap.createBitmap(decoded.width, decoded.height, Bitmap.Config.ARGB_8888)
        try {
            Canvas(bitmap).apply {
                drawColor(Color.WHITE)
                drawBitmap(decoded, null, Rect(0, 0, bitmap.width, bitmap.height), null)
            }
        } finally {
            decoded.recycle()
        }
        return encodeEtaJpeg(bitmap, check)
    } finally {
        bitmap.recycle()
    }
}

private fun encodeEtaJpeg(source: Bitmap, check: () -> Unit): ByteArray {
    var bitmap = source
    try {
        while (true) {
            for (quality in listOf(84, 66)) {
                check()
                val encoded = CappedJpeg()
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, encoded)) fail(EtaAttachmentFailure.Unreadable)
                if (!encoded.overflow && encoded.size() > 0) return encoded.toByteArray()
            }
            if (maxOf(bitmap.width, bitmap.height) <= 64) fail(EtaAttachmentFailure.TooLarge)
            val smaller = Bitmap.createScaledBitmap(bitmap, maxOf(1, bitmap.width * 3 / 4), maxOf(1, bitmap.height * 3 / 4), true)
            if (bitmap !== source) bitmap.recycle()
            bitmap = smaller
        }
    } finally {
        if (bitmap !== source) bitmap.recycle()
    }
}

private class CappedJpeg : ByteArrayOutputStream() {
    var overflow = false
        private set

    override fun write(b: Int) {
        if (size() >= JPEG_LIMIT) overflow = true else super.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        val remaining = JPEG_LIMIT - size()
        if (len > remaining) overflow = true
        super.write(b, off, minOf(len, remaining))
    }
}
