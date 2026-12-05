package dev.omalauncher.eta

import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R
import dev.omalauncher.ui.ZoomableImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val ETA_CAPTURE_IMAGE_EDGE = 1600

internal fun etaPreviewSample(longest: Int, maxEdge: Int): Int {
    var sample = 1
    val edge = maxEdge.coerceAtLeast(1)
    while (longest.toLong() > sample.toLong() * edge * 2 && sample < 1 shl 28) sample *= 2
    return sample
}

@Composable
internal fun EtaImageViewer(
    key: Any, title: String, load: suspend () -> ImageBitmap?,
    actionLabel: String? = null, onAction: (() -> Unit)? = null, onClose: () -> Unit,
) {
    val colors = etaUi
    val result by produceState<Pair<Boolean, ImageBitmap?>>(false to null, key) { value = true to load() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                EtaText(title, Modifier.weight(1f), size = 17, strong = true, maxLines = 1)
                EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_back), onClick = onClose)
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val image = result.second
                when {
                    image != null -> ZoomableImage(image, title, Modifier.fillMaxSize())
                    !result.first -> EtaTypingIndicator()
                    else -> EtaText(stringResource(R.string.eta_chat_capture_unavailable), Modifier.padding(16.dp), color = colors.secondary)
                }
            }
            if (actionLabel != null && onAction != null && result.second != null) {
                EtaPill(actionLabel, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    primary = true, icon = EtaIcon.Plus, onClick = onAction)
            }
        }
    }
}

internal suspend fun decodeEtaImage(bytes: ByteArray, maxEdge: Int): ImageBitmap? = withContext(Dispatchers.Default) {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    options.inSampleSize = etaPreviewSample(maxOf(options.outWidth, options.outHeight), maxEdge)
    options.inJustDecodeBounds = false
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}
