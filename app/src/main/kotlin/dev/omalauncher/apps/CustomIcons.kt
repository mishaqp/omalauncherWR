package dev.omalauncher.apps

import android.content.res.Resources
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.os.FileObserver
import android.view.Gravity
import androidx.annotation.WorkerThread
import androidx.core.graphics.drawable.toDrawable
import dev.omalauncher.widgets.runtime.readLocalBytes
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val MAX_ICON_BYTES = 2 * 1024 * 1024
private const val DIRECTORY = "oml-icons"
private val packagePattern = Regex("""[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)*""")

internal fun iconPackage(name: String): String? =
    name.takeIf { it.length <= 255 && it.endsWith(".png") }?.removeSuffix(".png")?.takeIf(packagePattern::matches)

internal fun validIconImage(type: String, width: Int, height: Int, animated: Boolean) =
    type == "image/png" && !animated && width in 1..2048 && height in 1..2048

internal fun changedIcons(previous: Set<String>, current: Set<String>, dirty: Set<String>?) =
    if (dirty == null) previous + current else dirty + (current - previous) + (previous - current)

private fun File.directory() = Files.isDirectory(toPath(), NOFOLLOW_LINKS)

@WorkerThread
internal fun customIconFiles(widgets: File): Map<String, File> {
    val assets = widgets.resolve("assets")
    val directory = assets.resolve(DIRECTORY)
    if (!widgets.directory() || !assets.directory() || !directory.directory()) return emptyMap()
    return buildMap {
        for (file in directory.listFiles().orEmpty()) {
            val pkg = iconPackage(file.name) ?: continue
            if (Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() in 1..MAX_ICON_BYTES) put(pkg, file)
        }
    }
}

@WorkerThread
internal fun customIcon(file: File, resources: Resources, size: Int): BitmapDrawable? {
    val bytes = readLocalBytes(file, MAX_ICON_BYTES + 1) ?: return null
    if (bytes.size !in 1..MAX_ICON_BYTES) return null
    return try {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            require(validIconImage(info.mimeType, w, h, info.isAnimated))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = size.toDouble() / maxOf(w, h)
            decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
        }
        bitmap.density = resources.displayMetrics.densityDpi
        bitmap.toDrawable(resources).apply { gravity = Gravity.CENTER }
    } catch (_: Exception) {
        null
    }
}

internal class CustomIcons(private val widgets: File) {
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private var assetsWatch: FileObserver? = null
    private var iconsWatch: FileObserver? = null
    private val pending = mutableSetOf<String>()
    private var rebind = true

    @Synchronized
    fun refresh() {
        rebind = true
        changes.trySend(Unit)
    }

    @Synchronized
    private fun changed(pkg: String) {
        pending.add(pkg)
        changes.trySend(Unit)
    }

    private fun watch() {
        assetsWatch?.stopWatching()
        iconsWatch?.stopWatching()
        val assets = widgets.resolve("assets")
        if (!widgets.directory() || !assets.directory()) return
        val mask = FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.CREATE or FileObserver.DELETE
        assetsWatch = object : FileObserver(assets, mask) {
            override fun onEvent(event: Int, path: String?) {
                if (path == DIRECTORY) refresh()
            }
        }.also { it.startWatching() }
        val icons = assets.resolve(DIRECTORY)
        if (!icons.directory()) return
        iconsWatch = object : FileObserver(icons, mask or FileObserver.CLOSE_WRITE or FileObserver.ATTRIB) {
            override fun onEvent(event: Int, path: String?) {
                path?.let(::iconPackage)?.let(::changed)
            }
        }.also { it.startWatching() }
    }

    fun start(scope: CoroutineScope, apply: suspend (Map<String, File>, Set<String>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            var previous = emptySet<String>()
            while (isActive) {
                val dirty = synchronized(this@CustomIcons) {
                    val packages = if (rebind) null else pending.toSet()
                    pending.clear()
                    rebind = false
                    packages
                }
                if (dirty == null) watch()
                val files = customIconFiles(widgets)
                val affected = changedIcons(previous, files.keys, dirty)
                if (affected.isNotEmpty()) withContext(Dispatchers.Main) { apply(files, affected) }
                previous = files.keys
                changes.receive()
                delay(150)
                changes.tryReceive()
            }
        }
    }
}
