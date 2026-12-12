package dev.omalauncher.eta

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R

@StringRes
internal fun EtaReviewStage.screenLabel() = when (this) {
    EtaReviewStage.Generate -> R.string.eta_screen_generating
    EtaReviewStage.Render -> R.string.eta_screen_rendering
    EtaReviewStage.Compare -> R.string.eta_screen_comparing
    EtaReviewStage.Repair -> R.string.eta_screen_repairing
}

@StringRes
private fun EtaChatModel.screenBlockedReason() = when {
    !configured -> R.string.eta_chat_select_model
    !supportsImages || requestImageSupport == false -> R.string.eta_request_no_image_support
    consoleAgent != null && !archAvailable -> R.string.eta_console_linux_stopped
    else -> R.string.eta_screen_blocked
}

@Composable
internal fun EtaScreenSheet(model: EtaChatModel, onClose: () -> Unit) {
    val reference = model.designer.reference
    val draft = model.designer.draft
    val stage = model.designer.stage
    val installed = model.designer.installed
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    val gallery = model.designer.isCopy
    fun dismiss() {
        if (model.designer.busy && model.designer.stage == null) return
        if (model.designer.installed != null) model.designer.discard()
        onClose()
    }
    EtaMobileSheet(stringResource(if (gallery) R.string.eta_screen_gallery else R.string.eta_screen_title), onClose = ::dismiss, secure = true) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (installed == null) {
                EtaText(stringResource(if (gallery) R.string.eta_screen_gallery_info else R.string.eta_screen_explain), size = 14, color = etaUi.secondary)
                if (draft == null && stage == null && model.draft.isNotBlank()) {
                    EtaText(model.draft, size = 14, maxLines = 4)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (reference != null) EtaScreenPhoto(reference, stringResource(R.string.eta_screen_original), Modifier.weight(1f))
                if (draft != null) EtaScreenPhoto(draft.preview.image, stringResource(R.string.style_preview), Modifier.weight(1f))
            }
            if (model.designer.failed) {
                val error = if (draft == null) model.designer.problem ?: R.string.eta_screen_failed else R.string.eta_screen_install_failed
                EtaText(stringResource(error), live, size = 14, color = etaUi.danger)
            }
            when {
                stage != null -> {
                    Row(live, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        EtaTypingIndicator()
                        EtaText(stringResource(stage.screenLabel()), size = 14)
                    }
                    EtaPill(stringResource(R.string.eta_run_stop), modifier = Modifier.fillMaxWidth(), icon = EtaIcon.Stop,
                        onClick = model.designer::stop)
                }
                installed != null -> {
                    EtaText(stringResource(R.string.eta_screen_added, installed), live, size = 14, color = etaUi.success)
                    EtaPill(stringResource(R.string.eta_chat_status_ready), enabled = !model.designer.busy,
                        primary = true, modifier = Modifier.fillMaxWidth(), onClick = ::dismiss)
                }
                draft != null -> {
                    if (!gallery) {
                        val check = if (draft.checked) R.string.eta_screen_checked else R.string.eta_screen_unconfirmed
                        EtaText(stringResource(check), live, size = 14, color = if (draft.checked) etaUi.success else etaUi.text)
                    }
                    EtaPill(stringResource(R.string.eta_screen_add), enabled = model.designer.canInstall, primary = true,
                        modifier = Modifier.fillMaxWidth(), icon = EtaIcon.Plus, onClick = model.designer::install)
                    EtaPill(stringResource(R.string.eta_screen_discard), enabled = model.canChooseOptions,
                        modifier = Modifier.fillMaxWidth(), onClick = model.designer::discard)
                }
                else -> {
                    if (!model.designer.canGenerate) {
                        EtaText(stringResource(model.screenBlockedReason()), size = 14, color = etaUi.secondary)
                    }
                    EtaPill(stringResource(R.string.eta_workshop_generate), enabled = model.designer.canGenerate, primary = true,
                        modifier = Modifier.fillMaxWidth(), onClick = model.designer::generate)
                    if (model.designer.failed) {
                        EtaPill(stringResource(R.string.link_close), modifier = Modifier.fillMaxWidth()) {
                            model.designer.discard()
                            onClose()
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EtaScreenPhoto(photo: EtaAttachment.Image, label: String, modifier: Modifier) {
    var open by remember(photo.jpeg) { mutableStateOf(false) }
    val image by key(photo.jpeg) { produceState<ImageBitmap?>(null) { value = decodeEtaImage(photo, 640) } }
    val action = stringResource(R.string.eta_chat_view_image, photo.name)
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(etaUi.raised)
            .clickable(role = Role.Button, onClickLabel = action) { open = true }.padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(192.dp), contentAlignment = Alignment.Center) {
            val bitmap = image
            if (bitmap == null) EtaText(photo.name, size = 12, maxLines = 3)
            else Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        EtaText(label, size = 13, color = etaUi.secondary)
    }
    if (open) EtaAttachmentImageViewer(photo) { open = false }
}
