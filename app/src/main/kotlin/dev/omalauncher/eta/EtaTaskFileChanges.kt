package dev.omalauncher.eta

internal enum class EtaFileOperation { Created, Changed, Deleted, Reported }

internal data class EtaTaskFileChange(
    val requestId: String,
    val path: String,
    val operation: EtaFileOperation,
    val snapshot: EtaFileUndoEntry? = null,
    val state: EtaRecoveryFileState? = null,
)

internal fun etaOwnsFileTask(messages: List<EtaMessage>, requestId: String, console: EtaConsoleAgent?, profileKey: String?): Boolean {
    val requests = messages.filter { it.role == "user" && !it.liveClarification && it.requestId == requestId }
    val owner = profileKey.etaRecipient()
    return requests.isNotEmpty() && requests.all { request ->
        val local = request.providerProfileKey == null && request.providerOrigin == null
        when {
            console != null -> local
            owner == null -> false
            local -> request.artifactTurnId == requestId
            else -> request.providerProfileKey.etaRecipient() == owner
        }
    }
}

private const val widgetPrefix = "${EtaWorkspace.WIDGETS}/"
private val EtaFileUndoEntry.guestPath get() = if (projectFile) name else widgetPrefix + name

internal data class EtaChangeAccess(
    val workspace: String,
    val policy: EtaPrivacyPolicy,
    val credentials: List<EtaConfig>,
    val linuxRunning: Boolean,
    val writable: Boolean,
) {
    fun permits(path: String): Boolean {
        if (credentials.any { it.hasSecretIn(path) } || "[redacted]" in path) return false
        if (path.startsWith(widgetPrefix)) {
            val name = path.removePrefix(widgetPrefix)
            return EtaOwlFiles.validName(name) && name !in EtaOwlFiles.LAUNCHER_SOURCES && policy.allowed("owl_read")
        }
        return etaReviewablePath(path) && etaRecoveryGuestPath(path, workspace) == path && policy.allowed("arch_read_file")
    }

    fun mayRead(entry: EtaFileUndoEntry): Boolean = permits(entry.guestPath) && credentials.none { config ->
        config.hasSecretIn(entry.before.orEmpty()) || config.hasSecretIn(entry.after) || config.hasSecretIn(entry.currentSource.orEmpty())
    }

    fun mayWrite(entry: EtaFileUndoEntry): Boolean = writable && mayRead(entry) &&
        if (entry.projectFile) linuxRunning && policy.allowed("arch_write_file") else policy.allowed("owl_write")
}

internal fun etaObservedChanges(
    messages: List<EtaMessage>,
    entries: List<EtaFileUndoEntry>,
    checks: List<EtaRecoveryCheck>,
    access: EtaChangeAccess,
): List<EtaTaskFileChange> {
    val byTask = linkedMapOf<String, MutableMap<String, EtaTaskFileChange>>()
    for (row in etaTimelineRows(messages)) {
        val message = messages[row.messageIndex]
        val id = message.requestId ?: continue
        if (message.role != "user" || message.liveClarification) continue
        val files = byTask.getOrPut(id) { linkedMapOf() }
        fun report(raw: String, operation: EtaFileOperation) {
            val path = etaRecoveryGuestPath(raw, access.workspace) ?: return
            if (!access.permits(path)) return
            val previous = files[path]?.operation
            val kind = when {
                operation == EtaFileOperation.Changed && previous == EtaFileOperation.Created -> EtaFileOperation.Created
                operation == EtaFileOperation.Created && previous == EtaFileOperation.Deleted -> EtaFileOperation.Changed
                else -> operation
            }
            files[path] = EtaTaskFileChange(id, path, kind)
        }
        for (index in row.journalIndices) for (card in messages[index].journal) {
            if (card.status != EtaToolStatus.Done || card.name != "fileChange") continue
            val length = card.text?.length ?: continue
            val reports = card.resultView()?.files.orEmpty()
            for ((i, file) in reports.withIndex()) {
                if (length >= 239 && i == reports.lastIndex) continue
                val parts = file.path.split(" → ")
                when {
                    parts.size == 2 && file.marker == "~" -> {
                        report(parts.first(), EtaFileOperation.Deleted)
                        report(parts.last(), EtaFileOperation.Created)
                    }
                    parts.size != 1 -> continue
                    file.marker == "+" -> report(file.path, EtaFileOperation.Created)
                    file.marker == "−" -> report(file.path, EtaFileOperation.Deleted)
                    else -> report(file.path, EtaFileOperation.Changed)
                }
            }
        }
    }
    for (entry in entries) {
        val files = byTask[entry.requestId] ?: continue
        if (!access.mayRead(entry)) continue
        val path = entry.guestPath
        if (files[path]?.operation == EtaFileOperation.Deleted) continue
        val kind = if (entry.created) EtaFileOperation.Created else EtaFileOperation.Changed
        files[path] = EtaTaskFileChange(entry.requestId, path, kind, entry)
    }
    val latest = etaLastRequestKey(messages)
    val recent = byTask[latest]
    if (latest != null && recent != null) {
        val writes = checks.filter {
            it.step.id.startsWith("$latest:") && it.step.status == EtaToolStatus.Done &&
                it.step.name in setOf("fileChange", "owl_write", "arch_write_file")
        }
        for (check in etaRecoveryLatestFiles(writes)) {
            val path = check.file.path
            if (!access.permits(path)) continue
            val old = recent[path] ?: EtaTaskFileChange(latest, path, EtaFileOperation.Reported)
            val expected = check.file.expectedSha256
            val version = old.snapshot?.takeIf { expected == null || expected == etaRecoverySha256(it.after.toByteArray()) }
            recent[path] = old.copy(state = check.state, snapshot = version)
        }
    }
    return byTask.values.toList().asReversed().flatMap { it.values }
}
