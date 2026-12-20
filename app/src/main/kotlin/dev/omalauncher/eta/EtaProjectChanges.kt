package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaGroupRestore { Applied, Conflict, Partial }

internal val EtaFileUndoEntry.canUndoInGroup get() =
    mismatch == null && currentToken == token && currentSource == after && before != after

internal fun etaProjectRead(cwd: String?, path: String, sha256: String?): EtaRecoveryFile? {
    if (sha256 == null || sha256.length != 64 || sha256.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
    val root = cwd ?: EtaWorkspace.HOME
    val candidate = if (path.startsWith('/')) path else "${root.trimEnd('/')}/$path"
    val located = etaRecoveryGuestPath(candidate, EtaWorkspace.HOME)?.takeIf(::etaReviewablePath) ?: return null
    return EtaRecoveryFile(located, sha256)
}

internal fun etaChangedProjectInputs(
    steps: List<EtaRecoveryStep>,
    workspace: String,
    storage: EtaRecoveryStorage,
): List<EtaRecoveryFileCheck> {
    val seen = mutableSetOf<String>()
    val inputs = boundEtaRecoverySteps(steps).asReversed().mapNotNull { record ->
        if (record.status == EtaToolStatus.Done) {
            for (file in record.files) if (file.expectedSha256 != null) seen.add(file.path)
        }
        val fresh = record.inputs.filter { file -> seen.add(file.path) }
        if (fresh.isEmpty()) null else record.copy(files = fresh, inputs = emptyList())
    }
    if (inputs.isEmpty()) return emptyList()
    return etaRecoveryLatestFiles(etaVerifyRecovery(inputs.asReversed(), workspace, storage))
        .filter { it.state != EtaRecoveryFileState.Matches }
}

internal fun etaProjectRecoveryReport(
    checks: List<EtaRecoveryCheck>,
    workspace: String,
    storage: EtaRecoveryStorage,
): String {
    val report = etaRecoveryReport(checks)
    val changed = etaChangedProjectInputs(checks.map { it.step }, workspace, storage)
    if (changed.isEmpty()) return report
    val files = JSONArray()
    var remaining = 2400
    for (input in changed) {
        val row = JSONObject().put("path", input.file.path).put("status", input.state.name)
        val size = row.toString().length + 1
        if (size <= remaining) {
            files.put(row)
            remaining -= size
        }
    }
    return JSONObject(report).put("stale_or_unverified_inputs", files)
        .put("omitted_input_checks", changed.size - files.length())
        .put("resume_rule", "Previous file reads may be stale. Read affected inputs again before relying on them or editing. If checks were omitted, refresh all inputs you need.")
        .toString()
}
