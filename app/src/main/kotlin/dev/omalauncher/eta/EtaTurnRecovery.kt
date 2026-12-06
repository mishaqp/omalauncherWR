package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal data class EtaExpectedWrite(val path: String, val cwd: String?, val sha256: String)

internal fun etaExpectedWrite(arguments: JSONObject): EtaExpectedWrite? {
    val path = (arguments.opt("path") as? String)?.let(::etaRecoveryPathCandidate) ?: return null
    val cwd = if (arguments.has("cwd")) {
        (arguments.opt("cwd") as? String)?.let(::etaRecoveryPathCandidate) ?: return null
    } else null
    val text = (arguments.opt("text") as? String)?.takeIf { it.length <= 48 * 1024 && Charsets.UTF_8.newEncoder().canEncode(it) }
        ?: return null
    return EtaExpectedWrite(path, cwd, etaRecoverySha256(text.toByteArray()))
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

internal fun etaRecoveryReport(checks: List<EtaRecoveryCheck>): String {
    val rows = ArrayDeque<JSONObject>()
    var length = 2
    for (check in checks.asReversed().take(16)) {
        val files = check.files.take(3).map { file ->
            JSONObject().put("path", file.file.path).put("current_check", file.state.name)
        }
        val row = JSONObject().put("operation", check.step.name).put("recorded_status", check.step.status.name)
            .put("files", JSONArray(files))
        val size = row.toString().length + 1
        if (length + size > 6000) break
        rows.addFirst(row)
        length += size
    }
    return JSONArray(rows.toList()).toString()
}
