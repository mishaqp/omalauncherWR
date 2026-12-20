package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal data class EtaExpectedWrite(val path: String, val cwd: String?, val sha256: String, val baseSha256: String? = null)

internal fun etaExpectedWrite(arguments: JSONObject): EtaExpectedWrite? {
    val path = (arguments.opt("path") as? String)?.let(::etaRecoveryPathCandidate) ?: return null
    val cwd = if (arguments.has("cwd")) {
        (arguments.opt("cwd") as? String)?.let(::etaRecoveryPathCandidate) ?: return null
    } else null
    val text = (arguments.opt("text") as? String)?.takeIf { it.length <= 48 * 1024 && Charsets.UTF_8.newEncoder().canEncode(it) }
        ?: return null
    return EtaExpectedWrite(path, cwd, etaRecoverySha256(text.toByteArray()), arguments.opt("base_sha256") as? String)
}

internal fun EtaExpectedWrite.recoveryFile(workspace: String): EtaRecoveryFile? {
    val base = runCatching { EtaWorkspace.cwd(workspace, cwd) }.getOrNull() ?: return null
    val located = if (path.startsWith('/')) path else "${base.trimEnd('/')}/$path"
    return etaRecoveryGuestPath(located, workspace)?.let { EtaRecoveryFile(it, sha256) }
}

internal fun etaLastRequestKey(rows: List<EtaMessage>): String? =
    rows.lastOrNull { it.role == "user" && !it.liveClarification }?.requestId

internal fun etaRecoveryForRequest(steps: List<EtaRecoveryStep>, requestId: String?): List<EtaRecoveryStep> =
    if (requestId == null) emptyList() else steps.filter { it.id.startsWith("$requestId:") }

internal fun etaRecoveryLatestFiles(checks: List<EtaRecoveryCheck>): List<EtaRecoveryFileCheck> =
    checks.asReversed().flatMap { it.files }.distinctBy { it.file.path }

internal fun etaRecoveryReport(checks: List<EtaRecoveryCheck>): String {
    val statuses = JSONArray(checks.takeLast(16).map { check ->
        JSONObject().put("operation", check.step.name).put("recorded_status", check.step.status.name)
    })
    val latest = etaRecoveryLatestFiles(checks)
    val files = JSONArray()
    val report = JSONObject().put("recent_tool_statuses", statuses).put("latest_file_checks", files)
        .put("omitted_file_checks", latest.size)
    if (checks.any { it.step.incomplete }) report.put("partial_evidence", true)
    var remaining = 6000 - report.toString().length
    for (check in latest) {
        val row = JSONObject().put("path", check.file.path).put("current_check", check.state.name)
        val size = row.toString().length + if (files.length() == 0) 0 else 1
        if (size <= remaining) {
            files.put(row)
            remaining -= size
        }
    }
    return report.put("omitted_file_checks", latest.size - files.length()).toString()
}

internal fun etaResumeHistory(rows: List<EtaMessage>, config: EtaConfig, redact: (String) -> String): List<EtaMessage> {
    val start = rows.indexOfLast { it.role == "user" && !it.liveClarification && !it.recoveryContinuation }
    if (start < 0 || !rows.maySendHistoryTo(config.conversationKey)) return emptyList()
    return rows.subList(start, rows.size).mapNotNull { row ->
        if (row.role == "activity" || row.role == ETA_CONTEXT_BRIEF_ROLE) return@mapNotNull null
        if (row.role != "user" && row.providerOrigin != config.provider && row.providerProfileKey.etaRecipient() != null) {
            return@mapNotNull null
        }
        row.copy(text = redact(row.text), providerMessage = row.providerMessage?.let(redact), attachmentNames = row.attachmentNames.map(redact))
    }
}
