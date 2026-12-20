package dev.omalauncher.eta

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import org.json.JSONObject

internal data class EtaCompletionProof(
    val matched: Int = 0,
    val conflicts: Int = 0,
    val unverified: Int = 0,
    val uncertain: Boolean = false,
) {
    val hasChecks get() = uncertain || matched + conflicts + unverified > 0
    val needsReview get() = uncertain || conflicts > 0
    val outcome get() = if (needsReview) EtaRunOutcome.NeedsInput else EtaRunOutcome.Completed

    fun json() = JSONObject().put("matched", matched).put("conflicts", conflicts)
        .put("unverified", unverified).put("uncertain", uncertain)

    companion object {
        fun read(row: JSONObject?): EtaCompletionProof? {
            if (row == null) return null
            val max = ETA_RECOVERY_STEP_LIMIT * ETA_RECOVERY_FILE_LIMIT
            val counts = listOf("matched", "conflicts", "unverified").map { key ->
                (row.opt(key) as? Int)?.takeIf { it in 0..max } ?: return null
            }
            if (counts.sum() > max) return null
            return EtaCompletionProof(counts[0], counts[1], counts[2], row.opt("uncertain") as? Boolean ?: return null)
                .takeIf { it.hasChecks }
        }
    }
}

internal fun etaCompletionProof(
    steps: List<EtaRecoveryStep>,
    workspace: String,
    storage: EtaRecoveryStorage,
    widgets: File,
    uncertain: Boolean,
): EtaCompletionProof {
    val writes = boundEtaRecoverySteps(steps).asReversed().filter { it.status == EtaToolStatus.Done }
        .flatMap { step -> step.files.map { step to it } }.distinctBy { it.second.path }
    val recent = writes.filter { it.second.expectedSha256 != null }.take(ETA_RECOVERY_PROBE_LIMIT)
    val checks = recent.filterNot { it.first.name == "owl_write" }.groupBy({ it.first }, { it.second })
        .map { (step, files) -> step.copy(files = files) }
    val arch = etaVerifyRecovery(checks.asReversed(), workspace, storage).flatMap { it.files }
    var matched = 0
    var conflicts = 0
    for ((step, file) in recent) {
        val state = if (step.name == "owl_write") {
            val prefix = EtaWorkspace.WIDGETS + "/"
            val name = file.path.removePrefix(prefix)
            if (!file.path.startsWith(prefix) || !EtaOwlFiles.validName(name)) continue
            val sha = requireNotNull(file.expectedSha256)
            val snapshot = etaObserveOwl(widgets, name, sha)
            when {
                snapshot.diskSha == null && Files.notExists(widgets.toPath().resolve(name), NOFOLLOW_LINKS) -> EtaRecoveryFileState.Missing
                snapshot.diskSha == null -> EtaRecoveryFileState.Unverified
                snapshot.diskSha != sha || snapshot.launcher == "error" -> EtaRecoveryFileState.Different
                else -> EtaRecoveryFileState.Matches
            }
        } else arch.firstOrNull { it.file == file }?.state
        when (state) {
            EtaRecoveryFileState.Matches -> matched++
            EtaRecoveryFileState.Different, EtaRecoveryFileState.Missing -> conflicts++
            else -> Unit
        }
    }
    return EtaCompletionProof(matched, conflicts, writes.size - matched - conflicts, uncertain)
}
