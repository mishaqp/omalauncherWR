package dev.omalauncher.eta

import android.content.Context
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

internal enum class EtaToolStatus { Running, Done, Failed, Stopped, PackageMayContinue }
internal data class EtaToolCard(val name: String, val status: EtaToolStatus, val text: String? = null)

internal class EtaChatModel(context: Context, runtime: Runtime, target: String?) : ViewModel() {
    private val store = EtaChatStore(context, target)
    private val agent = EtaAgent(LauncherEtaTools(runtime, context, target))
    private var runJob: Job? = null

    var config by mutableStateOf<EtaConfig?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var saving by mutableStateOf(false)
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
            val savedConfig = withinStore { store.config() }
            val savedHistory = withinStore { store.history() }
            config = savedConfig.getOrNull()
            messages = savedHistory.getOrDefault(emptyList())
            if (savedConfig.isFailure || savedHistory.isFailure) notice = R.string.eta_chat_storage_error
            loading = false
        }
    }

    fun configure(model: String, newKey: String, onSaved: () -> Unit) {
        if (loading || saving || running) return
        val name = model.trim()
        val key = newKey.trim().ifEmpty { config?.apiKey.orEmpty() }
        if (name.length !in 1..ETA_MODEL_ID_LIMIT || key.length !in 12..ETA_KEY_LIMIT ||
            (name + key).any { it.isWhitespace() || it.isISOControl() }
        ) {
            notice = R.string.eta_chat_config_invalid
            return
        }
        writeConfig(EtaConfig(key, name), onSaved)
    }

    fun forgetKey(onSaved: () -> Unit) {
        if (loading || saving || running) return
        writeConfig(null, onSaved)
    }

    private fun writeConfig(value: EtaConfig?, onSaved: () -> Unit) {
        saving = true
        notice = null
        viewModelScope.launch {
            val saved = try {
                withinStore { store.saveConfig(value) }.isSuccess
            } finally {
                saving = false
            }
            if (saved) {
                config = value
                onSaved()
            } else notice = R.string.eta_chat_storage_error
        }
    }

    fun clearHistory() {
        if (loading || saving || running) return
        saving = true
        notice = null
        viewModelScope.launch {
            try {
                if (withinStore { store.saveHistory(emptyList()) }.isSuccess) {
                    messages = emptyList()
                    cards = emptyList()
                    streamed = ""
                } else notice = R.string.eta_chat_storage_error
            } finally {
                saving = false
            }
        }
    }

    fun send() {
        val current = config ?: return
        val prompt = draft.trim()
        if (loading || saving || running || prompt.isEmpty()) return
        if (current.apiKey in prompt) {
            notice = R.string.eta_chat_key_in_message
            return
        }

        val prior = retainEtaHistory(messages.map { row -> row.copy(text = redactEtaKey(row.text, current.apiKey)) })
        val withPrompt = retainEtaHistory(prior + EtaMessage("user", prompt))
        running = true
        notice = null
        cards = emptyList()
        streamed = ""
        draft = ""
        messages = withPrompt
        runJob = viewModelScope.launch {
            val fragments = StringBuilder()
            try {
                if (withinStore { store.saveHistory(withPrompt) }.isFailure) {
                    messages = prior
                    draft = prompt
                    notice = R.string.eta_chat_storage_error
                    return@launch
                }
                val final = agent.run(current, prior, prompt) { event ->
                    withContext(Dispatchers.Main.immediate) {
                        when (event) {
                            is EtaEvent.Text -> {
                                fragments.append(event.delta.take(ETA_REPLY_LIMIT - fragments.length))
                                streamed = redactEtaKey(fragments.toString(), current.apiKey)
                            }
                            is EtaEvent.ToolStarted -> {
                                cards = (cards + EtaToolCard(event.name, EtaToolStatus.Running)).takeLast(32)
                            }
                            is EtaEvent.ToolFinished -> markTool(
                                event.name,
                                if (event.result.isError) EtaToolStatus.Failed else EtaToolStatus.Done,
                                redactEtaKey(event.result.text.take(900 + current.apiKey.length), current.apiKey).take(900),
                            )
                        }
                    }
                }
                val answer = redactEtaKey(final, current.apiKey).take(ETA_REPLY_LIMIT)
                if (answer.isNotBlank()) {
                    val complete = retainEtaHistory(withPrompt + EtaMessage("assistant", answer))
                    messages = complete
                    streamed = ""
                    if (withinStore { store.saveHistory(complete) }.isFailure) notice = R.string.eta_chat_storage_error
                }
            } catch (cancelled: CancellationException) {
                stopActiveTools(EtaToolStatus.Stopped)
                notice = R.string.eta_chat_cancelled
                throw cancelled
            } catch (failure: Exception) {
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
