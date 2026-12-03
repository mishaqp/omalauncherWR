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
                val sessions = store.conversations()
                Triple(config, sessions, sessions.firstOrNull()?.let { store.history(it.id) }.orEmpty())
            }
            saved.getOrNull()?.let { (settings, sessions, history) ->
                updateProfiles(settings)
                conversations = sessions
                activeConversationId = sessions.firstOrNull()?.id
                showTranscript(history)
            } ?: run { notice = R.string.eta_chat_storage_error }
            loading = false
        }
    }

    fun configure(provider: EtaProviderId, model: String, newKey: String, onSaved: () -> Unit) {
        if (loading || saving || running) return
        val name = model.trim()
        val existing = profiles.firstOrNull { it.provider == provider }
        val session = existing?.codex.takeIf { provider == EtaProviderId.CODEX }
        val key = if (provider == EtaProviderId.CODEX) "" else newKey.trim().ifEmpty { existing?.apiKey.orEmpty() }
        if (name.length !in 1..ETA_MODEL_ID_LIMIT || (provider != EtaProviderId.CODEX && key.length !in 12..ETA_KEY_LIMIT) ||
            (provider == EtaProviderId.CODEX && session == null) ||
            (name + key).any { it.isWhitespace() || it.isISOControl() }
        ) {
            notice = R.string.eta_chat_config_invalid
            return
        }
        val profile = EtaConfig(key, name, provider, session)
        updateSaved(onSaved) { stored ->
            val other = stored.profiles.filter { it.profileKey != profile.profileKey }.map {
                if (it.provider != provider || provider == EtaProviderId.CODEX) it else it.copy(apiKey = key)
            }
            EtaProfiles(profile.profileKey, listOf(profile) + other)
        }
    }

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
                val models = runCatching { codex.models(session) }.getOrElse { failure ->
                    if (failure is CancellationException) throw failure
                    emptyList()
                }
                val latest = signingInSession ?: session
                val options = models.take(12).map { EtaConfig("", it.slug, EtaProviderId.CODEX, latest) }
                    .ifEmpty { listOf(EtaConfig("", "gpt-5.3-codex", EtaProviderId.CODEX, latest)) }
                val result = withinStore {
                    store.changeProfiles { stored ->
                        val picked = options.first()
                        EtaProfiles(picked.profileKey, options + stored.profiles.filter { it.provider != EtaProviderId.CODEX })
                    }
                }.getOrThrow()
                updateProfiles(result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = R.string.eta_chat_run_error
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
            saved.getOrNull()?.let {
                updateProfiles(it)
                onSaved()
            } ?: run { notice = R.string.eta_chat_storage_error }
        }
    }

    fun newConversation() {
        if (running || saving || loading) return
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
                withinStore { store.history(id) }.getOrNull()?.let {
                    activeConversationId = id
                    draft = ""
                    cards = emptyList()
                    streamed = ""
                    showTranscript(it)
                } ?: run { notice = R.string.eta_chat_storage_error }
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
                withinStore { store.saveHistory(id, emptyList()) }.getOrNull()?.let {
                    conversations = it
                    activeConversationId = null
                    showTranscript(emptyList())
                    cards = emptyList()
                    streamed = ""
                } ?: run { notice = R.string.eta_chat_storage_error }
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

        val id = activeConversationId ?: UUID.randomUUID().toString()
        val prior = transcript
        val withPrompt = retainEtaTranscript(prior + EtaMessage("user", prompt))
        val context = entry.snapshot(runtime.widgets.layout.screen.key, runtime.widgets.activePage, runtime.themes.current?.title, runtime.linuxRunning)
        running = true
        notice = null
        cards = emptyList()
        streamed = ""
        draft = ""
        activeConversationId = id
        showTranscript(withPrompt)
        runJob = viewModelScope.launch {
            val fragments = StringBuilder()
            var completed = emptyList<EtaMessage>()
            try {
                val latest = withinStore { store.profiles() }.getOrNull()
                if (latest?.active != current) {
                    latest?.let(::updateProfiles)
                    showTranscript(prior)
                    draft = prompt
                    notice = if (latest == null) R.string.eta_chat_storage_error else R.string.eta_chat_config_invalid
                    return@launch
                }
                if (latest.profiles.any { it.hasSecretIn(prompt) }) {
                    showTranscript(prior)
                    draft = prompt
                    notice = R.string.eta_chat_key_in_message
                    return@launch
                }
                fun redact(text: String): String = latest.profiles.fold(text) { result, profile -> profile.redact(result) }
                val providerHistory = prior.mapNotNull { item ->
                    if (item.providerOrigin == current.provider) item
                    else if (item.role in setOf("user", "assistant") && item.text.isNotBlank()) item.copy(providerMessage = null)
                    else null
                }.map { row -> row.copy(text = redact(row.text), providerMessage = row.providerMessage?.let(::redact)) }
                val index = withinStore { store.saveHistory(id, withPrompt) }.getOrNull()
                if (index == null) {
                    showTranscript(prior)
                    draft = prompt
                    notice = R.string.eta_chat_storage_error
                    return@launch
                }
                conversations = index
                val final = agent.run(current, providerHistory, prompt, context.toString(), onTranscript = { rows ->
                    completed = rows.map {
                        it.copy(text = redact(it.text), providerMessage = it.providerMessage?.let(::redact), providerOrigin = current.provider)
                    }
                    withContext(Dispatchers.IO) { store.saveHistory(id, retainEtaTranscript(withPrompt + completed)) }
                }) { event ->
                    withContext(Dispatchers.Main.immediate) {
                        when (event) {
                            is EtaEvent.Text -> {
                                fragments.append(event.delta.take(ETA_REPLY_LIMIT - fragments.length))
                                streamed = redact(fragments.toString())
                            }
                            is EtaEvent.ToolStarted -> {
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
                    val records = if (completed.lastOrNull()?.let { it.role == "assistant" && it.text.isNotBlank() } == true) completed
                    else completed + EtaMessage("assistant", answer, providerOrigin = current.provider)
                    val complete = retainEtaTranscript(withPrompt + records)
                    showTranscript(complete)
                    streamed = ""
                    withinStore { store.saveHistory(id, complete) }.getOrNull()?.let { conversations = it }
                        ?: run { notice = R.string.eta_chat_storage_error }
                }
            } catch (cancelled: CancellationException) {
                if (completed.isNotEmpty()) showTranscript(retainEtaTranscript(withPrompt + completed))
                stopActiveTools(EtaToolStatus.Stopped)
                notice = R.string.eta_chat_cancelled
                throw cancelled
            } catch (failure: Exception) {
                if (completed.isNotEmpty()) showTranscript(retainEtaTranscript(withPrompt + completed))
                stopActiveTools(EtaToolStatus.Failed)
                httpStatus = (failure as? EtaHttpException)?.status?.takeIf { it in 100..599 }
                notice = if (httpStatus == null) R.string.eta_chat_run_error else R.string.eta_chat_http_error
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

    private fun showTranscript(value: List<EtaMessage>) {
        transcript = value
        messages = retainEtaHistory(value)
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
