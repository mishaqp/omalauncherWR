package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject

internal class EtaRestart(private val files: EtaPrivateFiles, private val now: () -> Long = System::currentTimeMillis) {
    fun save(
        id: String, revision: String, request: String, project: String, key: EtaCodexReadback, originalMessage: String? = null,
    ) = files.locked {
        require(etaConversationIdValid(id))
        val row = JSONObject().put("chat", id).put("revision", revision).put("request", request).put("project", project)
            .put("thread", key.thread).put("turn", key.turn).put("time", now())
        key.clientMessage?.let { row.put("clientMessage", it) }
        val source = originalMessage?.takeIf { key.clientMessage != null && it != key.clientMessage }
        if (source != null) {
            require(etaConversationIdValid(source) && source != "legacy")
            row.put("originalMessage", source)
        }
        val version = when {
            source != null -> 3
            key.clientMessage != null -> 2
            else -> 1
        }
        val bytes = Versioned.write(version, row).toByteArray()
        require(bytes.size <= 8192)
        files.write("$id.json", bytes)
    }

    fun pending(id: String, history: EtaHistorySnapshot): EtaCodexReadback? = files.locked {
        val chat = history.localCodex ?: return@locked null
        if (!history.inFlight || chat.agent != EtaConsoleAgent.Codex || chat.threadId == null ||
            !etaConversationIdValid(id) || history.revision == null) return@locked null
        val request = history.messages.lastOrNull()?.takeIf { it.role == "user" && !it.liveClarification }?.requestId
            ?: return@locked null
        val bytes = files.read("$id.json", 8192) ?: return@locked null
        val row = Versioned.read(bytes.decodeToString(throwOnInvalidSequence = true), 3) { from, data ->
            require(from == 1 || from == 2)
            if (from == 2) (data as JSONObject).remove("originalMessage")
            data
        } as? JSONObject ?: return@locked null
        if (row.opt("chat") != id || row.opt("revision") != history.revision || row.opt("request") != request ||
            row.opt("project") != (history.workspace ?: EtaWorkspace.HOME) || row.opt("thread") != chat.threadId ||
            now() - row.getLong("time") !in 0L..86_400_000L) return@locked null
        val client = if (row.isNull("clientMessage")) null else row.getString("clientMessage")
        val source = if (row.has("originalMessage")) {
            val original = row.opt("originalMessage") as? String ?: return@locked null
            if (client == null || original == "legacy" || !etaConversationIdValid(original)) return@locked null
            original
        } else client
        if (source != null && history.messages.last().artifactTurnId != source) return@locked null
        EtaCodexReadback(chat.threadId, row.getString("turn"), client).takeIf { it.valid }
    }

    fun clear(id: String) = files.locked { files.delete("$id.json") }
}

private fun EtaRecoveryStep.unfinished() =
    status == EtaToolStatus.Running || status == EtaToolStatus.Stopped || status == EtaToolStatus.PackageMayContinue

internal fun etaRestartOutputsMatch(checks: List<EtaRecoveryCheck>, effects: List<EtaReadbackEffect> = emptyList()) =
    checks.none {
        it.step.incomplete || it.step.unresolvedEarlier || it.step.unfinished() || it.step.name == "fileChange" && it.files.isEmpty()
    } &&
        effects.all { effect ->
            checks.any { it.step.name == effect.tool && it.step.id.endsWith(":" + effect.idHash) && it.step.status == EtaToolStatus.Done }
        } && etaRecoveryLatestFiles(checks).all { it.state == EtaRecoveryFileState.Matches }

internal fun EtaRecoveryStep.blocksLocalReplay() = unresolvedEarlier ||
    unfinished() &&
    (id == "legacy-step" || name !in setOf("webSearch", "imageView", "viewImage"))
