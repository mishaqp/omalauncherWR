package dev.omalauncher.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.omalauncher.bar.BarDesign
import dev.omalauncher.graphics.PixelsNative
import dev.omalauncher.theme.hexColor
import dev.omalauncher.widgets.render.FrostCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun BarSurface(
    modifier: Modifier,
    look: PromptBarLook,
    design: BarDesign,
    occupied: Int,
    focused: Boolean = false,
    typing: Boolean = false,
    vertical: Boolean = false,
    content: @Composable BoxScope.(BarSlots) -> Unit,
) {
    val hasButtons = design.left.isNotEmpty() || design.right.isNotEmpty()
    val density = LocalDensity.current.density
    var span by remember(vertical) { mutableIntStateOf(0) }
    val fit = if (hasButtons) Modifier.onSizeChanged { span = if (vertical) it.height else it.width } else Modifier
    val slots = if (hasButtons) remember(design, span, density, occupied, typing) {
        barSlots(design, (span / density).toInt() - occupied, typing)
    } else NoButtons
    val image = if (design.opacity > 0 && design.image.isNotEmpty()) barBitmap(design.image) else null
    val opacity = design.opacity / 100f
    Box(modifier.then(fit).then(barMotion(design.animation, focused))
        .then(look.frame(focused, if (image == null) opacity else 0f))) {
        if (image != null) {
            val layer = Modifier.matchParentSize().alpha(opacity).background(requireNotNull(hexColor(design.background)))
            val blur = design.blur
            if (blur == 0 || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Image(image, null, if (blur == 0) layer else layer.blur(blur.dp), contentScale = ContentScale.Crop)
            } else {
                var bounds by remember { mutableStateOf(IntSize.Zero) }
                val measured = layer.onSizeChanged { bounds = it }
                val softened = key(image) {
                    produceState<ImageBitmap?>(null, blur, bounds, density) {
                        if (bounds.width > 0 && bounds.height > 0) {
                            value = withContext(Dispatchers.Default) { softenBarImage(image, blur * density, bounds) }
                        }
                    }.value
                }
                if (softened == null) Box(measured) else Image(softened, null, measured, contentScale = ContentScale.Crop)
            }
        }
        content(slots)
    }
}

internal val NoButtons = BarSlots(emptyList(), emptyList(), emptyList())

private fun softenBarImage(source: ImageBitmap, blurPx: Float, bounds: IntSize): ImageBitmap {
    val scale = minOf(1f, 512f / maxOf(bounds.width, bounds.height))
    val width = (bounds.width * scale).roundToInt().coerceAtLeast(1)
    val height = (bounds.height * scale).roundToInt().coerceAtLeast(1)
    val radius = (blurPx * scale).roundToInt().coerceIn(1, 128)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val crop = maxOf(width.toFloat() / source.width, height.toFloat() / source.height)
    val dx = (width - source.width * crop) * .5f
    val dy = (height - source.height * crop) * .5f
    Canvas(bitmap).drawBitmap(source.asAndroidBitmap(), null, RectF(dx, dy, width - dx, height - dy),
        Paint(Paint.FILTER_BITMAP_FLAG))
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    if (!PixelsNative.frostBlur(pixels, width, height, radius)) FrostCache.blur(pixels, width, height, radius)
    bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    return bitmap.asImageBitmap()
}
