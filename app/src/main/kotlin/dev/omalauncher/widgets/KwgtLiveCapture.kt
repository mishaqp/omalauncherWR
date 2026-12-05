package dev.omalauncher.widgets

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.SystemClock
import dev.omalauncher.linux.Proot
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.bool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal class KwgtCaptureProblem(val reason: String, message: String) : IOException(message)

internal enum class KwgtCaptureImage(val key: String, val filename: String) {
    Home("home", "home.png"), Widget("widget", "widget.png"), Series("series", "series.png"),
}

internal data class KwgtCaptureSample(val slot: Int, val elapsedMs: Long, val atMs: Long)

internal data class KwgtCaptureFile(val file: File, val width: Int, val height: Int, val bytes: Long)

internal data class KwgtCapture(
    val request: KwgtCaptureRequest,
    val screen: Screen,
    val page: Int,
    val visiblePages: List<Int>,
    val widgetId: Int?,
    val face: String?,
    val separateWallpaper: Boolean,
    val samples: List<KwgtCaptureSample>,
    val files: Map<KwgtCaptureImage, KwgtCaptureFile>,
) {
    val nativeAttachments: List<File>
        get() {
            val closeUp = if (widgetId != null) KwgtCaptureImage.Widget else KwgtCaptureImage.Home
            val keys = if (request.series) listOf(KwgtCaptureImage.Series, closeUp) else listOf(closeUp, KwgtCaptureImage.Home).distinct()
            return keys.mapNotNull { files[it]?.file }
        }

    fun report() = Obj(buildMap {
        fun num(n: Number) = Num(n.toDouble())
        val expected = if (request.series) KWGT_CAPTURE_SAMPLES else 1
        put("source", Str("launcher_window"))
        put("captureStatus", Str(if (samples.size == expected) "complete" else "partial"))
        put("mode", Str(if (request.series) "series" else "still"))
        put("screen", Str(screen.key))
        put("page", num(page))
        put("visiblePages", Lst(visiblePages.map(::num)))
        put("id", widgetId?.let(::num) ?: Null)
        put("face", face?.let(::Str) ?: Null)
        request.label?.let { put("label", Str(it)) }
        put("capturedAtEpochMs", num(samples.first().atMs))
        put("systemWallpaperOutsideWindow", bool(separateWallpaper))
        put("systemOverlaysIncluded", bool(false))
        if (request.series) {
            put("sampleIntervalMs", num(KWGT_CAPTURE_INTERVAL_MS))
            put("plannedDurationMs", num(KWGT_CAPTURE_DURATION_MS))
            put("observedDurationMs", num(samples.last().elapsedMs))
            put("plannedSamples", num(expected))
            put("missedSamples", num(expected - samples.size))
            put("samples", Lst(samples.map {
                Obj(mapOf("slot" to num(it.slot), "elapsedMs" to num(it.elapsedMs), "atEpochMs" to num(it.atMs)))
            }))
        }
        put("images", Obj(files.entries.associate { (kind, image) ->
            kind.key to Obj(mapOf(
                "path" to Str("${Proot.GUEST_RUNTIME_DIR}/${image.file.parentFile?.name}/${image.file.name}"),
                "widthPx" to num(image.width), "heightPx" to num(image.height), "bytes" to num(image.bytes),
            ))
        }))
    })

    fun discard() {
        files.values.firstOrNull()?.file?.parentFile?.let(::removeCapture)
    }
}

private const val SHEET_COLUMNS = 5
private const val TILE_WIDTH = 224
private const val TILE_HEIGHT = 184
private const val TILE_LABEL = 28

internal suspend fun captureKwgtImages(
    source: KwgtHomeFrames,
    region: KwgtHomeFrames.Region,
    series: Boolean,
    directory: File,
    stable: () -> Boolean,
): Pair<List<KwgtCaptureSample>, Map<KwgtCaptureImage, KwgtCaptureFile>> {
    val owned = linkedSetOf<Bitmap>()
    var published: Map<KwgtCaptureImage, KwgtCaptureFile>? = null
    var accepted = false
    fun checkScene() {
        if (!stable()) throw KwgtCaptureProblem("home_changed", "the launcher window, page, or widget moved during capture; retry on the same screen")
    }
    try {
        checkScene()
        if (!source.awaitCommittedFrame(region, stable)) {
            throw KwgtCaptureProblem("frame_unavailable", "the launcher did not draw a frame on the selected page")
        }
        val first = source.capture(region, false, 1600, 1600, stable)
            ?: throw KwgtCaptureProblem("frame_unavailable", "Android did not return pixels from this launcher window; open Home and try again")
        val home = first.bitmap.also(owned::add)
        checkScene()
        val widget = region.widget?.let { rect ->
            val part = KwgtCaptureBox(rect.left, rect.top, rect.right, rect.bottom)
                .scaled(KwgtCaptureSize(region.whole.width(), region.whole.height()), KwgtCaptureSize(home.width, home.height))
            Bitmap.createBitmap(home, part.left, part.top, part.right - part.left, part.bottom - part.top).also(owned::add)
        }
        val samples = mutableListOf(KwgtCaptureSample(0, 0, first.atMs))
        val frames = mutableListOf(widget ?: home)
        if (series) {
            for (slot in 1 until KWGT_CAPTURE_SAMPLES) {
                val wait = kwgtCaptureSlotMs(slot) - (SystemClock.elapsedRealtime() - first.elapsedMs)
                if (wait > 0) delay(wait)
                checkScene()
                if (!kwgtCaptureSlotOpen(slot, SystemClock.elapsedRealtime() - first.elapsedMs)) continue
                val next = source.capture(region, widget != null, TILE_WIDTH - 8, TILE_HEIGHT - 8, stable) ?: continue
                owned.add(next.bitmap)
                val elapsed = next.elapsedMs - first.elapsedMs
                if (!kwgtCaptureSlotOpen(slot, elapsed)) {
                    owned.remove(next.bitmap)
                    next.bitmap.recycle()
                    continue
                }
                samples += KwgtCaptureSample(slot, elapsed, next.atMs)
                frames += next.bitmap
            }
            checkScene()
            if (samples.size < 2) throw KwgtCaptureProblem("series_unavailable", "Android returned too few frames for a timing comparison")
        }
        withContext(Dispatchers.IO) {
            val images = linkedMapOf(KwgtCaptureImage.Home to home)
            widget?.let { images[KwgtCaptureImage.Widget] = it }
            if (series) images[KwgtCaptureImage.Series] = captureSheet(samples, frames).also(owned::add)
            published = writeCapture(directory, images)
        }
        checkScene()
        accepted = true
        return samples to checkNotNull(published)
    } finally {
        owned.forEach(Bitmap::recycle)
        if (!accepted) {
            val location = published?.values?.firstOrNull()?.file?.parentFile
            if (location != null) withContext(Dispatchers.IO + NonCancellable) { removeCapture(location) }
        }
    }
}

private fun captureSheet(samples: List<KwgtCaptureSample>, frames: List<Bitmap>): Bitmap {
    val columns = minOf(SHEET_COLUMNS, frames.size)
    val rows = (frames.size + columns - 1) / columns
    val result = Bitmap.createBitmap(columns * TILE_WIDTH, rows * (TILE_HEIGHT + TILE_LABEL), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(result)
    val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 17f
        typeface = Typeface.MONOSPACE
    }
    canvas.drawColor(0xff17191c.toInt())
    frames.forEachIndexed { index, bitmap ->
        val x = index % columns * TILE_WIDTH
        val y = index / columns * (TILE_HEIGHT + TILE_LABEL)
        val tile = fitKwgtCaptureSize(bitmap.width, bitmap.height, TILE_WIDTH - 8, TILE_HEIGHT - 8)
        val left = x + (TILE_WIDTH - tile.width) / 2
        val top = y + (TILE_HEIGHT - tile.height) / 2
        canvas.drawBitmap(bitmap, null, Rect(left, top, left + tile.width, top + tile.height), imagePaint)
        canvas.drawText("+${samples[index].elapsedMs} ms", x + 7f, y + TILE_HEIGHT + 20f, textPaint)
    }
    return result
}

private const val CAPTURE_PREFIX = "omalauncher-kwgt-live-"
internal const val KWGT_CAPTURE_FILE_SETS = 12
internal const val KWGT_CAPTURE_RETENTION_MS = 30 * 60 * 1000L

internal fun kwgtCaptureExpirations(sets: List<Pair<String, Long>>, now: Long) =
    sets.sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first })
        .filterIndexed { index, set -> index >= KWGT_CAPTURE_FILE_SETS - 1 || now - set.second >= KWGT_CAPTURE_RETENTION_MS }
        .map { it.first }

private fun writeCapture(directory: File, images: Map<KwgtCaptureImage, Bitmap>): Map<KwgtCaptureImage, KwgtCaptureFile> {
    if (!Files.isDirectory(directory.toPath(), NOFOLLOW_LINKS)) {
        throw KwgtCaptureProblem("storage_unavailable", "capture storage is unavailable")
    }
    val sets = directory.listFiles { file -> file.name.startsWith(CAPTURE_PREFIX) && Files.isDirectory(file.toPath(), NOFOLLOW_LINKS) }.orEmpty()
    val expired = kwgtCaptureExpirations(sets.map { it.name to it.lastModified() }, System.currentTimeMillis()).toSet()
    sets.filter { it.name in expired }.forEach(::removeCapture)
    val output = Files.createTempDirectory(directory.toPath(), CAPTURE_PREFIX).toFile()
    try {
        return images.mapValues { (kind, bitmap) ->
            val file = File(output, kind.filename)
            file.outputStream().buffered().use {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("could not write captured PNG")
            }
            KwgtCaptureFile(file, bitmap.width, bitmap.height, file.length())
        }
    } catch (e: Exception) {
        removeCapture(output)
        throw e
    }
}

private fun removeCapture(directory: File) {
    if (!directory.name.startsWith(CAPTURE_PREFIX) || !Files.isDirectory(directory.toPath(), NOFOLLOW_LINKS)) return
    runCatching {
        KwgtCaptureImage.entries.forEach { Files.deleteIfExists(File(directory, it.filename).toPath()) }
        Files.deleteIfExists(directory.toPath())
    }
}
