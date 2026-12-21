package dev.omalauncher.ui.home

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.LruCache
import android.util.Xml
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.createBitmap
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.system.readUpTo
import dev.omalauncher.widgets.lang.sha256Hex
import dev.omalauncher.widgets.runtime.decodeSvg
import dev.omalauncher.widgets.runtime.isSvg
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser

private const val SOURCE_LIMIT = 12 shl 20
private const val SVG_LIMIT = 256 shl 10
private const val COPY_LIMIT = 1 shl 20
private const val BAR_EDGE = 1280
private const val ICON_EDGE = 160
private val barIO = Dispatchers.IO.limitedParallelism(1)
private val galleryChanges = Mutex()
private val galleryRevision = mutableIntStateOf(0)

private val barCache = object : LruCache<Pair<String, Boolean>, ImageBitmap>(8 shl 20) {
    override fun sizeOf(key: Pair<String, Boolean>, value: ImageBitmap) = value.asAndroidBitmap().allocationByteCount
}

private fun imageFolder(context: Context) = File(context.noBackupFilesDir, "bar-images").also {
    require(!Files.isSymbolicLink(it.toPath()))
}

private inline fun <T> readImage(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
} catch (_: OutOfMemoryError) {
    null
}

private data class BarCopy(val id: String, val bytes: ByteArray)

private suspend fun prepareBarImage(context: Context, uri: Uri): BarCopy? = withContext(barIO) {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT || uri.authority.isNullOrBlank()) return@withContext null
    readImage {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readUpTo(SOURCE_LIMIT + 1) } ?: return@readImage null
        require(bytes.size in 1..SOURCE_LIMIT)
        ensureActive()
        val bitmap = if (isSvg(bytes)) renderBarSvg(bytes) else decodeRaster(bytes, BAR_EDGE)
        val copy = try {
            bitmap.encodeCopy()
        } finally {
            bitmap.recycle()
        }
        ensureActive()
        BarCopy(sha256Hex(copy), copy)
    }
}

private fun BarCopy.store(context: Context, cacheThumbnail: Boolean) {
    val thumbnail = if (cacheThumbnail) decodeRaster(bytes, ICON_EDGE).asImageBitmap() else null
    val dir = imageFolder(context)
    dir.mkdirs()
    val temp = File.createTempFile("import", ".part", dir)
    try {
        temp.writeBytes(bytes)
        check(temp.renameTo(File(dir, id)))
    } finally {
        temp.delete()
    }
    invalidateBarImage(id)
    if (thumbnail != null) barCache.put(id to true, thumbnail)
}

internal suspend fun importBarImage(context: Context, uri: Uri, settings: PromptBarSettings? = null): String? {
    val copy = prepareBarImage(context, uri) ?: return null
    val id = copy.id
    return galleryChanges.withLock {
        if (settings != null && id !in settings.images && settings.images.size >= PromptBarSettings.MAX_IMAGES) return@withLock null
        withContext(NonCancellable) {
            val saved = withContext(barIO) { readImage { copy.store(context, cacheThumbnail = settings != null) } }
            if (saved == null) return@withContext null
            settings?.addImage(id)
            galleryRevision.intValue++
            id
        }
    }
}

@Suppress("DEPRECATION")
private fun Bitmap.encodeCopy(): ByteArray {
    val out = ByteArrayOutputStream()
    if (hasAlpha() && compress(Bitmap.CompressFormat.PNG, 100, out) && out.size() <= COPY_LIMIT) return out.toByteArray()
    out.reset()
    check(compress(Bitmap.CompressFormat.WEBP, 88, out))
    check(out.size() in 1..COPY_LIMIT)
    return out.toByteArray()
}

private fun decodeRaster(bytes: ByteArray, edge: Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        require(!info.isAnimated && info.mimeType in setOf("image/png", "image/jpeg", "image/webp"))
        val w = info.size.width
        val h = info.size.height
        require(w in 1..16384 && h in 1..16384 && w.toLong() * h <= 80_000_000L)
        val scale = minOf(1f, edge.toFloat() / maxOf(w, h), 720f / minOf(w, h))
        if (scale < 1f) decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

private val svgTags = setOf(
    "g", "path", "rect", "circle", "ellipse", "line", "polygon", "polyline", "title", "desc",
    "defs", "linearGradient", "radialGradient", "stop",
)
private val gradientRef = Regex("""url\(#[a-zA-Z0-9._-]+\)""")

private fun renderBarSvg(bytes: ByteArray): Bitmap {
    require(bytes.size <= SVG_LIMIT)
    val source = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
    require("<!DOCTYPE" !in source && "<!ENTITY" !in source)
    val xml = Xml.newPullParser()
    xml.setInput(source.reader())
    var count = 0
    while (true) {
        when (xml.nextToken()) {
            XmlPullParser.END_DOCUMENT -> break
            XmlPullParser.DOCDECL, XmlPullParser.PROCESSING_INSTRUCTION -> error("Invalid SVG")
            XmlPullParser.START_TAG -> {
                require(++count <= 2048 && xml.depth <= 24 && xml.attributeCount <= 64)
                require(if (xml.depth == 1) xml.name == "svg" else xml.name in svgTags)
                for (i in 0 until xml.attributeCount) {
                    val name = xml.getAttributeName(i).lowercase()
                    require(name != "href" && name != "src" && !name.startsWith("on"))
                    val value = xml.getAttributeValue(i)
                    require(!value.contains("@import", true))
                    if (value.contains("url", true)) require((name == "fill" || name == "stroke") && gradientRef.matches(value))
                }
            }
        }
    }
    val picture = requireNotNull(decodeSvg(bytes))
    require(picture.width in 1..BAR_EDGE && picture.height in 1..BAR_EDGE)
    return createBitmap(picture.width, picture.height).also { Canvas(it).drawPicture(picture) }
}

private fun invalidateBarImage(id: String) {
    barCache.remove(id to true)
    barCache.remove(id to false)
}

internal suspend fun reconcileBarImages(context: Context, settings: PromptBarSettings) {
    galleryChanges.withLock {
        val ids = settings.images
        val missing = withContext(barIO) {
            readImage {
                val dir = imageFolder(context)
                for (file in dir.listFiles().orEmpty()) {
                    if (file.name.startsWith("import") && file.name.endsWith(".part") && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) {
                        file.delete()
                    }
                }
                ids.filterTo(mutableSetOf()) { Files.notExists(File(dir, it).toPath(), NOFOLLOW_LINKS) }
            }
        }
        if (!missing.isNullOrEmpty()) {
            missing.forEach(::invalidateBarImage)
            settings.forgetMissingImages(missing)
            galleryRevision.intValue++
        }
    }
}

internal suspend fun deleteBarImage(context: Context, id: String, settings: PromptBarSettings? = null): Boolean {
    if (!BarDesign.isImageId(id)) return false
    return galleryChanges.withLock {
        if (settings != null && !settings.removeImage(id)) return@withLock false
        withContext(NonCancellable) {
            val removed = withContext(barIO) {
                readImage {
                    Files.deleteIfExists(File(imageFolder(context), id).toPath())
                    invalidateBarImage(id)
                    true
                }
            }
            if (removed != true) settings?.addImage(id) else galleryRevision.intValue++
            removed == true
        }
    }
}

internal suspend fun loadBarImage(context: Context, id: String, thumbnail: Boolean = false): ImageBitmap? {
    if (!BarDesign.isImageId(id)) return null
    val key = id to thumbnail
    return withContext(barIO) {
        barCache.get(key) ?: readImage {
            val file = File(imageFolder(context), id)
            if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() !in 1..COPY_LIMIT.toLong()) return@readImage null
            val bytes = file.inputStream().use { it.readUpTo(COPY_LIMIT + 1) }
            require(bytes.size <= COPY_LIMIT && sha256Hex(bytes) == id)
            decodeRaster(bytes, if (thumbnail) ICON_EDGE else BAR_EDGE).asImageBitmap().also { barCache.put(key, it) }
        }
    }
}

@Composable
internal fun barBitmap(id: String, thumbnail: Boolean = false): ImageBitmap? {
    if (!BarDesign.isImageId(id)) return null
    val context = LocalContext.current.applicationContext
    return key(id, thumbnail, galleryRevision.intValue) {
        produceState(barCache.get(id to thumbnail)) {
            if (value == null) value = loadBarImage(context, id, thumbnail)
        }.value
    }
}
