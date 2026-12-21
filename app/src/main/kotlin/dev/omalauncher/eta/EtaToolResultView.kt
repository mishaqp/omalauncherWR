package dev.omalauncher.eta

import org.json.JSONObject

internal fun etaChangesForTask(rows: List<EtaFileUndoEntry>, requestId: String?): List<EtaFileUndoEntry> =
    if (requestId == null) rows else rows.filter { it.requestId == requestId }

internal fun EtaToolCard.canInspectChanges(requestId: String?): Boolean = !requestId.isNullOrBlank() &&
    status == EtaToolStatus.Done && name in setOf("fileChange", "arch_write_file", "owl_write")

internal class EtaResultFile(val marker: String, val path: String)

internal class EtaToolResultView(
    val details: String,
    val output: String? = null,
    val error: String? = null,
    val exitCode: Int? = null,
    val timedOut: Boolean = false,
    val shortened: Boolean = false,
    val verified: Boolean? = null,
    val compiled: String? = null,
    val files: List<EtaResultFile> = emptyList(),
) {
    val hasSummary = output != null || error != null || exitCode != null || timedOut ||
        verified != null || compiled != null || files.isNotEmpty()
}

private val archResults = setOf("arch_run", ANDROID_ROOT_RUN, "arch_search_files", "arch_read_file", "arch_write_file")
private val exitHeader = Regex("exitCode = (-?[0-9]+)")

internal fun EtaToolCard.resultView(credentials: List<EtaConfig> = emptyList()): EtaToolResultView? {
    fun clean(value: String) = credentials.fold(value) { text, config -> config.redact(text) }
    val raw = activityOutput()?.let(::clean) ?: return null
    if (name == "fileChange") {
        val files = raw.lines().map { line ->
            val marker = when (line.substringBefore(' ')) {
                "add" -> "+"
                "delete" -> "−"
                "update" -> "~"
                else -> return EtaToolResultView(raw)
            }
            val path = line.substringAfter(' ', "")
            if (path.isBlank() || path.any(Char::isISOControl)) return EtaToolResultView(raw)
            EtaResultFile(marker, path)
        }
        return EtaToolResultView(raw, files = files)
    }
    if (name == "arch_run" && EtaArchCheck.storedId(name, toolId) != null) {
        val first = raw.substringBefore('\n')
        val exit = exitHeader.matchEntire(first)?.groupValues?.get(1)?.toIntOrNull()
        if (exit != null || first == "timedOut = true") {
            val body = raw.substringAfter('\n', "").takeIf(String::isNotBlank)
            return EtaToolResultView(raw, output = body, exitCode = exit, timedOut = exit == null,
                shortened = "\n…\n" in raw)
        }
    }
    val details = clean(formatEtaToolOutput(raw).takeIf { it.length <= 8192 } ?: raw)
    if (name !in archResults && name != "owl_write") return EtaToolResultView(details)
    val receipt = runCatching { JSONObject(raw) }.getOrNull() ?: return EtaToolResultView(details)
    fun field(key: String) = (receipt.opt(key) as? String)?.takeIf(String::isNotBlank)?.let(::clean)
    if (name == "owl_write") {
        val file = field("file")?.takeIf { status == EtaToolStatus.Done && receipt.opt("status") == "compiled_and_saved" }
        return EtaToolResultView(details, compiled = file)
    }
    return EtaToolResultView(details, output = field("stdout"), error = field("stderr"),
        exitCode = receipt.opt("exitCode") as? Int, timedOut = receipt.opt("timedOut") == true,
        shortened = receipt.opt("stdoutTruncated") == true || receipt.opt("stderrTruncated") == true,
        verified = (receipt.opt("verified") as? Boolean).takeIf { name == "arch_write_file" })
}
