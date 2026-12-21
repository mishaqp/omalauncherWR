package dev.omalauncher.eta

import android.content.ActivityNotFoundException
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.omalauncher.R
import dev.omalauncher.linux.GuestEntry

private val imageTypes = arrayOf("image/jpeg", "image/png", "image/webp")
private val textTypes = arrayOf("text/*", "application/json", "application/x-ndjson", "application/xml", "application/yaml",
    "application/x-yaml", "application/toml", "application/javascript", "application/ecmascript", "application/sql",
    "application/x-sh", "application/x-shellscript", "application/x-python-code", "application/octet-stream")

internal class EtaAttachmentPosition(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
        val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        val left = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left + gap else anchorBounds.right - popupContentSize.width - gap
        return IntOffset(left.coerceIn(0, maxX), (anchorBounds.top - popupContentSize.height - gap / 3).coerceIn(0, maxY))
    }
}

private enum class EtaAttachPage { Menu, Arch, Archive, More }

@Composable
internal fun EtaChatAttachments(
    model: EtaChatModel,
    visible: Boolean,
    onLiveCapture: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    EtaAttachmentPicker(
        visible = visible && model.canEditAttachments,
        sessionId = model.sessionId,
        visionAvailable = model.canAttachImages,
        localAnalysis = model.localImageAnalysis,
        archAvailable = model.archAvailable,
        archDirectory = model.workspace ?: EtaWorkspace.HOME,
        listArch = model::listArchAttachments,
        onPick = { if (model.canEditAttachments) model.addAttachments(it) },
        onArch = model::addArchAttachment,
        onLiveCapture = onLiveCapture.takeIf { model.canEditAttachments && model.pendingCapture == null },
        onSaveDraft = model::saveDraft,
        onInspectRecent = model.reviewCandidate?.takeIf { model.canAnalyzeFrame }?.let { image -> { model.analyzeFrame(image) } },
        onForgetRecent = (model::forgetReference).takeIf { model.canChooseOptions && model.referenceImages.isNotEmpty() },
        onDismiss = onDismiss,
        archiveDocuments = model.archiveDocuments,
        onArchivePage = model::attachArchivePage,
    )
}

@Composable
private fun EtaAttachmentPicker(
    visible: Boolean,
    sessionId: String,
    visionAvailable: Boolean,
    localAnalysis: Boolean,
    archAvailable: Boolean,
    archDirectory: String,
    listArch: suspend (String) -> List<GuestEntry>,
    onPick: (List<Uri>) -> Unit,
    onArch: (String) -> Unit,
    onLiveCapture: (() -> Unit)?,
    onSaveDraft: () -> Unit,
    onInspectRecent: (() -> Unit)?,
    onForgetRecent: (() -> Unit)?,
    onDismiss: () -> Unit,
    archiveDocuments: EtaArchiveDocuments? = null,
    onArchivePage: (suspend (EtaAttachment.Text) -> Boolean)? = null,
) {
    val context = LocalContext.current
    var pickerSessionId by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        val receive = onPick.takeIf { pickerSessionId == sessionId }
        pickerSessionId = null
        if (files.isNotEmpty()) receive?.invoke(files)
    }
    if (!visible) return
    val colors = etaUi
    val initial = EtaAttachPage.Menu
    var page by rememberSaveable(sessionId) { mutableStateOf(initial) }
    var directory by remember(sessionId, archDirectory) { mutableStateOf(archDirectory) }
    if (page == EtaAttachPage.Menu) {
        fun pick(types: Array<String>) {
            if (pickerSessionId != null) return
            pickerSessionId = sessionId
            try {
                picker.launch(types)
            } catch (_: ActivityNotFoundException) {
                pickerSessionId = null
                Toast.makeText(context, R.string.eta_chat_attach_picker_unavailable, Toast.LENGTH_SHORT).show()
            }
            onDismiss()
        }
        val gap = with(LocalDensity.current) { 10.dp.roundToPx() }
        val position = remember(gap) { EtaAttachmentPosition(gap) }
        Popup(position, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
            val shape = RoundedCornerShape(20.dp)
            LazyColumn(Modifier.width(216.dp).heightIn(max = 374.dp).testTag("eta_attach_menu").clip(shape)
                .background(colors.raised).border(.5.dp, colors.outline.copy(alpha = .7f), shape),
                contentPadding = PaddingValues(5.dp)) {
                if (localAnalysis) item {
                    EtaText(stringResource(R.string.eta_visual_local), Modifier.padding(10.dp), size = 12, color = colors.secondary)
                }
                if (visionAvailable) item {
                    EtaChatMoreRow(R.string.eta_chat_attach_image, EtaIcon.Frame,
                        enabled = pickerSessionId == null, tag = "eta_attach_image") { pick(imageTypes) }
                }
                item {
                    EtaChatMoreRow(R.string.eta_chat_android_files, EtaIcon.File,
                        enabled = pickerSessionId == null, tag = "eta_attach_document") {
                        pick(if (visionAvailable) imageTypes + textTypes else textTypes)
                    }
                }
                if (archAvailable) item {
                    EtaChatMoreRow(R.string.eta_chat_arch_files, EtaIcon.Terminal, tag = "eta_attach_arch") { page = EtaAttachPage.Arch }
                }
                if (visionAvailable && onLiveCapture != null) item {
                    EtaChatMoreRow(R.string.eta_chat_live_capture, EtaIcon.Crop, tag = "eta_attach_capture") {
                        onDismiss()
                        onLiveCapture()
                    }
                }
                if (archiveDocuments != null && onArchivePage != null) item {
                    EtaChatMoreRow(R.string.eta_archive_title, EtaIcon.Menu) { page = EtaAttachPage.Archive }
                }
                item { EtaChatMoreRow(R.string.eta_chat_more, EtaIcon.More) { page = EtaAttachPage.More } }
            }
        }
        return
    }
    if (page == EtaAttachPage.Archive && archiveDocuments != null && onArchivePage != null) {
        EtaArchiveReader(sessionId, archiveDocuments, onArchivePage, onBack = { page = EtaAttachPage.Menu },
            onClose = { page = EtaAttachPage.Menu; onDismiss() })
        return
    }
    val back: (() -> Unit)? = when {
        page == initial -> null
        else -> { { page = EtaAttachPage.Menu } }
    }
    val title = stringResource(when (page) {
        EtaAttachPage.Menu -> R.string.eta_chat_attach
        EtaAttachPage.More -> R.string.eta_chat_more
        EtaAttachPage.Arch -> R.string.eta_chat_arch_files
        EtaAttachPage.Archive -> R.string.eta_archive_title
    })
    EtaMobileSheet(title, onClose = onDismiss, onBack = back) {
        val files by key(sessionId, page, directory) {
            produceState<List<GuestEntry>?>(null) {
                if (page == EtaAttachPage.Arch) value = listArch(directory)
            }
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            state = key(sessionId, page, directory) { rememberLazyListState() },
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            when (page) {
                EtaAttachPage.Menu -> Unit
                EtaAttachPage.More -> {
                    if (onInspectRecent != null) item {
                        EtaActionRow(stringResource(R.string.eta_chat_analyze_frame), EtaIcon.Search) {
                            onDismiss()
                            onInspectRecent()
                        }
                    }
                    if (onForgetRecent != null) item {
                        EtaActionRow(stringResource(R.string.eta_chat_reference_clear), EtaIcon.Trash) {
                            onDismiss()
                            onForgetRecent()
                        }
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
                EtaAttachPage.Archive -> Unit
            }
        }
    }
}

@Composable
internal fun EtaAttachmentTray(
    attachments: List<EtaAttachment>, canRemove: Boolean, onRemove: (EtaAttachment) -> Unit,
    modifier: Modifier = Modifier, onAnalyze: ((EtaAttachment.Image) -> Unit)? = null,
    onCrop: ((EtaAttachment.Image, EtaImageRegion) -> Int?)? = null,
    onMark: ((EtaAttachment.Image, List<EtaImageStroke>) -> Int?)? = null,
) {
    val colors = etaUi
    var opened by remember(attachments) { mutableStateOf<EtaAttachment.Image?>(null) }
    var reading by remember(attachments) { mutableStateOf<EtaAttachment.Text?>(null) }
    reading?.let { text -> EtaTextFileReader(text.name, text, { reading = null }) { text.content } }
    LazyRow(
        modifier.fillMaxWidth().testTag("eta_attachment_tray"),
        contentPadding = PaddingValues(start = 5.dp, end = 5.dp, top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(attachments) { attachment ->
            val shape = RoundedCornerShape(15.dp)
            val image = attachment as? EtaAttachment.Image
            val label = if (image == null) stringResource(R.string.eta_file_read)
                else stringResource(R.string.eta_chat_view_image, attachment.name)
            Row(
                Modifier.widthIn(max = if (attachments.size == 1) 254.dp else 196.dp).clip(shape).background(colors.surface)
                    .border(.5.dp, colors.outline.copy(alpha = .7f), shape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f, fill = false).heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClickLabel = label) {
                            when (attachment) {
                                is EtaAttachment.Image -> opened = attachment
                                is EtaAttachment.Text -> reading = attachment
                            }
                        }
                        .padding(start = if (image == null) 10.dp else 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (image != null) key(image.jpeg) { EtaAttachmentThumbnail(image) }
                    else EtaMark(EtaIcon.File, colors.secondary, Modifier.size(18.dp))
                    BasicText(attachment.name, Modifier.weight(1f, fill = false),
                        style = TextStyle(color = colors.text, fontSize = 13.sp, lineHeight = 18.sp),
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
                EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_attach_remove, attachment.name), canRemove) {
                    onRemove(attachment)
                }
            }
        }
    }
    opened?.let { image ->
        EtaAttachmentImageViewer(
            image,
            actionLabel = stringResource(R.string.eta_chat_analyze_short),
            onAction = onAnalyze?.let { analyze -> { opened = null; analyze(image) } },
            onCrop = onCrop,
            onMark = onMark,
        ) { opened = null }
    }
}

@Composable
internal fun EtaSentAttachments(
    names: List<String>, images: List<EtaAttachment.Image> = emptyList(), imageNames: List<String> = emptyList(),
    onReattach: ((EtaAttachment.Image) -> Unit)? = null,
    onCrop: ((EtaAttachment.Image, EtaImageRegion) -> Int?)? = null,
    onMark: ((EtaAttachment.Image, List<EtaImageStroke>) -> Int?)? = null,
    files: List<EtaChatFile> = emptyList(),
    onRead: ((EtaArtifact) -> Unit)? = null,
) {
    val colors = etaUi
    var opened by remember { mutableStateOf<EtaAttachment.Image?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        val available = images.toMutableList()
        for ((slot, name) in names.withIndex()) {
            val shape = RoundedCornerShape(14.dp)
            val image = available.indexOfFirst { it.name == name }.takeIf { it >= 0 }?.let(available::removeAt)
            val file = files.singleOrNull { it.slot == slot && it.artifact.label == name }?.artifact
            val tap = when {
                file != null && onRead != null -> Modifier.clickable(role = Role.Button,
                    onClickLabel = stringResource(R.string.eta_file_read)) { onRead(file) }
                image != null -> Modifier.clickable(role = Role.Button,
                    onClickLabel = stringResource(R.string.eta_chat_view_image, name)) { opened = image }
                else -> Modifier
            }
            Row(
                Modifier.clip(shape).background(colors.surface).border(.5.dp, colors.outline.copy(alpha = .65f), shape)
                    .then(tap).heightIn(min = if (image == null && file == null) 28.dp else 48.dp)
                    .padding(start = if (image == null) 8.dp else 4.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (image == null && name in imageNames) EtaMark(EtaIcon.Frame, colors.secondary, Modifier.size(17.dp))
                else if (image == null) EtaMark(EtaIcon.File, colors.secondary, Modifier.size(18.dp))
                else key(image.jpeg) { EtaAttachmentThumbnail(image) }
                EtaText(name, Modifier.weight(1f, fill = false), size = 13, maxLines = 2)
                if (file != null) EtaMark(EtaIcon.Expand, colors.secondary, Modifier.size(14.dp))
            }
        }
    }
    opened?.let { image ->
        EtaAttachmentImageViewer(
            image,
            actionLabel = stringResource(R.string.eta_chat_attach_again),
            onAction = onReattach?.let { reattach -> { opened = null; reattach(image) } },
            onCrop = onCrop,
            onMark = onMark,
        ) { opened = null }
    }
}

@Composable
internal fun EtaAttachmentImageViewer(
    image: EtaAttachment.Image,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onCrop: ((EtaAttachment.Image, EtaImageRegion) -> Int?)? = null,
    onMark: ((EtaAttachment.Image, List<EtaImageStroke>) -> Int?)? = null,
    onClose: () -> Unit,
) {
    EtaImageViewer(
        image, image.name, { decodeEtaImage(image, ETA_CAPTURE_IMAGE_EDGE) },
        actionLabel = actionLabel, onAction = onAction,
        onCrop = onCrop?.let { crop -> { region -> crop(image, region) } },
        onMark = onMark?.let { mark -> { strokes -> mark(image, strokes) } },
        onClose = onClose,
    )
}

@Composable
internal fun EtaAttachmentThumbnail(file: EtaAttachment.Image, onOpen: (() -> Unit)? = null) {
    val preview by produceState<ImageBitmap?>(initialValue = null, file.jpeg) { value = decodeEtaImage(file.jpeg, 192) }
    val action = stringResource(R.string.eta_chat_view_image, file.name)
    val image = preview
    val tap = if (onOpen == null) Modifier else Modifier.clickable(role = Role.Button, onClickLabel = action, onClick = onOpen)
    Box(Modifier.size(if (onOpen == null) 38.dp else 48.dp).clip(RoundedCornerShape(8.dp)).then(tap),
        contentAlignment = Alignment.Center) {
        if (image == null) EtaMark(EtaIcon.Frame, etaUi.secondary, Modifier.size(22.dp))
        else Image(image, contentDescription = null, Modifier.size(38.dp), contentScale = ContentScale.Crop)
    }
}
