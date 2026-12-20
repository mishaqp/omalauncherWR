package dev.omalauncher.eta

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.omalauncher.widgets.lang.sha256Hex
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val THUMB_EDGE = 384
private const val THUMB_BYTES = 192 * 1024

internal class EtaWorkshopGalleryCache(private val files: EtaPrivateFiles) {
    private fun stamp(project: EtaWorkshopProject) =
        sha256Hex("${project.kind.name}\n${project.source}".toByteArray()).toByteArray()

    fun write(project: EtaWorkshopProject, jpeg: ByteArray) {
        if (project.source.isBlank() || jpeg.size !in 1..THUMB_BYTES) return
        files.write("${project.id}.thumb", stamp(project) + jpeg)
    }

    fun read(project: EtaWorkshopProject): ByteArray? {
        if (project.source.isBlank()) return null
        val expected = stamp(project)
        val data = files.read("${project.id}.thumb", expected.size + THUMB_BYTES) ?: return null
        if (data.size <= expected.size || !expected.indices.all { expected[it] == data[it] }) return null
        return data.copyOfRange(expected.size, data.size)
    }
}

private fun Context.galleryCache() = EtaWorkshopGalleryCache(EtaChatStore(cacheDir, null).privateFiles("workshop-thumbs-v1"))

@Composable
internal fun EtaWorkshopGallerySnapshot(
    project: EtaWorkshopProject, candidate: EtaWorkshopChecked, window: Window?, bounds: Rect?,
) {
    val context = LocalContext.current.applicationContext
    val owner = LocalView.current.parent as? DialogWindowProvider
    if (window == null || owner?.window !== window || bounds == null || project.source.trim() != candidate.source) return
    val currentBounds by rememberUpdatedState(bounds)
    LaunchedEffect(window, project.id, candidate.sha) {
        withFrameNanos { }
        val view = window.decorView
        if (bounds != currentBounds || !view.isShown || !view.hasWindowFocus() ||
            !Rect(0, 0, view.width, view.height).contains(bounds) ||
            ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) != false) return@LaunchedEffect
        try {
            val bitmap = etaCaptureWorkshopPreview(window, Rect(bounds), THUMB_EDGE)?.asAndroidBitmap() ?: return@LaunchedEffect
            try {
                withContext(Dispatchers.IO) {
                    val output = ByteArrayOutputStream()
                    if (bitmap.compress(Bitmap.CompressFormat.JPEG, 85, output)) {
                        ensureActive()
                        context.galleryCache().write(project, output.toByteArray())
                    }
                }
            } finally { bitmap.recycle() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        } catch (_: OutOfMemoryError) {
        }
    }
}

@Composable
internal fun rememberEtaWorkshopThumbnail(project: EtaWorkshopProject): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    if (project.source.isBlank()) return null
    return key(project.id, project.source, project.kind) {
        produceState<ImageBitmap?>(null) {
            value = withContext(Dispatchers.IO) {
                try {
                    val data = context.galleryCache().read(project) ?: return@withContext null
                    val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(data, 0, data.size, info)
                    if (info.outWidth !in 1..THUMB_EDGE || info.outHeight !in 1..THUMB_EDGE) return@withContext null
                    BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
                } catch (_: Exception) {
                    null
                } catch (_: OutOfMemoryError) {
                    null
                }
            }
        }.value
    }
}
