package dev.omalauncher.eta

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.omalauncher.R
import dev.omalauncher.Runtime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal enum class EtaToolStatus { Running, Done, Failed, Stopped, PackageMayContinue }
internal data class EtaToolCard(val name: String, val status: EtaToolStatus, val text: String? = null)

internal class EtaChatModel(context: Context, private val runtime: Runtime, private val entry: EtaLaunchContext) : ViewModel() {
    private val store = EtaChatStore(context, entry.target)
    private val codexAuth = EtaCodexAuth()
    private val codex = EtaCodexProvider(auth = codexAuth, onRefreshed = ::replaceCodexSession)
    private val agent = EtaAgent(LauncherEtaTools(runtime, context, entry), codex = codex)
    private var runJob: Job? = null
    private var loginJob: Job? = null
    private var transcript: List<EtaMessage> = emptyList()
    private var revision: String? = null
    private var signingInSession: EtaCodexSession? = null

    var config by mutableStateOf<EtaConfig?>(null)
        private set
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

    init {
        viewModelScope.launch {
            val saved = withinStore {
                val config = store.profiles()
                val sessions = store.archive.conversations()
                Triple(config, sessions, sessions.firstOrNull()?.let { store.archive.history(it.id) } ?: EtaHistorySnapshot())
            }
            saved.getOrNull()?.let { (settings, sessions, history) ->
                updateProfiles(settings)
                conversations = sessions
                showSnapshot(sessions.firstOrNull()?.id, history)
            } ?: run { notice = R.string.eta_chat_storage_error }
            loading = false
        }
    }

    fun configure(provider: EtaProviderId, model: String, newKey: String, onSaved: () -> Unit) {
        if (loading || saving || running) return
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

    fun forgetProfile(provider: EtaProviderId, onSaved: () -> Unit) = updateSaved(onSaved) { stored ->
        val remaining = stored.profiles.filter { it.provider != provider }
        val selected = stored.selected?.takeIf { id -> remaining.any { it.profileKey == id } } ?: remaining.firstOrNull()?.profileKey
        EtaProfiles(selected, remaining)
    }

    fun loginCodex(openBrowser: (Uri) -> Unit) {
        if (loading || saving || running) return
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
                val result = withinStore {
                    store.changeProfiles { stored ->
                        val sameAccount = stored.profiles.filter {
                            it.provider == EtaProviderId.CODEX &&
                                it.codex?.accountId == latest.accountId && it.codex.subject == latest.subject
                        }.map { it.copy(codex = latest) }
                        val options = (models.take(12).map { EtaConfig("", it.slug, EtaProviderId.CODEX, latest) } + sameAccount)
                            .distinctBy { it.profileKey }
                            .ifEmpty { listOf(EtaConfig("", "gpt-5.3-codex", EtaProviderId.CODEX, latest)) }
                        val picked = sameAccount.firstOrNull { it.profileKey == stored.selected } ?: options.first()
                        EtaProfiles(picked.profileKey, options + stored.profiles.filter { it.provider != EtaProviderId.CODEX })
                    }
                }.getOrThrow()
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
        if (loading || saving || running) return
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
        if (running || saving || loading) return
        revision = null
        activeConversationId = null
        notice = null
        draft = ""
        cards = emptyList()
        streamed = ""
        showTranscript(emptyList())
    }

    fun selectConversation(id: String) {
        if (running || saving || loading || conversations.none { it.id == id }) return
        saving = true
        viewModelScope.launch {
            try {
                reloadConversation(id)
                draft = ""
            } catch (_: Exception) {
                notice = R.string.eta_chat_storage_error
            } finally { saving = false }
        }
    }

    fun clearHistory() {
        if (loading || saving || running) return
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
            } catch (_: EtaHistoryConflict) {
                refreshAfterConflict(id)
            } catch (_: Exception) {
                notice = R.string.eta_chat_storage_error
            } finally {
                saving = false
            }
        }
    }

    fun send() {
        val current = config ?: return
        val prompt = draft.trim()
        if (loading || saving || running || prompt.isEmpty()) return
        if (profiles.any { it.hasSecretIn(prompt) }) {
            notice = R.string.eta_chat_key_in_message
            return
        }

        val previousId = activeConversationId
        val id = previousId ?: UUID.randomUUID().toString()
        val prior = transcript
        val withPrompt = prior + EtaMessage("user", prompt)
        val context = entry.snapshot(runtime.widgets.layout.screen.key, runtime.widgets.activePage, runtime.themes.current?.title, runtime.linuxRunning)
        running = true
        httpStatus = null
        notice = null
        cards = emptyList()
        streamed = ""
        draft = ""
        activeConversationId = id
        showTranscript(withPrompt)
        runJob = viewModelScope.launch {
            val fragments = StringBuilder()
            var persisted = prior
            suspend fun checkpoint(rows: List<EtaMessage>) {
                withContext(NonCancellable) {
                    val committed = archiveOperation { store.archive.save(id, revision, rows) }
                    revision = committed.revision
                    conversations = committed.conversations
                    persisted = rows
                }
            }
            try {
                val latest = withinStore { store.profiles() }.getOrNull()
                if (latest?.active != current) {
                    latest?.let(::updateProfiles)
                    activeConversationId = previousId
                    showTranscript(prior)
                    draft = prompt
                    notice = if (latest == null) R.string.eta_chat_storage_error else R.string.eta_chat_config_invalid
                    return@launch
                }
                if (latest.profiles.any { it.hasSecretIn(prompt) }) {
                    activeConversationId = previousId
                    showTranscript(prior)
                    draft = prompt
                    notice = R.string.eta_chat_key_in_message
                    return@launch
                }
                fun redact(text: String): String = latest.profiles.fold(text) { result, profile -> profile.redact(result) }
                val providerHistory = retainEtaTranscript(prior).mapNotNull { item ->
                    if (item.providerOrigin == current.provider) item
                    else if (item.role in setOf("user", "assistant") && item.text.isNotBlank()) item.copy(providerMessage = null)
                    else null
                }.map { row -> row.copy(text = redact(row.text), providerMessage = row.providerMessage?.let(::redact)) }
                checkpoint(withPrompt)
                val final = agent.run(current, providerHistory, prompt, context.toString(), onTranscript = { rows ->
                    val completed = rows.map {
                        it.copy(text = redact(it.text), providerMessage = it.providerMessage?.let(::redact), providerOrigin = current.provider)
                    }
                    checkpoint(withPrompt + completed)
                }) { event ->
                    withContext(Dispatchers.Main.immediate) {
                        when (event) {
                            is EtaEvent.Text -> {
                                fragments.append(event.delta.take(ETA_REPLY_LIMIT - fragments.length))
                                streamed = redact(fragments.toString())
                            }
                            is EtaEvent.ToolStarted -> {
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
            } catch (cancelled: CancellationException) {
                streamed = ""
                showTranscript(persisted)
                if (persisted === prior) {
                    activeConversationId = previousId
                    draft = prompt
                }
                stopActiveTools(EtaToolStatus.Stopped)
                notice = R.string.eta_chat_cancelled
                throw cancelled
            } catch (_: EtaHistoryConflict) {
                refreshAfterConflict(id)
                if (persisted === prior || activeConversationId == null) draft = prompt
            } catch (failure: Exception) {
                streamed = ""
                showTranscript(persisted)
                if (persisted === prior) {
                    activeConversationId = previousId
                    draft = prompt
                }
                stopActiveTools(EtaToolStatus.Failed)
                when (failure) {
                    is EtaHistoryFull -> notice = R.string.eta_chat_history_full
                    is ArchiveFailure -> notice = R.string.eta_chat_storage_error
                    else -> reportProviderError(current.provider, failure)
                }
            } finally {
                running = false
                runJob = null
            }
        }
    }

    fun cancel() {
        runJob?.cancel()
        loginJob?.cancel()
    }

    private suspend fun reloadConversation(id: String) {
        val (all, snapshot) = withinStore { store.archive.conversations() to store.archive.history(id) }.getOrThrow()
        conversations = all
        showSnapshot(id, snapshot)
        cards = emptyList()
        streamed = ""
        notice = if (snapshot.revision == null) R.string.eta_chat_history_changed else null
    }

    private suspend fun refreshAfterConflict(id: String) {
        try {
            reloadConversation(id)
            notice = R.string.eta_chat_history_changed
        } catch (_: Exception) {
            notice = R.string.eta_chat_storage_error
        }
    }

    private fun showSnapshot(id: String?, snapshot: EtaHistorySnapshot) {
        activeConversationId = id.takeIf { snapshot.revision != null }
        revision = snapshot.revision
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
