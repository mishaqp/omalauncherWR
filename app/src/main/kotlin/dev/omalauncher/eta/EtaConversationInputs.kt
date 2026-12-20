package dev.omalauncher.eta

internal fun EtaProfiles.forConversation(profileKey: String?): EtaConfig? =
    if (profileKey == null) active else profiles.firstOrNull { it.conversationKey == profileKey || it.profileKey == profileKey }

internal fun etaRestoredProfile(archived: String?, draft: String?, hasHistory: Boolean): String? =
    when {
        !hasHistory -> draft
        archived.etaRecipient() == null -> archived
        draft.etaRecipient() == archived.etaRecipient() -> draft
        else -> archived
    }

internal fun EtaProfiles.boundConversation(key: String?, hasHistory: Boolean, console: EtaConsoleAgent?): EtaConfig? =
    if (console != null && key == null) null else boundConversation(key, hasHistory)

internal fun EtaProfiles.boundConversation(key: String?, hasHistory: Boolean): EtaConfig? = when {
    key == null && !hasHistory -> active
    key.etaRecipient() == null -> null
    else -> forConversation(key)
}

internal fun etaCheckpointImageRequest(history: List<EtaMessage>): EtaMessage? {
    for (row in history.asReversed()) {
        if (row.role != "user" || row.liveClarification) continue
        if (row.imageAttachmentNames.isNotEmpty()) return row
        if (!row.recoveryContinuation) return null
    }
    return null
}

internal fun etaConsumeSentDraft(sent: EtaDraft, next: EtaDraft): EtaDraft =
    next.copy(
        text = next.text.takeUnless { it == sent.text }.orEmpty(),
        attachments = next.attachments.filter { queued -> sent.attachments.none { it === queued } },
        referenceOverride = next.referenceOverride.takeUnless { it == sent.referenceOverride },
        quote = next.quote.takeUnless { it == sent.quote },
    )

internal fun EtaToolCard.elapsedAt(now: Long?): Long? = durationMs ?: startedAt?.let { start ->
    now?.takeIf { it >= start }?.minus(start)
}

internal fun etaApplyToolUpdate(cards: List<EtaToolCard>, update: EtaToolCard, now: Long? = null): List<EtaToolCard> {
    val index = if (update.toolId != null) cards.indexOfFirst { it.toolId == update.toolId }
        else if (update.status == EtaToolStatus.Running) -1
        else cards.indexOfFirst { it.toolId == null && it.name == update.name && it.status == EtaToolStatus.Running }
    val running = update.status == EtaToolStatus.Running
    if (index < 0) return (cards + if (running) update.copy(startedAt = update.startedAt ?: now) else update)
        .takeLast(ETA_RUN_JOURNAL_CARD_LIMIT)
    val previous = cards[index]
    if (previous.status != EtaToolStatus.Running && update.status == EtaToolStatus.Running) return cards
    return cards.toMutableList().apply {
        set(index, update.copy(
            text = update.text ?: previous.text, category = update.category ?: previous.category,
            startedAt = if (running) previous.startedAt ?: update.startedAt else null,
            durationMs = if (running) null else previous.elapsedAt(now) ?: update.durationMs,
        ))
    }
}
