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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import kotlinx.coroutines.CancellationException

private val imageTypes = arrayOf("image/jpeg", "image/png", "image/webp")
private val textTypes = arrayOf("text/*", "application/json", "application/x-ndjson", "application/xml", "application/yaml",
    "application/x-yaml", "application/toml", "application/javascript", "application/ecmascript", "application/sql",
    "application/x-sh", "application/x-shellscript", "application/x-python-code", "application/octet-stream")

private enum class EtaAttachPage { Menu, Arch, Archive, More }

@Composable
internal fun EtaAttachmentPicker(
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
    var query by remember(sessionId, page, directory) { mutableStateOf("") }
    val parent = directory.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
    if (page == EtaAttachPage.Archive && archiveDocuments != null && onArchivePage != null) {
        EtaArchiveReader(sessionId, archiveDocuments, onArchivePage, onBack = { page = EtaAttachPage.Menu },
            onClose = { page = EtaAttachPage.Menu; onDismiss() })
        return
    }
    val back: (() -> Unit)? = when {
        page == initial -> null
        page == EtaAttachPage.Arch && query.isNotEmpty() -> { { query = "" } }
        page == EtaAttachPage.Arch && directory != archDirectory && directory != "/" -> { { directory = parent } }
        else -> { { page = EtaAttachPage.Menu } }
    }
    val title = stringResource(when (page) {
        EtaAttachPage.Menu -> R.string.eta_chat_attach
        EtaAttachPage.More -> R.string.eta_chat_more
        EtaAttachPage.Arch -> R.string.eta_chat_arch_files
        EtaAttachPage.Archive -> R.string.eta_archive_title
    })
    EtaMobileSheet(title, onClose = onDismiss, onBack = back) {
        var retry by remember(sessionId, page, directory) { mutableIntStateOf(0) }
        val listing by key(sessionId, page, directory, archAvailable, retry) {
            produceState<Result<List<GuestEntry>>?>(null) {
                if (page != EtaAttachPage.Arch || !archAvailable) return@produceState
                value = try {
                    Result.success(listArch(directory))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
        }
        val files = listing?.getOrNull()
        val entries = if (files == null || query.isBlank()) files else key(query) {
            produceState<List<GuestEntry>?>(null, files) { value = etaFilterArchAttachments(files, query) }.value
        }
        val state = key(sessionId, page, directory) { rememberLazyListState() }
        LaunchedEffect(query) { state.scrollToItem(0) }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            state = state,
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            when (page) {
                EtaAttachPage.Menu -> {
                    if (localAnalysis) item {
                        EtaText(stringResource(R.string.eta_visual_local), Modifier.padding(horizontal = 4.dp),
                            size = 13, color = colors.secondary)
                    }
                    item {
                        EtaActionRow(stringResource(R.string.eta_chat_live_capture), EtaIcon.Frame,
                            enabled = visionAvailable && onLiveCapture != null, prominent = true) { onDismiss(); onLiveCapture?.invoke() }
                    }
                    item {
                        EtaActionRow(stringResource(R.string.eta_chat_android_files), EtaIcon.File, enabled = pickerSessionId == null) {
                            pickerSessionId = sessionId
                            try {
                                picker.launch(if (visionAvailable) imageTypes + textTypes else textTypes)
                            } catch (_: ActivityNotFoundException) {
                                pickerSessionId = null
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
                    if (archiveDocuments != null && onArchivePage != null) item {
                        EtaActionRow(stringResource(R.string.eta_archive_title), EtaIcon.File) { page = EtaAttachPage.Archive }
                    }
                    item { EtaActionRow(stringResource(R.string.eta_chat_more), EtaIcon.More) { page = EtaAttachPage.More } }
                }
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
                    item {
                        EtaText(directory, Modifier.padding(horizontal = 4.dp), size = 13, color = colors.secondary, maxLines = 2)
                    }
                    if (files != null && files.size > 8) item {
                        EtaField(query, { query = it.etaTextPrefix(128) }, stringResource(R.string.files_filter_hint), icon = EtaIcon.Search)
                    }
                    if (directory != "/") item {
                        EtaActionRow(stringResource(R.string.eta_chat_back), EtaIcon.Collapse, detail = parent) { directory = parent }
                    }
                    if (entries.isNullOrEmpty()) item {
                        val status = when {
                            !archAvailable -> R.string.eta_chat_arch_disconnected
                            listing?.exceptionOrNull() is IllegalArgumentException -> R.string.eta_workspace_missing
                            listing?.isFailure == true -> R.string.eta_chat_progress_failed
                            entries == null -> R.string.settings_checking
                            query.isNotBlank() -> R.string.files_no_matches
                            else -> R.string.files_empty_folder
                        }
                        EtaText(stringResource(status), Modifier.padding(4.dp), color = colors.secondary, size = 13)
                        if (listing?.isFailure == true) EtaPill(stringResource(R.string.settings_retry)) { retry++ }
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
    var opened by remember { mutableStateOf<EtaAttachment.Image?>(null) }
    var reading by remember(attachments) { mutableStateOf<EtaAttachment.Text?>(null) }
    reading?.let { text -> EtaTextFileReader(text.name, text, { reading = null }) { text.content } }
    LazyRow(
        modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        items(attachments) { attachment ->
            val shape = RoundedCornerShape(11.dp)
            Row(
                Modifier.widthIn(max = 190.dp).clip(shape).background(colors.raised).border(1.dp, colors.outline.copy(alpha = .55f), shape)
                    .padding(start = 4.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (attachment is EtaAttachment.Image) key(attachment.jpeg) {
                    EtaAttachmentThumbnail(attachment, onOpen = { opened = attachment })
                }
                val open = if (attachment is EtaAttachment.Text) Modifier.clickable(role = Role.Button,
                    onClickLabel = stringResource(R.string.eta_file_read)) { reading = attachment } else Modifier
                Row(Modifier.weight(1f, fill = false).then(open).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (attachment is EtaAttachment.Text) EtaAttachmentMark(Modifier.size(24.dp))
                    Column(Modifier.weight(1f, fill = false)) {
                        EtaText(attachment.name, size = 13, strong = true, maxLines = 1)
                        EtaText(stringResource(if (attachment is EtaAttachment.Image) R.string.eta_chat_attach_image else R.string.eta_file_read),
                            color = colors.secondary, size = 12, maxLines = 1)
                    }
                }
                EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_attach_remove, attachment.name), canRemove) { onRemove(attachment) }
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
            val shape = RoundedCornerShape(10.dp)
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
                Modifier.clip(shape).background(colors.raised).border(1.dp, colors.outline.copy(alpha = .46f), shape)
                    .then(tap).heightIn(min = if (image == null && file == null) 28.dp else 48.dp)
                    .padding(start = if (image == null) 8.dp else 4.dp, end = 8.dp, top = 3.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (image == null && name in imageNames) EtaMark(EtaIcon.Frame, colors.secondary, Modifier.size(17.dp))
                else if (image == null) EtaAttachmentMark(Modifier.size(17.dp))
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
