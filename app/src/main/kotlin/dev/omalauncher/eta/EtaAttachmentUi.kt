package dev.omalauncher.eta

import android.content.ActivityNotFoundException
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.omalauncher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val imageTypes = arrayOf("image/jpeg", "image/png", "image/webp")
private val textTypes = arrayOf("text/*", "application/json", "application/x-ndjson", "application/xml", "application/yaml",
    "application/x-yaml", "application/toml", "application/javascript", "application/ecmascript", "application/sql",
    "application/x-sh", "application/x-shellscript", "application/x-python-code", "application/octet-stream")

@Composable
internal fun EtaAttachmentPicker(visible: Boolean, visionAvailable: Boolean, onPick: (Uri) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPick(uri)
    }
    if (!visible) return
    val colors = etaUi
    fun launch(types: Array<String>) {
        try {
            picker.launch(types)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.eta_chat_attach_picker_unavailable, Toast.LENGTH_SHORT).show()
        }
        onDismiss()
    }
    Dialog(onDismissRequest = onDismiss) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier.fillMaxWidth().background(colors.raised, shape).border(1.dp, colors.outline.copy(alpha = .55f), shape).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EtaText(stringResource(R.string.eta_chat_attach), size = 21, strong = true)
            EtaText(stringResource(R.string.eta_chat_attach_notice), color = colors.secondary, size = 13)
            if (visionAvailable) {
                EtaPill(stringResource(R.string.eta_chat_attach_image), modifier = Modifier.fillMaxWidth()) { launch(imageTypes) }
            } else {
                EtaText(stringResource(R.string.eta_chat_attach_image_unavailable), color = colors.secondary, size = 13)
            }
            EtaPill(stringResource(R.string.eta_chat_attach_text), modifier = Modifier.fillMaxWidth()) { launch(textTypes) }
            EtaPill(stringResource(R.string.files_cancel), modifier = Modifier.align(Alignment.End), onClick = onDismiss)
        }
    }
}

@Composable
internal fun EtaAttachmentTray(attachments: List<EtaAttachment>, canRemove: Boolean, onRemove: (EtaAttachment) -> Unit, modifier: Modifier = Modifier) {
    val colors = etaUi
    LazyRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        items(attachments) { attachment ->
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.widthIn(max = 245.dp).background(colors.raised, shape).border(1.dp, colors.outline.copy(alpha = .55f), shape)
                    .padding(start = 7.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (attachment is EtaAttachment.Image) key(attachment.jpeg) { EtaAttachmentThumbnail(attachment.jpeg) }
                else EtaAttachmentMark(Modifier.size(24.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    EtaText(attachment.name, size = 13, strong = true, maxLines = 1)
                    EtaText(
                        stringResource(if (attachment is EtaAttachment.Image) R.string.eta_chat_attach_image else R.string.eta_chat_attach_text),
                        color = colors.secondary, size = 12, maxLines = 1,
                    )
                }
                EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_attach_remove, attachment.name), canRemove) { onRemove(attachment) }
            }
        }
    }
}

@Composable
internal fun EtaSentAttachments(names: List<String>) {
    val colors = etaUi
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        for (name in names) {
            val shape = RoundedCornerShape(10.dp)
            Row(
                Modifier.background(colors.raised, shape).border(1.dp, colors.outline.copy(alpha = .46f), shape)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                EtaAttachmentMark(Modifier.size(17.dp))
                EtaText(name, Modifier.weight(1f, fill = false), size = 13, maxLines = 2)
            }
        }
    }
}

@Composable
private fun EtaAttachmentThumbnail(bytes: ByteArray) {
    val preview by produceState<ImageBitmap?>(initialValue = null, bytes) {
        value = withContext(Dispatchers.Default) {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            val longest = maxOf(options.outWidth, options.outHeight)
            var sample = 1
            while (longest / sample > 192) sample *= 2
            options.inSampleSize = sample
            options.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
        }
    }
    val image = preview
    Box(Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        if (image == null) EtaAttachmentMark(Modifier.size(24.dp))
        else Image(image, contentDescription = null, Modifier.size(38.dp), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun EtaAttachmentMark(modifier: Modifier) {
    val ink = etaUi.accent
    Canvas(modifier) {
        val stroke = Stroke(width = 1.5.dp.toPx())
        drawRect(ink, Offset(size.width * .22f, size.height * .13f), Size(size.width * .56f, size.height * .74f), style = stroke)
        for (line in listOf(.40f, .58f)) {
            drawLine(ink, Offset(size.width * .35f, size.height * line), Offset(size.width * .65f, size.height * line), stroke.width, StrokeCap.Round)
        }
    }
}
