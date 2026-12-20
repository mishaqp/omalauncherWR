package dev.omalauncher.eta

import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

internal data class EtaProjectResult(
    val check: EtaRecoveryFileCheck,
    val owlName: String? = null,
    val observation: EtaOwlObservation? = null,
) {
    val compiled get() = check.state == EtaRecoveryFileState.Matches && observation?.launcher == "loaded"

    fun pages(specs: List<WidgetSpec>, pages: List<Int>, items: (Int) -> List<HomeItem>): List<Int>? {
        val stamp = observation?.stamp ?: return null
        if (!compiled || owlName == null || specs.none { it.file.name == owlName && it.program != null && it.stamp == stamp }) return null
        return pages.filter { id ->
            id > 0 && items(id).any { item ->
                when (item) {
                    is WidgetItem -> item.spec.file.name == owlName && item.spec.stamp == stamp
                    is Shortcut -> item.owl == owlName
                    is Folder -> item.apps.any { it.owl == owlName }
                }
            }
        }
    }
}

internal fun etaProjectResults(
    checks: List<EtaRecoveryCheck>,
    edits: List<EtaFileUndoEntry>,
    requestId: String?,
    directory: File,
): List<EtaProjectResult> {
    val latest = etaRecoveryLatestFiles(checks)
    val writes = edits.filter { !it.projectFile && it.requestId == requestId }.distinctBy { it.name }.associate {
        "${EtaWorkspace.WIDGETS}/${it.name}" to etaRecoverySha256(it.after.toByteArray())
    }
    val recorded = latest.mapTo(mutableSetOf()) { it.file.path }
    val missing = writes.filterKeys { it !in recorded }.map { (path, sha) ->
        EtaRecoveryFileCheck(EtaRecoveryFile(path, sha), EtaRecoveryFileState.Unverified)
    }
    val prefix = EtaWorkspace.WIDGETS + "/"
    var remaining = ETA_RECOVERY_PROBE_LIMIT
    return (latest + missing).map { check ->
        val path = check.file.path
        val name = path.removePrefix(prefix)
        val sha = check.file.expectedSha256 ?: writes[path]
        if (sha == null || !path.startsWith(prefix) || !EtaOwlFiles.validName(name) || remaining == 0) return@map EtaProjectResult(check)
        remaining--
        val observation = etaObserveOwl(directory, name, sha)
        val state = when {
            observation.diskSha == sha -> EtaRecoveryFileState.Matches
            observation.diskSha != null -> EtaRecoveryFileState.Different
            Files.notExists(directory.toPath().resolve(name), NOFOLLOW_LINKS) -> EtaRecoveryFileState.Missing
            else -> EtaRecoveryFileState.Unverified
        }
        EtaProjectResult(EtaRecoveryFileCheck(EtaRecoveryFile(path, sha), state), name, observation)
    }
}
