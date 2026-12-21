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
    targets.values.all { target ->
        when (target) {
            is EtaWorkshopModel.Api -> profiles.any { it.conversationKey == target.key }
            is EtaWorkshopModel.Console -> archAvailable && target.agent.supportsNoTools
        }
    }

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

@MainThread
internal suspend fun etaRunTeam(
    chat: EtaChatModel, runtime: Runtime, plan: EtaTeamPlan, wirePrompt: String, outgoing: List<EtaAttachment>,
    awaitReady: suspend () -> Unit, verifyRecipient: suspend () -> Unit, report: (EtaTeamProgress) -> Unit,
): String {
    val files = plan.sharedFiles(outgoing)
    val credentials = chat.credentials
    val owner = etaPersonalOwner(chat)
    val leader = etaTaskAgentLabel(chat.config, chat.consoleAgent, chat.consoleSettings.model ?: chat.consoleDefaultModel)
    val store = EtaChatStore(runtime.context.applicationContext, chat.historyTarget)
    val agent = EtaAgent(EtaWorkshopNoTools, "", codex = chat.workshopCodexProvider())
    suspend fun checkRecipients() {
        currentCoroutineContext().ensureActive()
        verifyRecipient()
        if (chat.apiControl?.redirected == true) throw CancellationException("Task redirected")
        if (!plan.available(chat.profiles, chat.archAvailable)) throw CancellationException("Team recipient changed")
    }
    return etaDelegateTeam(plan, ::checkRecipients, report = { report(it.copy(owner = owner, leaderLabel = leader)) },
        readerSlot = { EtaTasks.withReaderSlot(it) }, awaitReady = awaitReady) { role, instructions, meter ->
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
                EtaLocalCodexRuntime(runtime).run(
                    UUID.randomUUID().toString(), null, null, instructions, wirePrompt, files,
                    onEvent = { if (it == EtaLocalCodexEvent.TurnSent) meter.sent() },
                    approve = { false }, agent = target.agent, settings = target.settings,
                    accessMode = EtaAccessMode.ReadOnly, onWorkshopUsage = meter::snapshot,
                )
            }
        }
        text?.takeUnless { result -> (secrets + chat.credentials).any { it.hasSecretIn(result) } }
    }
}
