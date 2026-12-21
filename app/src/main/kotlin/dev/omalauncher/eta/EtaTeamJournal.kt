package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject

private const val TEAM_VERSION = 1
private const val TEAM_BYTES = 192 * 1024

internal data class EtaTeamDispatch(
    val plan: EtaTeamPlan, val requestId: String, val promptDigest: String, val filesDigest: String?,
) {
    fun matches(request: EtaMessage) = request.role == "user" && !request.liveClarification && !request.recoveryContinuation &&
        request.requestId == requestId && etaRecoverySha256(request.savedRequestText().toByteArray()) == promptDigest

    fun accepts(request: EtaMessage, files: List<EtaAttachment.Text>) =
        matches(request) && plan.sharedFiles(files) == files && etaTeamFilesDigest(files) == filesDigest
}

private fun etaTeamFilesDigest(files: List<EtaAttachment.Text>): String? {
    if (files.isEmpty()) return null
    return etaRecoverySha256(files.joinToString("") {
        etaRecoverySha256(it.name.toByteArray()) + etaRecoverySha256(it.content.toByteArray())
    }.toByteArray())
}

internal fun etaTeamDispatch(plan: EtaTeamPlan, requestId: String, prompt: String, outgoing: List<EtaAttachment>) =
    EtaTeamDispatch(plan, requestId, etaRecoverySha256(prompt.toByteArray()), etaTeamFilesDigest(plan.sharedFiles(outgoing)))

internal fun etaTeamJournal(store: EtaChatStore) = EtaTeamJournal(store.privateFiles("team-v1", perTarget = true))

internal class EtaTeamJournal(private val files: EtaPrivateFiles) {
    private fun name(chat: String) = "team-${etaPersonalDigest(chat)}.bin"

    fun clear(chat: String) = files.locked { files.delete(name(chat)) }

    fun save(chat: String, progress: EtaTeamProgress) = files.locked {
        val dispatch = requireNotNull(progress.dispatch)
        val recipients = JSONObject()
        for ((role, target) in dispatch.plan.targets) recipients.put(role.name, target.encode())
        val members = JSONObject()
        for (member in progress.members) {
            members.put(member.role.name, JSONObject().put("state", member.state.name)
                .putOpt("duration", member.durationMs).putOpt("issue", member.issue?.name)
                .putOpt("result", member.result).putOpt("usage", member.usage.encode()))
        }
        val data = JSONObject().put("chat", chat).put("owner", etaPersonalDigest(requireNotNull(progress.owner)))
            .put("request", dispatch.requestId).put("prompt", dispatch.promptDigest)
            .put("share", dispatch.plan.includeTexts).putOpt("files", dispatch.filesDigest)
            .put("targets", recipients).put("members", members).putOpt("leader", progress.leaderLabel)
        val bytes = Versioned.write(TEAM_VERSION, data).toByteArray()
        require(bytes.size <= TEAM_BYTES)
        files.write(name(chat), bytes)
    }

    fun load(chat: String, owner: String, request: EtaMessage): EtaTeamProgress? = files.locked {
        val bytes = files.read(name(chat), TEAM_BYTES) ?: return@locked null
        val data = Versioned.read(bytes.decodeToString(throwOnInvalidSequence = true), TEAM_VERSION) as? JSONObject
            ?: return@locked null
        if (data.opt("chat") != chat || data.opt("owner") != etaPersonalDigest(owner) ||
            data.opt("request") != request.requestId) return@locked null
        val targets = data.getJSONObject("targets")
        val plan = EtaTeamPlan(EtaTeamRole.entries.associateWith {
            requireNotNull(decodeEtaWorkshopModel(targets.getJSONObject(it.name)))
        }, data.getBoolean("share"))
        val dispatch = EtaTeamDispatch(plan, data.getString("request"), data.getString("prompt"), data.opt("files") as? String)
        if (!dispatch.matches(request)) return@locked null
        val rows = data.getJSONObject("members")
        val planning = rows.getJSONObject(EtaTeamRole.Planning.name)
        val tasks = (planning.opt("result") as? String)?.let { requireNotNull(etaTeamAssignments(it)) }.orEmpty()
        val members = (listOf(EtaTeamRole.Planning) + tasks.keys).mapNotNull { role ->
            val row = rows.optJSONObject(role.name) ?: return@mapNotNull null
            val state = EtaTeamState.valueOf(row.getString("state"))
            val interrupted = state == EtaTeamState.Queued || state == EtaTeamState.Running
            val result = row.opt("result") as? String
            require((state == EtaTeamState.Done) == (result != null))
            require(result == null || result.isNotBlank() && result.length <= 4096)
            val issue = if (interrupted) EtaTeamIssue.Interrupted else (row.opt("issue") as? String)?.let(EtaTeamIssue::valueOf)
            EtaTeamMemberProgress(role, plan.targets.getValue(role).label, tasks[role],
                if (interrupted) EtaTeamState.Failed else state, result,
                EtaWorkshopUsage.decode(row.optJSONObject("usage")), row.optLong("duration", -1).takeIf { it >= 0 },
                issue = issue)
        }
        EtaTeamProgress(members, owner, data.optionLabel("leader", 512), dispatch)
    }
}
