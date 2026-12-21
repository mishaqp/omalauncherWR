package dev.omalauncher.eta

import androidx.annotation.MainThread
import dev.omalauncher.Runtime
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal fun etaTeamTexts(outgoing: List<EtaAttachment>): List<EtaAttachment.Text> =
    outgoing.filterIsInstance<EtaAttachment.Text>().filter { it.privacySource() == null }

internal fun EtaTeamPlan.sharedFiles(outgoing: List<EtaAttachment>): List<EtaAttachment.Text> =
    if (includeTexts) etaTeamTexts(outgoing) else emptyList()

internal fun EtaTeamPlan.available(profiles: List<EtaConfig>, archAvailable: Boolean): Boolean =
    targets.values.all { it.usableByTeam(profiles, archAvailable) }

internal suspend fun etaTeamApiCall(
    config: EtaConfig, provider: EtaProvider, instructions: String, prompt: String,
    files: List<EtaAttachment.Text>, meter: EtaWorkshopUsageMeter, beforeSend: suspend () -> Unit,
): String? {
    val input = withContext(Dispatchers.Default) {
        JSONArray().put(JSONObject().put("role", "system").put("content", instructions))
            .put(etaAttachmentMessage(prompt, files, config.provider))
    }
    beforeSend()
    val reply = EtaProviderBudget(readTimeoutMs = 90_000).run {
        provider.complete(config, input, JSONArray()) { currentCoroutineContext().ensureActive() }
    }
    meter.response(reply.optLong(ETA_TOKENS, -1).takeIf { it >= 0 }, reply.tokenBreakdown())
    return reply.etaPeerText()
}

internal class EtaTeamCliInterrupted : Exception()

internal suspend fun etaTeamCliCall(
    console: EtaLocalCodexRuntime, target: EtaWorkshopModel.Console, instructions: String, prompt: String,
    files: List<EtaAttachment.Text>, meter: EtaWorkshopUsageMeter,
): String = console.run(
    UUID.randomUUID().toString(), null, null, instructions, prompt, files,
    onEvent = { event ->
        when (event) {
            EtaLocalCodexEvent.TurnSent -> meter.sent()
            EtaLocalCodexEvent.Interrupted -> {
                currentCoroutineContext().ensureActive()
                throw EtaTeamCliInterrupted()
            }
            else -> Unit
        }
    },
    approve = { false }, agent = target.agent, settings = target.settings,
    accessMode = EtaAccessMode.ReadOnly, onWorkshopUsage = meter::snapshot,
)

@MainThread
internal suspend fun etaRunTeam(
    chat: EtaChatModel, runtime: Runtime, plan: EtaTeamPlan, wirePrompt: String, outgoing: List<EtaAttachment>,
    awaitReady: suspend () -> Unit, verifyRecipient: suspend () -> Unit, report: (EtaTeamProgress) -> Unit,
    requestId: String, persist: Boolean, retry: Pair<EtaTeamProgress, EtaTeamRole>? = null,
): String {
    val files = plan.sharedFiles(outgoing)
    val credentials = chat.credentials
    val owner = etaPersonalOwner(chat)
    val leader = retry?.first?.leaderLabel ?: etaTaskAgentLabel(chat.config, chat.consoleAgent, chat.consoleSettings.model ?: chat.consoleDefaultModel)
    val store = EtaChatStore(runtime.context.applicationContext, chat.historyTarget)
    val dispatch = if (persist) retry?.first?.dispatch ?: withContext(Dispatchers.Default) {
        etaTeamDispatch(plan, requestId, wirePrompt, outgoing)
    } else null
    val journal = etaTeamJournal(store)
    val chatId = chat.sessionId
    fun scoped(progress: EtaTeamProgress) = progress.copy(owner = owner, leaderLabel = leader, dispatch = dispatch)
    suspend fun checkpoint(progress: EtaTeamProgress) {
        val scope = scoped(progress)
        val secrets = credentials + chat.credentials
        withContext(Dispatchers.IO) {
            etaReadChatPart { if (!scope.containsSecret(secrets)) journal.save(chatId, scope) }
        }
    }
    val agent = EtaAgent(EtaWorkshopNoTools, "", codex = chat.workshopCodexProvider())
    suspend fun checkRecipients() {
        currentCoroutineContext().ensureActive()
        verifyRecipient()
        if (etaPersonalOwner(chat) != owner) throw CancellationException("Task account changed")
        if (chat.apiControl?.redirected == true) throw CancellationException("Task redirected")
        if (!plan.available(chat.profiles, chat.archAvailable)) throw CancellationException("Team recipient changed")
    }
    return etaDelegateTeam(plan, ::checkRecipients, report = { report(scoped(it)) },
        readerSlot = { EtaTasks.withReaderSlot(it) }, awaitReady = awaitReady,
        checkpoint = if (persist) ::checkpoint else null, retry = retry) { role, instructions, meter ->
        val profiles = withContext(Dispatchers.IO) { store.profiles() }
        if (!plan.available(profiles.profiles, chat.archAvailable)) throw CancellationException("Team profile removed")
        val secrets = credentials + profiles.distinctCredentials
        if (secrets.any { it.hasSecretIn(wirePrompt) || it.hasSecretIn(instructions) ||
                files.any { file -> it.hasSecretIn(file.name) || it.hasSecretIn(file.content) } }) {
            throw CancellationException("Team input contains credentials")
        }
        val text = when (val target = plan.targets.getValue(role)) {
            is EtaWorkshopModel.Api -> {
                val config = profiles.profiles.first { it.conversationKey == target.key }
                etaTeamApiCall(config, agent.provider(config), instructions, wirePrompt, files, meter, ::checkRecipients)
            }
            is EtaWorkshopModel.Console -> {
                checkRecipients()
                etaTeamCliCall(EtaLocalCodexRuntime(runtime), target, instructions, wirePrompt, files, meter)
            }
        }
        text?.takeUnless { result ->
            val tasks = if (role == EtaTeamRole.Planning) etaTeamAssignments(result)?.values.orEmpty() else emptyList()
            (secrets + chat.credentials).any { profile -> profile.hasSecretIn(result) || tasks.any(profile::hasSecretIn) }
        }
    }
}

private fun EtaTeamProgress.containsSecret(secrets: List<EtaConfig>) = secrets.any { credential ->
    leaderLabel?.let(credential::hasSecretIn) == true ||
        dispatch?.plan?.targets?.values?.any { credential.hasSecretIn(it.label) } == true ||
        members.any { it.assignment?.let(credential::hasSecretIn) == true || it.result?.let(credential::hasSecretIn) == true }
}

@MainThread
internal suspend fun etaLoadTeam(chat: EtaChatModel, rows: List<EtaMessage>): EtaTeamProgress? {
    val request = etaInterruptedRequest(rows) ?: return null
    val chatId = chat.activeConversationId ?: return null
    if (request.requestId == null || request.requestId != etaLastRequestKey(rows) || chat.profileMissing) return null
    val owner = etaPersonalOwner(chat)
    val store = EtaChatStore(chat.runtime.context.applicationContext, chat.historyTarget)
    val saved = withContext(Dispatchers.IO) {
        etaReadChatPart { etaTeamJournal(store).load(chatId, owner, request) }.getOrNull()
    } ?: return null
    return saved.takeIf {
        chat.activeConversationId == chatId && etaPersonalOwner(chat) == owner && !chat.profileMissing &&
            etaLastRequestKey(chat.messages) == request.requestId && !it.containsSecret(chat.credentials)
    }
}

@MainThread
internal suspend fun etaResumeTeam(
    chat: EtaChatModel, requestId: String, verifyRecipient: suspend () -> Unit, report: (EtaTeamProgress) -> Unit,
): String {
    val team = etaLoadTeam(chat, chat.messages)?.takeIf { it.dispatch?.requestId == requestId } ?: return ""
    verifyRecipient()
    if (chat.apiControl?.redirected == true) return ""
    report(team)
    return team.referenceNotes()
}

private fun EtaChatModel.retryFiles(request: EtaMessage, chatId: String, target: String?): List<EtaAttachment.Text> =
    artifactLibrary.chatFiles(chatId, target)[request.artifactTurnId].orEmpty()
        .filter { it.slot != null }.sortedBy { it.slot }.map { file ->
            val name = request.attachmentNames[requireNotNull(file.slot)]
            val bytes = requireNotNull(artifactLibrary.bytes(file.artifact))
            EtaAttachment.Text(name, bytes.decodeToString(throwOnInvalidSequence = true))
        }

@MainThread
internal suspend fun etaRetryTeam(
    chat: EtaChatModel, previous: EtaTeamProgress, role: EtaTeamRole, rows: List<EtaMessage>,
    report: (EtaTeamProgress) -> Unit,
) {
    val dispatch = previous.dispatch ?: return
    val request = etaInterruptedRequest(rows) ?: return
    val chatId = chat.sessionId
    val target = chat.historyTarget
    if (previous.members.singleOrNull { it.role == role }?.state != EtaTeamState.Failed ||
        previous.members.any { !it.finished } || !dispatch.matches(request)) return
    fun current() = chat.teamProgress?.dispatch == dispatch && previous.owner == etaPersonalOwner(chat) &&
        chat.activeConversationId == chatId && etaLastRequestKey(chat.messages) == dispatch.requestId &&
        !chat.running && !chat.profileMissing && chat.configured && chat.accessSelection.allowsSending && !chat.checkingAccess
    fun unavailable() {
        if (current()) report(previous.copy(members = previous.members.map {
            if (it.role == role) it.copy(issue = EtaTeamIssue.Unavailable) else it
        }))
    }
    if (!current()) return
    try {
        val files = withContext(Dispatchers.IO) {
            val shared = if (dispatch.filesDigest == null) emptyList()
                else etaTeamTexts(chat.retryFiles(request, chatId, target))
            require(dispatch.accepts(request, shared))
            shared
        }
        fun verify() {
            if (!current() || !dispatch.plan.available(chat.profiles, chat.archAvailable) ||
                chat.requestFilesNotice(EtaOutgoingFiles(files, false)) != null ||
                !EtaPrivacy.filesAllowed(chat.runtime.context.applicationContext, chat, files)) {
                throw CancellationException("Team recipient or attachments changed")
            }
        }
        verify()
        EtaTasks.withReaderSlot { acquired ->
            if (!acquired) return@withReaderSlot unavailable()
            etaRunTeam(chat, chat.runtime, dispatch.plan, request.savedRequestText(), files, {}, ::verify,
                { if (current()) report(it) }, dispatch.requestId, persist = true, retry = previous to role)
        }
    } catch (cancel: CancellationException) {
        currentCoroutineContext().ensureActive()
        unavailable()
    } catch (_: Exception) {
        unavailable()
    }
}
