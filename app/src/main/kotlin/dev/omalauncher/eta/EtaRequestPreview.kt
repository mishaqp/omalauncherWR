package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@Composable
internal fun EtaRequestPreview(model: EtaChatModel, onClose: () -> Unit) {
    val colors = etaUi
    val console = model.consoleAgent
    val options = model.consoleSettings
    val profile = model.config
    val files = model.nextRequestFiles
    val previous = remember(model.messages, model.referenceImages) { etaPastFiles(model.messages, model.referenceImages) }
    val references = remember(model.referenceImages) { model.referenceImages.associateBy(EtaAttachment.Image::name) }
    val imageIncluded = files.items.any { it is EtaAttachment.Image }
    val issue = model.requestFilesNotice(files)
    val canEditImages = model.canEditAttachments && model.canAttachImages
    val canRefreshOptions = model.canChooseOptions && model.archAvailable
    var opened by remember { mutableStateOf<EtaAttachment.Image?>(null) }
    val owner = etaPersonalOwner(model)
    val desk = etaPersonalDesktop(model.runtime)
    var notes by remember(model.sessionId, model.projectWorkspace, owner, desk, model.accessMode) { mutableStateOf<String?>(null) }
    var showNotes by remember { mutableStateOf(false) }
    var showBrief by remember { mutableStateOf(false) }
    LaunchedEffect(model.sessionId, model.projectWorkspace, owner, desk, model.accessMode) {
        try {
            notes = model.loadPersonalNotes().takeIf(String::isNotBlank)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            notes = null
        }
    }
    LaunchedEffect(console, options.model, canRefreshOptions) {
        if (console != null && canRefreshOptions) model.refreshConsoleOptions(options.model)
    }
    EtaMobileSheet(stringResource(R.string.eta_request_preview), onClose = onClose, secure = true) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (console != null) {
                        EtaText(stringResource(console.title), size = 14, color = colors.secondary)
                        EtaText(options.model ?: model.consoleDefaultModel ?: stringResource(
                            if (model.consoleOptionsLoading) R.string.settings_checking else R.string.eta_console_cli_defaults),
                            size = 17, strong = true)
                    } else if (profile != null) {
                        EtaText(profile.provider.label, size = 14, color = colors.secondary)
                        EtaText(profile.modelLabel, size = 17, strong = true)
                        if (profile.modelLabel != profile.model) EtaText(profile.model, size = 13, color = colors.secondary)
                    } else {
                        EtaText(stringResource(R.string.eta_chat_select_model), size = 17, strong = true)
                    }
                }
            }
            item { EtaTaskUsage(model, preview = true) }
            model.contextBrief?.let { brief ->
                item {
                    EtaActionRow(stringResource(R.string.eta_context_brief), EtaIcon.Chat) { showBrief = !showBrief }
                    if (showBrief) EtaText(brief, Modifier.padding(8.dp), size = 14)
                }
            }
            notes?.let { memory ->
                item {
                    EtaActionRow(stringResource(R.string.eta_project_memory), EtaIcon.Star, detail = model.projectWorkspace) {
                        showNotes = !showNotes
                    }
                    if (showNotes) EtaText(memory, Modifier.padding(8.dp), size = 14)
                }
            }
            item { EtaSkillsPreview(model) }
            item { EtaRequestHeading(R.string.eta_request_send_files) }
            if (model.running) item { EtaText(stringResource(R.string.eta_chat_next_draft), size = 13, color = colors.secondary) }
            if (model.importingAttachment) item { EtaText(stringResource(R.string.eta_chat_attach_importing), size = 13, color = colors.secondary) }
            if (files.items.isEmpty()) item {
                EtaText(stringResource(R.string.eta_request_no_files), size = 14, color = colors.secondary)
            }
            itemsIndexed(files.items) { index, file ->
                val type = if (file is EtaAttachment.Image) R.string.eta_chat_attach_image else R.string.eta_chat_attach_text
                val saved = files.includesReference && index >= model.attachments.size
                EtaRequestFileRow(file.name, stringResource(if (saved) R.string.eta_request_reused_image else type),
                    image = file as? EtaAttachment.Image, onOpen = { opened = it })
            }
            if (imageIncluded && model.localImageAnalysis) item {
                EtaText(stringResource(R.string.eta_visual_local), size = 13, color = colors.secondary)
            }
            if (issue != null || imageIncluded && model.requestImageSupport == null && model.configured) item {
                val label = issue ?: R.string.eta_request_vision_unverified
                EtaText(stringResource(label), size = 13, color = if (issue == null) colors.secondary else colors.danger)
            }
            if (previous.namesOnly.isNotEmpty()) {
                item { EtaRequestHeading(R.string.eta_request_history_names) }
                items(previous.namesOnly) { name -> EtaRequestFileRow(name) }
            }
            if (previous.savedImages.isNotEmpty()) {
                item { EtaRequestHeading(R.string.eta_request_history_images) }
                items(previous.savedImages) { name ->
                    EtaRequestFileRow(name, savedImage = true, image = references[name], onOpen = { opened = it })
                }
            }
        }
    }
    opened?.let { image ->
        EtaAttachmentImageViewer(
            image,
            actionLabel = stringResource(R.string.eta_chat_attach_again),
            onAction = if (canEditImages && files.items.none { it === image }) ({ opened = null; model.reattachImage(image) }) else null,
            onCrop = (model::addImageCrop).takeIf { canEditImages },
            onMark = (model::addImageMarkup).takeIf { canEditImages },
        ) { opened = null }
    }
}

@Composable
private fun EtaRequestHeading(label: Int) {
    EtaText(stringResource(label), Modifier.padding(top = 9.dp, bottom = 2.dp).semantics { heading() },
        size = 14, strong = true)
}

@Composable
private fun EtaRequestFileRow(
    name: String, kind: String? = null, savedImage: Boolean = false, image: EtaAttachment.Image? = null,
    onOpen: ((EtaAttachment.Image) -> Unit)? = null,
) {
    val colors = etaUi
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (image != null && onOpen != null) EtaAttachmentThumbnail(image) { onOpen(image) }
        else EtaMark(if (savedImage) EtaIcon.Frame else EtaIcon.File, colors.secondary, Modifier.size(19.dp))
        Column(Modifier.weight(1f)) {
            EtaText(name, size = 14, maxLines = 2)
            kind?.let { EtaText(it, size = 12, color = colors.secondary, maxLines = 1) }
        }
    }
}
