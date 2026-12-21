package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal fun etaApiCheckpoint(rows: List<EtaMessage>, redact: (String) -> String): JSONObject? {
    val request = etaInterruptedRequest(rows) ?: return null
    return JSONObject().put("request", redact(request.savedRequestText()))
        .put("clarifications", JSONArray(etaInterruptedClarifications(rows).map(redact)))
}

internal data class EtaOutgoingFiles(val items: List<EtaAttachment>, val includesReference: Boolean)

internal fun EtaDraft.forSavedResume(): EtaDraft =
    if (quote == null && (text.isBlank() || etaReferenceContinuation(text))) this
    else EtaDraft(referenceOverride = false)

internal fun etaDraftFiles(
    draft: EtaDraft, history: List<EtaMessage>, references: List<EtaAttachment.Image>,
    interrupted: Boolean, canAttachImages: Boolean,
): EtaOutgoingFiles {
    val pending = draft.attachments
    if (!canAttachImages || references.isEmpty() || pending.any { it is EtaAttachment.Image } || draft.referenceOverride == false) {
        return EtaOutgoingFiles(pending, false)
    }
    val rows = etaContextWindow(history).rows
    val reuse = when {
        draft.referenceOverride == true -> true
        references.any { it.privacySource() != null } -> false
        interrupted && (draft.text.isBlank() || etaReferenceContinuation(draft.text)) ->
            pending.isEmpty() && etaCheckpointReference(rows, references)
        else -> etaShouldReuseImage(draft.text, rows.lastOrNull { it.role == "user" && !it.liveClarification }, references, null)
    }
    return etaOutgoingFiles(pending, references, reuse)
}

internal fun etaOutgoingFiles(
    pending: List<EtaAttachment>, reference: List<EtaAttachment.Image>, reuseReference: Boolean,
    review: EtaAttachment.Image? = null,
): EtaOutgoingFiles = when {
    review != null -> EtaOutgoingFiles(listOf(review), false)
    reuseReference && reference.isNotEmpty() -> EtaOutgoingFiles(pending + reference, true)
    else -> EtaOutgoingFiles(pending, false)
}

internal data class EtaPastFiles(val namesOnly: List<String>, val savedImages: List<String>)

internal fun etaPastFiles(messages: List<EtaMessage>, recentImages: List<EtaAttachment.Image>): EtaPastFiles {
    val lastImage = messages.lastOrNull { it.role == "user" && it.imageAttachmentNames.isNotEmpty() }
    val recentNames = recentImages.map(EtaAttachment.Image::name)
    val names = linkedSetOf<String>()
    val saved = linkedSetOf<String>()
    for (message in messages.asReversed()) {
        if (message.role != "user") continue
        val hasImages = message.imageSetId != null ||
            message === lastImage && message.imageAttachmentNames == recentNames
        val imageNames = if (hasImages) message.imageAttachmentNames.toSet() else emptySet()
        for (name in message.attachmentNames) {
            if (name in imageNames) saved.add(name) else names.add(name)
        }
    }
    return EtaPastFiles(names.toList(), saved.toList())
}

internal fun etaCropAttachments(pending: List<EtaAttachment>, source: EtaAttachment.Image): List<EtaAttachment>? {
    val images = pending.filterIsInstance<EtaAttachment.Image>()
    if (images.size > 1) return null
    val image = images.singleOrNull()
    if (image != null && (image.name != source.name || !image.jpeg.contentEquals(source.jpeg))) return null
    val withOriginal = if (image == null) pending + source else pending
    return withOriginal.takeIf { it.size < ETA_ATTACHMENT_COUNT }
}

internal fun etaMarkupSlot(pending: List<EtaAttachment>, source: EtaAttachment.Image): Int? {
    val index = pending.indexOfFirst { it === source }
    if (index >= 0) return index
    if (pending.size >= ETA_ATTACHMENT_COUNT || pending.count { it is EtaAttachment.Image } >= ETA_ATTACHMENT_IMAGE_COUNT) return null
    return pending.size
}
