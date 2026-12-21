package dev.omalauncher.eta

internal fun EtaChatModel.changeAccess() = EtaChangeAccess(
    projectWorkspace, EtaPrivacy.load(runtime.context, privacyKey()), credentials, archAvailable,
    writable = !running && !loading && accessSelection.allowsSending && accessMode != EtaAccessMode.ReadOnly,
)

internal fun EtaChatModel.canReviewChanges(entry: EtaFileUndoEntry): Boolean =
    entry.ownedBy(::ownsFileTask) && changeAccess().mayRead(entry)

internal fun EtaChatModel.canRestoreVersion(entry: EtaFileUndoEntry): Boolean =
    entry.available && entry.ownedBy(::ownsFileTask) && changeAccess().mayWrite(entry)

internal fun EtaChatModel.canUndoChanges(entries: List<EtaFileUndoEntry>): Boolean {
    val request = entries.firstOrNull()?.requestId ?: return false
    val current = changeAccess()
    return ownsFileTask(request) && entries.all {
        it.requestId == request && it.currentRequestId == request && it.canUndoInGroup && current.mayWrite(it)
    }
}
