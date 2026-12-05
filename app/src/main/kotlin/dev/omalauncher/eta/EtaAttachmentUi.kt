package dev.omalauncher.eta

import android.content.ActivityNotFoundException
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.linux.GuestEntry
import dev.omalauncher.widgets.KwgtCaptureTarget

private val imageTypes = arrayOf("image/jpeg", "image/png", "image/webp")
private val textTypes = arrayOf("text/*", "application/json", "application/x-ndjson", "application/xml", "application/yaml",
    "application/x-yaml", "application/toml", "application/javascript", "application/ecmascript", "application/sql",
    "application/x-sh", "application/x-shellscript", "application/x-python-code", "application/octet-stream")

private enum class EtaAttachPage { Menu, Arch, More, Templates, Live, LiveTargets }

@Composable
internal fun EtaAttachmentPicker(
    visible: Boolean,
    startWithCapture: Boolean,
    visionAvailable: Boolean,
    archAvailable: Boolean,
    archDirectory: String,
    captureChoices: List<EtaCaptureChoice>,
    defaultCapture: KwgtCaptureTarget?,
    listArch: suspend (String) -> List<GuestEntry>,
    onPick: (List<Uri>) -> Unit,
    onArch: (String) -> Unit,
    onLiveCapture: (KwgtCaptureTarget, Boolean) -> Unit,
    onTemplate: (String) -> Unit,
    onSaveDraft: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        if (files.isNotEmpty()) onPick(files)
    }
    if (!visible) return
    val colors = etaUi
    val initial = if (startWithCapture) EtaAttachPage.Live else EtaAttachPage.Menu
    var page by remember(initial) { mutableStateOf(initial) }
    var directory by remember(archDirectory) { mutableStateOf(archDirectory) }
    val first = captureChoices.firstOrNull { it.target == defaultCapture } ?: captureChoices.firstOrNull()
    var target by remember(initial, first) { mutableStateOf(first) }
    val back: (() -> Unit)? = when {
        page == initial -> null
        page == EtaAttachPage.Templates -> { { page = EtaAttachPage.More } }
        page == EtaAttachPage.LiveTargets -> { { page = EtaAttachPage.Live } }
        else -> { { page = EtaAttachPage.Menu } }
    }
    val title = stringResource(when (page) {
        EtaAttachPage.Menu -> R.string.eta_chat_attach
        EtaAttachPage.More -> R.string.eta_chat_more
        EtaAttachPage.Arch -> R.string.eta_chat_arch_files
        EtaAttachPage.Templates -> R.string.eta_chat_kwgt_templates
        EtaAttachPage.Live, EtaAttachPage.LiveTargets -> R.string.eta_chat_capture_title
    })
    EtaMobileSheet(title, onClose = onDismiss, onBack = back) {
        val files by produceState<List<GuestEntry>?>(null, page, directory) {
            value = if (page == EtaAttachPage.Arch) listArch(directory) else null
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            when (page) {
                EtaAttachPage.Menu -> {
                    item {
                        EtaActionRow(stringResource(R.string.eta_chat_live_capture), EtaIcon.Frame,
                            enabled = visionAvailable, prominent = true) { page = EtaAttachPage.Live }
                    }
                    item {
                        EtaActionRow(stringResource(R.string.eta_chat_android_files), EtaIcon.File) {
                            try {
                                picker.launch(if (visionAvailable) imageTypes + textTypes else textTypes)
                            } catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, R.string.eta_chat_attach_picker_unavailable, Toast.LENGTH_SHORT).show()
                            }
                            onDismiss()
                        }
                    }
                    item {
                        EtaActionRow(stringResource(R.string.eta_chat_arch_files), EtaIcon.Terminal, enabled = archAvailable) {
                            page = EtaAttachPage.Arch
                        }
                    }
                    item { EtaActionRow(stringResource(R.string.eta_chat_more), EtaIcon.More) { page = EtaAttachPage.More } }
                }
                EtaAttachPage.More -> {
                    item {
                        EtaActionRow(stringResource(R.string.eta_chat_kwgt_templates), EtaIcon.Chat) { page = EtaAttachPage.Templates }
                    }
                    item {
                        EtaActionRow(stringResource(R.string.eta_chat_draft_save), EtaIcon.File) {
                            onSaveDraft()
                            onDismiss()
                        }
                    }
                    item {
                        EtaText(stringResource(R.string.eta_chat_attach_notice), Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                            color = colors.secondary, size = 12)
                    }
                }
                EtaAttachPage.Arch -> {
                    val parent = directory.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
                    item {
                        EtaText(directory, Modifier.padding(horizontal = 4.dp), size = 13, color = colors.secondary, maxLines = 2)
                    }
                    if (directory != "/") item {
                        EtaActionRow(stringResource(R.string.eta_chat_back), EtaIcon.Collapse) { directory = parent }
                    }
                    val entries = files
                    if (entries.isNullOrEmpty()) item {
                        EtaText(stringResource(if (entries == null) R.string.settings_checking else R.string.files_empty_folder),
                            Modifier.padding(4.dp), color = colors.secondary, size = 13)
                    } else items(entries, key = GuestEntry::path) { file ->
                        EtaActionRow(file.name, if (file.isDir) EtaIcon.Menu else EtaIcon.File) {
                            if (file.isDir) directory = file.path else {
                                onArch(file.path)
                                onDismiss()
                            }
                        }
                    }
                }
                EtaAttachPage.Templates -> {
                    items(etaKwgtDraftTemplates, key = { it.first }) { (label, prompt) ->
                        EtaActionRow(stringResource(label), EtaIcon.Chat) {
                            onTemplate(prompt)
                            onDismiss()
                        }
                    }
                }
                EtaAttachPage.Live -> {
                    val current = target
                    if (current != null) {
                        item {
                            EtaActionRow(etaCaptureChoiceTitle(current), EtaIcon.Menu, enabled = captureChoices.size > 1) {
                                page = EtaAttachPage.LiveTargets
                            }
                        }
                        item {
                            EtaActionRow(stringResource(R.string.eta_chat_live_capture_still), EtaIcon.Frame,
                                enabled = visionAvailable, prominent = true) {
                                onDismiss()
                                onLiveCapture(current.target, false)
                            }
                        }
                        item {
                            EtaActionRow(stringResource(R.string.eta_chat_live_capture_series), EtaIcon.Frame, enabled = visionAvailable) {
                                onDismiss()
                                onLiveCapture(current.target, true)
                            }
                        }
                    }
                }
                EtaAttachPage.LiveTargets -> {
                    items(captureChoices, key = { it.target.toString() }) { choice ->
                        EtaPill(etaCaptureChoiceTitle(choice), selected = choice == target, modifier = Modifier.fillMaxWidth()) {
                            target = choice
                            page = EtaAttachPage.Live
                        }
                    }
                }
            }
        }
    }
}

private val etaKwgtDraftTemplates = listOf(
    R.string.eta_chat_template_reference to
        "Analyze the attached reference first. Describe the layout, sizes, typography, and colors. Separate live KWGT data and actions from decoration. Do not edit the current theme yet.",
    R.string.eta_chat_template_inspect to
        "Inspect the selected KWGT widget and its live launcher context. Report the preset format, layers, formulas, globals, touch actions and Flows. Keep the preset unchanged.",
    R.string.eta_chat_template_screen to
        "Build a separate launcher page from my reference. Use live time, weather, battery and media where shown. Preserve other pages. Verify the draft, installed layout and available real-device interactions separately.",
)

@Composable
internal fun EtaAttachmentTray(
    attachments: List<EtaAttachment>, canRemove: Boolean, onRemove: (EtaAttachment) -> Unit,
    modifier: Modifier = Modifier, onAnalyze: ((EtaAttachment.Image) -> Unit)? = null,
) {
    val colors = etaUi
    var opened by remember { mutableStateOf<EtaAttachment.Image?>(null) }
    LazyRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        items(attachments) { attachment ->
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.widthIn(max = if (attachment is EtaAttachment.Image && onAnalyze != null) 280.dp else 245.dp)
                    .background(colors.raised, shape).border(1.dp, colors.outline.copy(alpha = .55f), shape)
                    .padding(start = 7.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (attachment is EtaAttachment.Image) key(attachment.jpeg) {
                    EtaAttachmentThumbnail(attachment, onOpen = { opened = attachment })
                } else EtaAttachmentMark(Modifier.size(24.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    EtaText(attachment.name, size = 13, strong = true, maxLines = 1)
                    EtaText(
                        stringResource(if (attachment is EtaAttachment.Image) R.string.eta_chat_attach_image else R.string.eta_chat_attach_text),
                        color = colors.secondary, size = 12, maxLines = 1,
                    )
                }
                if (attachment is EtaAttachment.Image && onAnalyze != null) {
                    EtaIconButton(EtaIcon.Search, stringResource(R.string.eta_chat_analyze_frame)) { onAnalyze(attachment) }
                }
                EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_attach_remove, attachment.name), canRemove) { onRemove(attachment) }
            }
        }
    }
    opened?.let { image -> EtaImageViewer(image.jpeg, image.name, { decodeEtaImage(image.jpeg, ETA_CAPTURE_IMAGE_EDGE) }) { opened = null } }
}

@Composable
internal fun EtaSentAttachments(
    names: List<String>, images: List<EtaAttachment.Image> = emptyList(), imageNames: List<String> = emptyList(),
) {
    val colors = etaUi
    var opened by remember { mutableStateOf<EtaAttachment.Image?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        for (name in names) {
            val shape = RoundedCornerShape(10.dp)
            Row(
                Modifier.background(colors.raised, shape).border(1.dp, colors.outline.copy(alpha = .46f), shape)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                val image = images.singleOrNull { it.name == name }
                if (image == null && name in imageNames) EtaMark(EtaIcon.Frame, colors.secondary, Modifier.size(17.dp))
                else if (image == null) EtaAttachmentMark(Modifier.size(17.dp))
                else EtaAttachmentThumbnail(image) { opened = image }
                EtaText(name, Modifier.weight(1f, fill = false), size = 13, maxLines = 2)
            }
        }
    }
    opened?.let { image -> EtaImageViewer(image.jpeg, image.name, { decodeEtaImage(image.jpeg, ETA_CAPTURE_IMAGE_EDGE) }) { opened = null } }
}

@Composable
internal fun EtaAttachmentThumbnail(file: EtaAttachment.Image, onOpen: () -> Unit) {
    val preview by produceState<ImageBitmap?>(initialValue = null, file.jpeg) { value = decodeEtaImage(file.jpeg, 192) }
    val action = stringResource(R.string.eta_chat_view_image, file.name)
    val image = preview
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = action, onClick = onOpen),
        contentAlignment = Alignment.Center) {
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
