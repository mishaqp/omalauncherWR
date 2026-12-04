package dev.omalauncher.eta

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.eta.vendor.EtaRunLimitException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal enum class EtaToolStatus { Running, Done, Failed, Stopped, PackageMayContinue }
internal data class EtaToolCard(val name: String, val status: EtaToolStatus, val text: String? = null)

internal class EtaChatModel(context: Context, private val runtime: Runtime, entry: EtaLaunchContext) : ViewModel() {
    private var entry = entry
    private var visible = false
    private var pendingReopen: String? = null
    private var loadingConversationId: String? = null
    private val attachmentContext = context.applicationContext
    private val store = EtaChatStore(context, entry.target)
    private val codexAuth = EtaCodexAuth()
    private val codex = EtaCodexProvider(auth = codexAuth, onRefreshed = ::replaceCodexSession)
    private val tools = LauncherEtaTools(runtime, context, entry, canPresentWindows = { visible })
    private val agent = EtaAgent(tools, codex = codex)
    private var runJob: Job? = null
    private var loginJob: Job? = null
    private var importJob: Job? = null
    private var pendingAttachmentUri: Uri? = null
    private var transcript: List<EtaMessage> = emptyList()
    private var revision: String? = null
    private var signingInSession: EtaCodexSession? = null

    var config by mutableStateOf<EtaConfig?>(null)
        private set
    var workspace by mutableStateOf<String?>(null)
        private set
    var checkingWorkspace by mutableStateOf(false)
        private set
    var checkingCatalog by mutableStateOf(false)
        private set
    var catalogCheckFailed by mutableStateOf(false)
        private set
    private var checkedCatalogAccount: Pair<String, String>? = null
    var profiles by mutableStateOf<List<EtaConfig>>(emptyList())
        private set
    var conversations by mutableStateOf<List<EtaConversationSummary>>(emptyList())
        private set
    var activeConversationId by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var saving by mutableStateOf(false)
        private set
    var signingIn by mutableStateOf(false)
        private set
    var running by mutableStateOf(false)
        private set
    var telemetry by mutableStateOf<EtaRunTelemetry?>(null)
        private set
    var importingAttachment by mutableStateOf(false)
        private set
    var attachments by mutableStateOf<List<EtaAttachment>>(emptyList())
        private set
    var referenceImages by mutableStateOf<List<EtaAttachment.Image>>(emptyList())
        private set
    private var referenceOverride by mutableStateOf<Boolean?>(null)
    var messages by mutableStateOf<List<EtaMessage>>(emptyList())
        private set
    var cards by mutableStateOf<List<EtaToolCard>>(emptyList())
        private set
    var streamed by mutableStateOf("")
        private set
    var draft by mutableStateOf("")
    var notice by mutableStateOf<Int?>(null)
        private set
    var httpStatus by mutableStateOf<Int?>(null)
        private set

    val conversationToRestore get() = pendingReopen ?: loadingConversationId ?: activeConversationId
    val canEvict get() = !visible && !loading && !running && !saving && !importingAttachment
    val canChooseOptions get() = !loading && !saving && !running && !importingAttachment
    val canUseReference get() = canChooseOptions && config?.provider?.let { it != EtaProviderId.DEEPSEEK } == true &&
        attachments.isEmpty() && referenceImages.isNotEmpty()
    val willReuseReference get() = canUseReference && etaShouldReuseImage(draft, messages.lastOrNull { it.role == "user" },
        referenceImages, referenceOverride)

    private data class Opened(val settings: EtaProfiles, val conversations: List<EtaConversationSummary>,
        val history: EtaHistorySnapshot, val reference: List<EtaAttachment.Image>)

    init {
        viewModelScope.launch {
            val saved = withinStore {
                val config = store.profiles()
                val sessions = store.archive.conversations()
                val id = sessions.firstOrNull()?.id
                Opened(config, sessions, id?.let(store.archive::history) ?: EtaHistorySnapshot(), readReference(id))
            }
            saved.getOrNull()?.let { (settings, sessions, history, reference) ->
                updateProfiles(settings)
                conversations = sessions
                showSnapshot(sessions.firstOrNull()?.id, history, reference)
                if (history.inFlight) notice = R.string.eta_run_interrupted
            } ?: run { notice = R.string.eta_chat_storage_error }
            loading = false
            pendingAttachmentUri.also { pendingAttachmentUri = null }?.let(::addAttachment)
        }
        viewModelScope.launch {
            snapshotFlow { !loading && !running && !saving && !importingAttachment }.collect { ready ->
                if (ready) openQueuedConversation()
            }
        }
    }

    fun reopen(value: EtaLaunchContext, conversationId: String?) {
        require(value.target == entry.target)
        entry = value
        pendingReopen = conversationId?.takeUnless { it == activeConversationId }
        openQueuedConversation()
    }

    fun setSurfaceVisible(visible: Boolean) {
        this.visible = visible
    }

    fun closeSurface() {
        setSurfaceVisible(false)
        closeSurfaceJobs()
    }

    private fun openQueuedConversation() {
        val id = pendingReopen ?: return
        if (loading || saving || running || importingAttachment) return
        pendingReopen = null
        if (id != activeConversationId) selectConversation(id)
    }

    fun configure(provider: EtaProviderId, model: String, newKey: String, onSaved: () -> Unit) {
        if (loading || saving || running || importingAttachment) return
        val editingSession = profiles.firstOrNull { it.provider == provider }?.codex
        updateSaved(onSaved) { stored ->
            stored.withConfiguredModel(provider, model.trim(), newKey.trim(), editingSession)
                ?: throw ProfileEditRejected(stored)
        }
    }

    private class ProfileEditRejected(val current: EtaProfiles) : Exception()

    fun selectProfile(profile: EtaConfig) = updateSaved({}) { stored ->
        require(stored.profiles.any { it.profileKey == profile.profileKey })
        stored.copy(selected = profile.profileKey)
    }

    fun selectReasoning(effort: EtaReasoningEffort?) {
        val selected = config?.takeIf { it.provider == EtaProviderId.CODEX } ?: return
        if (effort != null && effort !in selected.availableReasoning) return
        updateSaved({}) { stored ->
            val current = stored.active?.takeIf { it.profileKey == selected.profileKey &&
                it.codex?.accountId == selected.codex?.accountId && it.codex?.subject == selected.codex?.subject }
                ?: throw ProfileEditRejected(stored)
            if (effort != null && effort !in current.availableReasoning) throw ProfileEditRejected(stored)
            stored.copy(profiles = stored.profiles.map { if (it.profileKey == current.profileKey) it.copy(reasoningEffort = effort) else it })
        }
    }

    fun refreshCodexCatalog(force: Boolean) {
        val active = config?.takeIf { it.provider == EtaProviderId.CODEX } ?: return
        val session = active.codex ?: return
        val account = session.accountId to session.subject
        if (!canChooseOptions || (!force && (checkedCatalogAccount == account || active.codexReasoning != null))) return
        saving = true
        checkingCatalog = true
        catalogCheckFailed = false
        viewModelScope.launch {
            try {
                val models = codex.models(session)
                val result = withinStore {
                    store.changeProfiles { stored ->
                        val latest = stored.active?.codex?.takeIf { it.accountId == account.first && it.subject == account.second }
                            ?: throw ProfileEditRejected(stored)
                        stored.withCodexCatalog(latest, models, preferCodex = false)
                    }
                }.getOrThrow()
                checkedCatalogAccount = account
                updateProfiles(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                catalogCheckFailed = true
                if (failure is EtaCodexAuthException || (failure as? EtaHttpException)?.status == 401) {
                    reportProviderError(EtaProviderId.CODEX, failure)
                }
            } finally {
                checkingCatalog = false
                saving = false
            }
        }
    }

    fun selectWorkspace(path: String?, result: (Int?) -> Unit) {
        if (!canChooseOptions) return
        val id = activeConversationId
        val expected = revision
        saving = true
        checkingWorkspace = true
        viewModelScope.launch {
            var error: Int? = null
            try {
                if (path != null) {
                    error = when (tools.checkWorkspace(path)) {
                        EtaWorkspaceCheck.Ready -> null
                        EtaWorkspaceCheck.Invalid -> R.string.eta_workspace_invalid
                        EtaWorkspaceCheck.Missing -> R.string.eta_workspace_missing
                        EtaWorkspaceCheck.Unavailable -> R.string.eta_workspace_unavailable
                    }
                }
                if (error == null) {
                    if (id != null) withinStore { store.archive.setWorkspace(id, expected, path) }.getOrThrow()
                    workspace = path
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = R.string.eta_workspace_storage
            } finally {
                checkingWorkspace = false
                saving = false
            }
            result(error)
        }
    }

    fun forgetProfile(provider: EtaProviderId, onSaved: () -> Unit) = updateSaved(onSaved) { stored ->
        val remaining = stored.profiles.filter { it.provider != provider }
        val selected = stored.selected?.takeIf { id -> remaining.any { it.profileKey == id } } ?: remaining.firstOrNull()?.profileKey
        EtaProfiles(selected, remaining)
    }

    fun loginCodex(openBrowser: (Uri) -> Unit) {
        if (loading || saving || running || importingAttachment) return
        saving = true
        signingIn = true
        notice = null
        loginJob = viewModelScope.launch {
            try {
                val session = codexAuth.login(openBrowser)
                signingInSession = session
                val models = try {
                    codex.models(session)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    if (failure is EtaCodexAuthException || (failure as? EtaHttpException)?.status == 401) throw failure
                    emptyList()
                }
                val latest = signingInSession ?: session
                val result = withinStore { store.changeProfiles { it.withCodexCatalog(latest, models, preferCodex = true) } }.getOrThrow()
                checkedCatalogAccount = (latest.accountId to latest.subject).takeIf { models.isNotEmpty() }
                catalogCheckFailed = false
                updateProfiles(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                reportProviderError(EtaProviderId.CODEX, failure)
            } finally {
                signingInSession = null
                signingIn = false
                saving = false
                loginJob = null
            }
        }
    }

    private suspend fun replaceCodexSession(old: EtaCodexSession, new: EtaCodexSession) {
        val refreshedDuringLogin = withContext(Dispatchers.Main.immediate) {
            if (signingInSession != old) false else {
                signingInSession = new
                true
            }
        }
        if (refreshedDuringLogin) return
        val result = withinStore {
            store.changeProfiles { stored ->
                check(stored.profiles.any { it.codex == old }) { "The Codex account changed" }
                stored.copy(profiles = stored.profiles.map { if (it.codex == old) it.copy(codex = new) else it })
            }
        }.getOrThrow()
        withContext(Dispatchers.Main.immediate) { updateProfiles(result) }
    }

    private fun updateProfiles(value: EtaProfiles) {
        profiles = value.profiles
        config = value.active
    }

    private fun updateSaved(onSaved: () -> Unit, operation: (EtaProfiles) -> EtaProfiles) {
        if (loading || saving || running || importingAttachment) return
        saving = true
        notice = null
        viewModelScope.launch {
            val saved = try {
                withinStore { store.changeProfiles(operation) }
            } finally {
                saving = false
            }
            saved.fold(onSuccess = {
                updateProfiles(it)
                onSaved()
            }, onFailure = {
                if (it is ProfileEditRejected) {
                    updateProfiles(it.current)
                    notice = R.string.eta_chat_config_invalid
                } else notice = R.string.eta_chat_storage_error
            })
        }
    }

    fun newConversation() {
        if (running || saving || loading || importingAttachment) return
        revision = null
        activeConversationId = null
        workspace = null
        notice = null
        draft = ""
        attachments = emptyList()
        referenceImages = emptyList()
        referenceOverride = null
        cards = emptyList()
        streamed = ""
        telemetry = null
        showTranscript(emptyList())
    }

    fun selectConversation(id: String) {
        if (running || saving || loading || importingAttachment || conversations.none { it.id == id }) return
        saving = true
        loadingConversationId = id
        viewModelScope.launch {
            try {
                reloadConversation(id)
                draft = ""
                attachments = emptyList()
            } catch (_: Exception) {
                notice = R.string.eta_chat_storage_error
            } finally {
                loadingConversationId = null
                saving = false
            }
        }
    }

    fun clearHistory() {
        if (loading || saving || running || importingAttachment) return
        val id = activeConversationId ?: return
        saving = true
        notice = null
        viewModelScope.launch {
            try {
                val committed = withinStore { store.archive.save(id, revision, emptyList()) }.getOrThrow()
                conversations = committed.conversations
                showSnapshot(null, EtaHistorySnapshot())
                cards = emptyList()
                streamed = ""
                telemetry = null
                attachments = emptyList()
            } catch (_: EtaHistoryConflict) {
                refreshAfterConflict(id)
            } catch (_: Exception) {
                notice = R.string.eta_chat_storage_error
            } finally {
                saving = false
            }
        }
    }

    fun addAttachment(uri: Uri) {
        if (loading) {
            pendingAttachmentUri = uri
            return
        }
        if (saving || running || importingAttachment || config == null) return
        if (attachments.size >= ETA_ATTACHMENT_COUNT) {
            notice = R.string.eta_chat_attach_limit
            return
        }
        importingAttachment = true
        httpStatus = null
        notice = null
        importJob = viewModelScope.launch {
            try {
                val next = loadEtaAttachment(attachmentContext, uri)
                val all = attachments + next
                notice = attachmentNotice(all, config?.provider, profiles)
                if (notice == null) attachments = all
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: EtaAttachmentLoadException) {
                notice = when (failure.reason) {
                    EtaAttachmentFailure.Unsupported -> R.string.eta_chat_attach_unsupported
                    EtaAttachmentFailure.TooLarge -> R.string.eta_chat_attach_too_large
                    EtaAttachmentFailure.Unreadable -> R.string.eta_chat_attach_unreadable
                }
            } catch (_: Exception) {
                notice = R.string.eta_chat_attach_unreadable
            } finally {
                importingAttachment = false
                importJob = null
            }
        }
    }

    fun removeAttachment(attachment: EtaAttachment) {
        if (running || importingAttachment) return
        attachments = attachments.filter { it !== attachment }
        if (notice in setOf(R.string.eta_chat_attach_image_unavailable, R.string.eta_chat_attach_limit, R.string.eta_chat_attach_key_in_file)) notice = null
    }

    fun attachReferenceToNextReply() {
        if (canUseReference) referenceOverride = !willReuseReference
    }

    fun forgetReference() {
        if (!canChooseOptions || referenceImages.isEmpty()) return
        val id = activeConversationId ?: return
        val expected = revision
        saving = true
        viewModelScope.launch {
            try {
                withinStore { store.archive.replaceReference(id, expected, emptyList()) }.getOrThrow()
                referenceImages = emptyList()
                referenceOverride = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: EtaHistoryConflict) {
                refreshAfterConflict(id)
            } catch (_: Exception) {
                notice = R.string.eta_chat_storage_error
            } finally {
                saving = false
            }
        }
    }

    private fun attachmentNotice(items: List<EtaAttachment>, provider: EtaProviderId?, credentials: List<EtaConfig>): Int? {
        val images = items.filterIsInstance<EtaAttachment.Image>()
        val texts = items.filterIsInstance<EtaAttachment.Text>()
        if (images.isNotEmpty() && provider == EtaProviderId.DEEPSEEK) return R.string.eta_chat_attach_image_unavailable
        if (items.size > ETA_ATTACHMENT_COUNT || images.size > ETA_ATTACHMENT_IMAGE_COUNT) return R.string.eta_chat_attach_limit
        if (images.sumOf { it.jpeg.size } > ETA_ATTACHMENT_IMAGE_BYTES || texts.sumOf { it.content.encodeToByteArray().size } > ETA_ATTACHMENT_TEXT_BYTES) {
            return R.string.eta_chat_attach_too_large
        }
        if (credentials.any { profile -> items.any { profile.hasSecretIn(it.name) || (it is EtaAttachment.Text && profile.hasSecretIn(it.content)) } }) {
            return R.string.eta_chat_attach_key_in_file
        }
        return null
    }

    fun send() {
        val current = config ?: return
        val prompt = draft.trim()
        val pending = attachments
        if (loading || saving || running || importingAttachment || (prompt.isEmpty() && pending.isEmpty())) return
        val explicitReference = referenceOverride
        val previousReference = referenceImages
        val reusingReference = willReuseReference
        val freshReference = pending.filterIsInstance<EtaAttachment.Image>().takeIf { it.isNotEmpty() }
        val outgoing = if (reusingReference) previousReference else pending
        if (profiles.any { it.hasSecretIn(prompt) }) {
            notice = R.string.eta_chat_key_in_message
            return
        }
        attachmentNotice(outgoing, current.provider, profiles)?.let { notice = it; return }

        val previousId = activeConversationId
        val id = previousId ?: UUID.randomUUID().toString()
        val prior = transcript
        val confirmedHomeContinuation = etaConfirmHomeContinuation(prior, prompt, outgoing.any { it is EtaAttachment.Image })
        val withPrompt = prior + EtaMessage("user", prompt, attachmentNames = outgoing.map(EtaAttachment::name))
        val route = entry
        val folder = workspace
        if (folder != null && profiles.any { it.hasSecretIn(folder) }) {
            notice = R.string.eta_chat_key_in_message
            return
        }
        val context = route.snapshot(runtime.widgets.layout.screen.key, runtime.widgets.activePage, runtime.themes.current?.title, runtime.linuxRunning, folder)
            .put("savedReferenceIncluded", reusingReference).put("continueExistingHomeRequest", confirmedHomeContinuation)
        var stopCause: EtaRunStopCause? = null
        val lease = EtaRunService.start(attachmentContext, route, id) { cause ->
            stopCause = cause
            runJob?.cancel()
        }
        if (lease == null) {
            notice = R.string.eta_run_start_failed
            return
        }
        tools.prepare(route, prompt, folder)
        running = true
        telemetry = EtaRunTelemetry(SystemClock.elapsedRealtime())
        httpStatus = null
        notice = null
        cards = emptyList()
        streamed = ""
        draft = ""
        attachments = emptyList()
        referenceOverride = null
        activeConversationId = id
        showTranscript(withPrompt)
        runJob = viewModelScope.launch {
            val fragments = StringBuilder()
            var persisted = prior
            var providerActivity = false
            var runRevision: String? = null
            var outcome = EtaRunOutcome.Failed
            suspend fun checkpoint(rows: List<EtaMessage>, inFlight: Boolean = true, images: List<EtaAttachment.Image>? = null) {
                withContext(NonCancellable) {
                    val committed = archiveOperation { store.archive.save(id, revision, rows, inFlight, initialWorkspace = folder, references = images) }
                    revision = committed.revision
                    runRevision = committed.revision.takeIf { inFlight }
                    conversations = committed.conversations
                    persisted = rows
                    if (images != null) referenceImages = images
                }
            }
            fun restoreDraft() {
                activeConversationId = previousId
                draft = prompt
                attachments = pending
                referenceOverride = explicitReference
            }
            suspend fun restoreAttachmentDraftIfUnstarted() {
                if (providerActivity || outgoing.isEmpty()) return
                if (persisted !== prior) {
                    val reset = runCatching {
                        checkpoint(prior, inFlight = false, images = previousReference.takeIf { freshReference != null })
                    }
                    if (reset.isFailure) return
                }
                restoreDraft()
            }
            try {
                if (withTimeoutOrNull(7_500L) { lease.awaitStarted() } != true) {
                    stopCause = EtaRunStopCause.PromotionFailed
                    throw CancellationException("Android did not acknowledge Eta foreground work")
                }
                val latest = withinStore { store.profiles() }.getOrNull()
                if (latest?.active != current) {
                    latest?.let(::updateProfiles)
                    showTranscript(prior)
                    restoreDraft()
                    notice = if (latest == null) R.string.eta_chat_storage_error else R.string.eta_chat_config_invalid
                    return@launch
                }
                if (latest.profiles.any { it.hasSecretIn(prompt) }) {
                    showTranscript(prior)
                    restoreDraft()
                    notice = R.string.eta_chat_key_in_message
                    return@launch
                }
                attachmentNotice(outgoing, current.provider, latest.profiles)?.let {
                    showTranscript(prior)
                    restoreDraft()
                    notice = it
                    return@launch
                }
                fun redact(text: String): String = latest.profiles.fold(text) { result, profile -> profile.redact(result) }
                val providerHistory = retainEtaTranscript(prior).mapNotNull { item ->
                    if (item.providerOrigin == current.provider) item
                    else if (item.role == "user" && (item.text.isNotBlank() || item.attachmentNames.isNotEmpty()) ||
                        item.role == "assistant" && item.text.isNotBlank()) item.copy(providerMessage = null)
                    else null
                }.map { row -> row.copy(text = redact(row.text), providerMessage = row.providerMessage?.let(::redact),
                    attachmentNames = row.attachmentNames.map(::redact)) }
                checkpoint(withPrompt, images = freshReference)
                val final = agent.run(current, providerHistory, prompt, context.toString(), attachments = outgoing,
                    confirmedHomeContinuation = confirmedHomeContinuation, onTranscript = { rows ->
                    if (rows.isNotEmpty()) providerActivity = true
                    val completed = rows.map {
                        it.copy(text = redact(it.text), providerMessage = it.providerMessage?.let(::redact), providerOrigin = current.provider)
                    }
                    checkpoint(withPrompt + completed)
                }) { event ->
                    withContext(Dispatchers.Main.immediate) {
                        when (event) {
                            is EtaEvent.Progress -> telemetry = telemetry?.let { prior -> prior.copy(round = event.round, phase = event.phase,
                                toolCount = event.toolCount, firstReply = if (event.phase == EtaPhase.FirstText) prior.firstReply ?: SystemClock.elapsedRealtime() else prior.firstReply,
                                summary = if (event.phase == EtaPhase.Requesting && event.round != prior.round) "" else prior.summary) }
                            is EtaEvent.Summary -> {
                                providerActivity = true
                                telemetry = telemetry?.let { row -> row.copy(summary = redact(row.summary + event.text).etaTextPrefix(3600)) }
                            }
                            is EtaEvent.Text -> {
                                if (event.delta.isNotEmpty()) providerActivity = true
                                fragments.append(event.delta.take(ETA_REPLY_LIMIT - fragments.length))
                                streamed = redact(fragments.toString())
                            }
                            is EtaEvent.ToolStarted -> {
                                providerActivity = true
                                archiveOperation { store.archive.checkRevision(id, revision) }
                                cards = (cards + EtaToolCard(event.name, EtaToolStatus.Running)).takeLast(32)
                            }
                            is EtaEvent.ToolFinished -> markTool(
                                event.name,
                                if (event.result.isError) EtaToolStatus.Failed else EtaToolStatus.Done,
                                redact(event.result.text).etaTextPrefix(900),
                            )
                        }
                    }
                }
                val answer = redact(final).etaTextPrefix(ETA_REPLY_LIMIT)
                if (answer.isNotBlank()) {
                    if (persisted.lastOrNull()?.let { it.role == "assistant" && it.text.isNotBlank() } != true) {
                        checkpoint(persisted + EtaMessage("assistant", answer, providerOrigin = current.provider))
                    }
                    showTranscript(persisted)
                    streamed = ""
                }
                outcome = EtaRunOutcome.Completed
            } catch (cancelled: CancellationException) {
                outcome = when (stopCause) {
                    EtaRunStopCause.PromotionFailed -> EtaRunOutcome.Failed
                    EtaRunStopCause.ServiceEnded -> EtaRunOutcome.Paused
                    else -> EtaRunOutcome.Stopped
                }
                restoreAttachmentDraftIfUnstarted()
                streamed = ""
                showTranscript(persisted)
                if (persisted === prior) restoreDraft()
                stopActiveTools(EtaToolStatus.Stopped)
                notice = when (stopCause) {
                    EtaRunStopCause.PromotionFailed -> R.string.eta_run_start_failed
                    EtaRunStopCause.ServiceEnded -> R.string.eta_run_interrupted
                    else -> R.string.eta_chat_cancelled
                }
                throw cancelled
            } catch (_: EtaHistoryConflict) {
                refreshAfterConflict(id)
                if (persisted === prior || activeConversationId == null) {
                    draft = prompt
                    attachments = pending
                }
            } catch (failure: Exception) {
                restoreAttachmentDraftIfUnstarted()
                streamed = ""
                showTranscript(persisted)
                if (persisted === prior) restoreDraft()
                stopActiveTools(EtaToolStatus.Failed)
                when (failure) {
                    is EtaRunLimitException -> {
                        outcome = EtaRunOutcome.Paused
                        notice = R.string.eta_chat_tool_limit
                    }
                    is EtaHistoryFull -> notice = R.string.eta_chat_history_full
                    is ArchiveFailure -> notice = R.string.eta_chat_storage_error
                    else -> reportProviderError(current.provider, failure)
                }
            } finally {
                withContext(NonCancellable) {
                    if (stopCause != EtaRunStopCause.ServiceEnded) {
                        runRevision?.let { marker -> withinStore { store.archive.finishRun(id, marker) } }
                    }
                }
                telemetry = telemetry?.copy(ended = SystemClock.elapsedRealtime(), outcome = outcome)
                running = false
                runJob = null
                lease.finish(outcome)
            }
        }
    }

    fun cancel() {
        runJob?.cancel()
        closeSurfaceJobs()
    }

    fun cancelSignIn() {
        loginJob?.cancel()
    }

    private fun closeSurfaceJobs() {
        cancelSignIn()
        importJob?.cancel()
        pendingAttachmentUri = null
    }

    private suspend fun reloadConversation(id: String) {
        val (all, snapshot, reference) = withinStore {
            Triple(store.archive.conversations(), store.archive.history(id), readReference(id))
        }.getOrThrow()
        conversations = all
        showSnapshot(id, snapshot, reference)
        cards = emptyList()
        streamed = ""
        telemetry = null
        notice = when {
            snapshot.revision == null -> R.string.eta_chat_history_changed
            snapshot.inFlight -> R.string.eta_run_interrupted
            else -> null
        }
    }

    private suspend fun refreshAfterConflict(id: String) {
        try {
            reloadConversation(id)
            notice = R.string.eta_chat_history_changed
        } catch (_: Exception) {
            notice = R.string.eta_chat_storage_error
        }
    }

    private fun readReference(id: String?): List<EtaAttachment.Image> =
        id?.let { runCatching { store.archive.reference(it) }.getOrDefault(emptyList()) }.orEmpty()

    private fun showSnapshot(id: String?, snapshot: EtaHistorySnapshot, reference: List<EtaAttachment.Image> = emptyList()) {
        activeConversationId = id.takeIf { snapshot.revision != null }
        revision = snapshot.revision
        workspace = snapshot.workspace
        referenceImages = if (activeConversationId == null) emptyList() else reference
        referenceOverride = null
        showTranscript(snapshot.messages)
    }

    private class ArchiveFailure(cause: Throwable) : Exception(cause)

    private suspend fun <T> archiveOperation(operation: () -> T): T = withinStore(operation).getOrElse { failure ->
        when (failure) {
            is EtaHistoryConflict, is EtaHistoryFull -> throw failure
            else -> throw ArchiveFailure(failure)
        }
    }

    private fun reportProviderError(provider: EtaProviderId, failure: Exception) {
        httpStatus = (failure as? EtaHttpException)?.status?.takeIf { it in 100..599 }
        notice = when {
            provider == EtaProviderId.CODEX && (httpStatus == 401 ||
                (failure as? EtaCodexAuthException)?.code in setOf("oauth_session_expired", "oauth_session_missing", "oauth_account_mismatch")) ->
                R.string.eta_chat_codex_reconnect_notice
            failure is EtaProviderTimeout -> R.string.eta_chat_provider_timeout
            failure is EtaPageNotCreated -> R.string.eta_chat_page_not_created
            httpStatus != null -> R.string.eta_chat_http_error
            else -> R.string.eta_chat_run_error
        }
    }

    private fun showTranscript(value: List<EtaMessage>) {
        transcript = value
        messages = etaDisplayHistory(value)
    }

    private fun markTool(name: String, status: EtaToolStatus, text: String) {
        val index = cards.indexOfFirst { it.name == name && it.status == EtaToolStatus.Running }
        if (index >= 0) cards = cards.toMutableList().apply { set(index, EtaToolCard(name, status, text.takeIf(String::isNotBlank))) }
    }

    private fun stopActiveTools(status: EtaToolStatus) {
        cards = cards.map { card ->
            when {
                card.status != EtaToolStatus.Running -> card
                status == EtaToolStatus.Stopped && card.name == "arch_install_package" -> card.copy(status = EtaToolStatus.PackageMayContinue)
                else -> card.copy(status = status)
            }
        }
    }

    private suspend fun <T> withinStore(operation: () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            Result.success(operation())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }
}

@StringRes
internal fun EtaToolStatus.label(): Int = when (this) {
    EtaToolStatus.Running -> R.string.eta_chat_tool_running
    EtaToolStatus.Done -> R.string.eta_chat_tool_done
    EtaToolStatus.Failed -> R.string.eta_chat_tool_error
    EtaToolStatus.Stopped -> R.string.eta_chat_tool_stopped
    EtaToolStatus.PackageMayContinue -> R.string.eta_chat_package_continues
}
