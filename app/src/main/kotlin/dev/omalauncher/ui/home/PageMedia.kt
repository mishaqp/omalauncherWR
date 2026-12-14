package dev.omalauncher.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.CountingInputStream
import dev.omalauncher.theme.PageDesign
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.pageDesign
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.widgets.TilePage
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val WALLPAPER_SIDE = 2160
private const val MAX_INPUT = 32L * 1024 * 1024

private fun decode(source: ImageDecoder.Source, side: Int, software: Boolean = false): Bitmap =
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val (w, h) = info.size.width to info.size.height
        require(w in 1..32768 && h in 1..32768 && w.toLong() * h <= 128_000_000L)
        val scale = side.toDouble() / maxOf(w, h)
        if (scale < 1) decoder.setTargetSize((w * scale).roundToInt().coerceAtLeast(1), (h * scale).roundToInt().coerceAtLeast(1))
        decoder.allocator = if (software) ImageDecoder.ALLOCATOR_SOFTWARE else ImageDecoder.ALLOCATOR_HARDWARE
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    }

private fun Context.pickWallpaper(uri: Uri): String {
    require(uri.scheme == "content")
    val source = File.createTempFile("page-", ".tmp", cacheDir)
    try {
        requireNotNull(contentResolver.openInputStream(uri)).use { input ->
            source.outputStream().use { out -> CountingInputStream(input) { require(it <= MAX_INPUT) }.copyTo(out) }
        }
        val bitmap = decode(ImageDecoder.createSource(source), WALLPAPER_SIDE, software = true)
        return try {
            PageWallpapers.save(filesDir) { require(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        } finally {
            bitmap.recycle()
        }
    } finally {
        source.delete()
    }
}

internal suspend fun Context.pruneWallpapers(draft: String, picked: String) {
    val home = (applicationContext as? App)?.runtime?.widgets?.home ?: return
    val current = home.gridSnapshot() ?: return
    val undo = home.previousGrid(current)
    if (home.gridSnapshot() != current) return
    val keep = PageWallpapers.tokens(current.designs) + PageWallpapers.tokens(undo?.designs.orEmpty()) + draft + picked
    withContext(Dispatchers.IO) {
        runCatching { PageWallpapers.prune(filesDir, keep) }
    }
}

@Composable
internal fun PageWallpaper(runtime: Runtime, page: Int, modifier: Modifier) {
    val design = runtime.style.style.pageDesign(page, runtime.widgets.layout.screen)
    Wallpaper(design.wallpaper, WALLPAPER_SIDE, modifier)
}

@Composable
internal fun WallpaperPreview(wallpaper: String, modifier: Modifier) {
    Wallpaper(wallpaper, 640, modifier)
}

@Composable
private fun Wallpaper(token: String, side: Int, modifier: Modifier) {
    if (token.isEmpty()) return
    val context = LocalContext.current
    key(token, side) {
        val image by produceState<ImageBitmap?>(null) {
            value = withContext(Dispatchers.IO) {
                try {
                    val bytes = PageWallpapers.read(context.filesDir, token)
                    decode(ImageDecoder.createSource(ByteBuffer.wrap(bytes)), side).asImageBitmap()
                } catch (_: Exception) {
                    null
                }
            }
        }
        image?.let { Image(it, contentDescription = null, modifier, contentScale = ContentScale.Crop) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PageMediaControls(
    page: Int,
    design: PageDesign,
    tiles: TilePage,
    canExport: Boolean = true,
    onWallpaper: (String) -> Unit,
) = key(page) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val change by rememberUpdatedState(onWallpaper)
    var notice by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf<PageArchive?>(null) }

    fun run(failure: Int, block: suspend () -> Int?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                notice = block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                notice = failure
            } finally {
                busy = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) run(R.string.page_wallpaper_failed) {
            val token = withContext(Dispatchers.IO) { context.pickWallpaper(uri) }
            change(token)
            context.pruneWallpapers(design.wallpaper, token)
            null
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val archive = export
        export = null
        if (uri != null) run(R.string.page_export_failed) {
            withContext(Dispatchers.IO) {
                require(uri.scheme == "content" && archive != null)
                requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { archive.write(context.filesDir, it) }
            }
            R.string.page_exported
        }
    }

    Column {
        if (busy) {
            BasicText(stringResource(R.string.pages_loading), style = Mono.copy(color = Palette.muted))
        } else {
            FlowRow {
                BracketAction(stringResource(R.string.page_pick_wallpaper), Palette.accent) {
                    try {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } catch (_: RuntimeException) {
                        notice = R.string.page_wallpaper_failed
                    }
                }
                if (design.wallpaper.isNotEmpty()) {
                    BracketAction(stringResource(R.string.page_reset_wallpaper), Palette.foreground) {
                        notice = null
                        change("")
                    }
                }
                if (canExport) BracketAction(stringResource(R.string.page_export_zip), Palette.accent) {
                    val style = LauncherStyle.style
                    export = PageArchive(page, design, tiles, design.columns ?: style[Style.COLUMNS], design.rows ?: style[Style.ROWS])
                    try {
                        save.launch("oml-page-$page.zip")
                    } catch (_: RuntimeException) {
                        export = null
                        notice = R.string.page_export_failed
                    }
                }
            }
            notice?.let {
                BasicText(stringResource(it), style = Mono.copy(color = if (it == R.string.page_exported) Palette.green else Palette.red))
            }
        }
    }
}
