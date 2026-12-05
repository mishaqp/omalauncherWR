package dev.omalauncher.eta

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R
import dev.omalauncher.ui.ZoomableImage
import dev.omalauncher.widgets.KwgtCaptureImage
import dev.omalauncher.widgets.KwgtCaptureTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.READ

internal data class EtaCaptureChoice(val target: KwgtCaptureTarget, val name: String?)

@Composable
internal fun etaCaptureChoiceTitle(choice: EtaCaptureChoice): String = when (val target = choice.target) {
    KwgtCaptureTarget.Current -> stringResource(R.string.eta_chat_capture_current)
    is KwgtCaptureTarget.Face -> choice.name ?: target.name
    is KwgtCaptureTarget.Page -> choice.name ?: target.number.toString()
    is KwgtCaptureTarget.Widget -> stringResource(R.string.eta_chat_capture_widget, choice.name.orEmpty().ifBlank { "KWGT" }, target.id)
}

internal suspend fun readEtaCaptureImage(root: File, artifact: EtaCaptureArtifact, maxEdge: Int): ImageBitmap? =
    withContext(Dispatchers.IO) {
        if (!isEtaCaptureSet(artifact.set) || !Files.isDirectory(root.toPath(), NOFOLLOW_LINKS)) return@withContext null
        val directory = root.toPath().resolve(artifact.set)
        val file = directory.resolve(artifact.kind.filename)
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS) || !Files.isRegularFile(file, NOFOLLOW_LINKS)) return@withContext null
        runCatching {
            if (Files.size(file) != artifact.bytes || artifact.bytes !in 57..ETA_CAPTURE_IMAGE_BYTES) return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            Files.newInputStream(file, READ, NOFOLLOW_LINKS).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outMimeType != "image/png" || bounds.outWidth != artifact.width || bounds.outHeight != artifact.height ||
                maxOf(bounds.outWidth, bounds.outHeight) > ETA_CAPTURE_IMAGE_EDGE
            ) return@runCatching null
            bounds.inJustDecodeBounds = false
            bounds.inSampleSize = etaPreviewSample(maxOf(bounds.outWidth, bounds.outHeight), maxEdge)
            Files.newInputStream(file, READ, NOFOLLOW_LINKS).use { BitmapFactory.decodeStream(it, null, bounds)?.asImageBitmap() }
        }.getOrNull()
    }

internal fun etaPreviewSample(longest: Int, maxEdge: Int): Int {
    var sample = 1
    val edge = maxEdge.coerceAtLeast(1)
    while (longest.toLong() > sample.toLong() * edge * 2 && sample < 1 shl 28) sample *= 2
    return sample
}

@Composable
internal fun EtaCaptureCards(model: EtaChatModel, records: List<EtaCaptureEvidence>) {
    val colors = etaUi
    val recent = records.takeLast(2)
    val after = records.lastOrNull { it.label == "after" }
    val before = after?.let { end -> records.lastOrNull { it.canCompareTo(end) } }
    var opened by remember { mutableStateOf<Pair<EtaCaptureArtifact, String>?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        if (before != null && after != null) {
            EtaCaptureBlock(stringResource(R.string.eta_chat_capture_compare)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for ((shot, label) in listOf(before to R.string.eta_chat_capture_before, after to R.string.eta_chat_capture_after)) {
                        val title = stringResource(label)
                        EtaCaptureTile(model, shot.closeUp, title, Modifier.weight(1f)) { opened = shot.closeUp to title }
                    }
                }
            }
        }
        for (capture in recent) {
            val label = when (capture.label) {
                "before" -> stringResource(R.string.eta_chat_capture_before)
                "after" -> stringResource(R.string.eta_chat_capture_after)
                else -> null
            }
            val title = etaCaptureTitle(capture, capture.id?.let { model.captureDisplayName(it.toString()) }
                ?: capture.face?.let(model::captureDisplayName))
            EtaCaptureBlock(listOfNotNull(title, label).joinToString(" · ")) {
                if (capture.planned > 1) EtaText(stringResource(R.string.eta_chat_capture_frames, capture.observed, capture.planned),
                    color = if (capture.observed == capture.planned) colors.secondary else colors.danger, size = 12)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (artifact in capture.images) {
                        val picture = stringResource(when (artifact.kind) {
                            KwgtCaptureImage.Home -> R.string.eta_chat_capture_home
                            KwgtCaptureImage.Widget -> R.string.eta_chat_capture_crop
                            KwgtCaptureImage.Series -> R.string.eta_chat_capture_sheet
                        })
                        EtaCaptureTile(model, artifact, picture, Modifier.weight(1f)) { opened = artifact to picture }
                    }
                }
            }
        }
    }
    opened?.let { (artifact, title) ->
        EtaImageViewer(artifact, title, load = { model.loadCaptureImage(artifact, ETA_CAPTURE_IMAGE_EDGE) }) { opened = null }
    }
}

@Composable
private fun etaCaptureTitle(capture: EtaCaptureEvidence, name: String?): String =
    if (!name.isNullOrBlank()) stringResource(R.string.eta_chat_capture_named_title, name)
    else if (capture.id != null) stringResource(R.string.eta_chat_capture_widget_title, capture.id)
    else stringResource(R.string.eta_chat_capture_title)

@Composable
private fun EtaCaptureBlock(title: String, content: @Composable () -> Unit) {
    val colors = etaUi
    val shape = RoundedCornerShape(17.dp)
    Column(
        Modifier.fillMaxWidth().background(colors.surface, shape).border(1.dp, colors.outline, shape).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EtaText(title, size = 15, strong = true, maxLines = 2)
        content()
    }
}

@Composable
private fun EtaCaptureTile(model: EtaChatModel, artifact: EtaCaptureArtifact, title: String, modifier: Modifier, onClick: () -> Unit) {
    val colors = etaUi
    val image by produceState<ImageBitmap?>(null, artifact) { value = model.loadCaptureImage(artifact, 320) }
    val action = stringResource(R.string.eta_chat_view_image, title)
    val shape = RoundedCornerShape(11.dp)
    Column(
        modifier.clip(shape).background(colors.raised).clickable(role = Role.Button, onClickLabel = action, onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
            image?.let { Image(it, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                ?: EtaMark(EtaIcon.Frame, colors.secondary, Modifier.size(19.dp))
        }
        EtaText(title, size = 12, maxLines = 2, color = colors.text)
    }
}

@Composable
internal fun EtaImageViewer(key: Any, title: String, load: suspend () -> ImageBitmap?, onClose: () -> Unit) {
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
