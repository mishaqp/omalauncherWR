package dev.omalauncher.eta

import android.content.Context
import androidx.annotation.MainThread
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import dev.omalauncher.Runtime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import org.json.JSONObject

internal data class EtaChatSeed(
    val localChat: EtaLocalChat? = null,
    val profileKey: String? = null,
    val workspace: String? = null,
    val restoreLegacyDraft: Boolean = true,
    val initialDraft: EtaDraft? = null,
    val initialFocus: EtaChatFocus? = null,
    val codexCatalogue: EtaConsoleCatalogue? = null,
)

internal fun etaLegacyComposerKey(target: String?, conversationId: String?): String =
    JSONObject().put("target", target ?: JSONObject.NULL)
        .put("conversation", conversationId ?: JSONObject.NULL).toString()

internal fun <T> etaReadChatPart(read: () -> T): Result<T> = try {
    Result.success(read())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}

@MainThread
internal class EtaChatDirectory(
    private val readHistory: () -> List<EtaConversationSummary>,
    private val readDrafts: () -> List<EtaConversationSummary>,
) {
    private var archived by mutableStateOf<List<EtaConversationSummary>>(emptyList())
    private var savedDrafts by mutableStateOf<List<EtaConversationSummary>>(emptyList())
    private val live = mutableStateMapOf<String, EtaConversationSummary>()
    private val status = mutableStateMapOf<String, EtaHistoryStatus>()
    private var generation = 0
    private val draftWrites = Mutex()
    private var draftGeneration = 0
    private val archivedById by derivedStateOf { archived.associateBy { it.id } }

    val conversations: List<EtaConversationSummary> by derivedStateOf {
        val drafts = LinkedHashMap(live)
        for (row in savedDrafts) drafts.putIfAbsent(row.id, row)
        buildList {
            for (row in archived) {
                val preview = drafts.remove(row.id)?.preview
                add(if (preview.isNullOrBlank()) row else row.copy(preview = preview))
            }
            addAll(drafts.values)
        }
    }

    fun canPin(id: String): Boolean = id in archivedById

    fun title(id: String): String? = archivedById[id]?.title
        ?: "".takeIf { id in live || savedDrafts.any { it.id == id } }

    suspend fun saveDraft(write: () -> List<EtaConversationSummary>): Result<Unit> = draftWrites.withLock {
        withContext(Dispatchers.IO) { etaReadChatPart(write) }.map {
            draftGeneration++
            savedDrafts = it
        }
    }

    fun showDraft(id: String, preview: String?, credentials: List<EtaConfig> = emptyList()) {
        if (preview == null) live.remove(id)
        else {
            val safe = credentials.fold(preview) { text, profile -> profile.redact(text) }
            live[id] = EtaConversationSummary(id, "", safe.etaTextPrefix(140))
        }
    }

    fun historyStatus(id: String): EtaHistoryStatus? = status[id]

    fun updateStatus(id: String, value: EtaHistoryStatus?) {
        if (value == null) status.remove(id)
        else status[id] = value
    }

    fun acknowledge(id: String) {
        if (status[id] == EtaHistoryStatus.Ready) status.remove(id)
    }

    suspend fun refresh() {
        val expected = ++generation
        val draftsAtStart = draftGeneration
        val rows = withContext(Dispatchers.IO) {
            etaReadChatPart(readHistory) to etaReadChatPart(readDrafts)
        }
        if (generation == expected) {
            rows.first.onSuccess { archived = it }
            val drafts = rows.second.takeIf { draftsAtStart == draftGeneration }
            drafts?.onSuccess { savedDrafts = it }
            val failure = rows.first.exceptionOrNull() ?: drafts?.exceptionOrNull()
            if (failure != null) throw failure
        }
    }
}

@MainThread
internal object EtaChatSessions {
    val standby = EtaConsoleStandby()
    private data class Key(val target: String?, val conversationId: String)
    private class Slot(override val viewModelStore: ViewModelStore, val model: EtaChatModel) : ViewModelStoreOwner

    private val directories = mutableMapOf<String?, WeakReference<EtaChatDirectory>>()
    private val sessions = EtaSessionPool<Key, Slot>(12, { it.model.canEvict }, {
        it.model.releaseSession()
        it.viewModelStore.clear()
    })
    var savedProfiles by mutableStateOf<EtaProfiles?>(null)
        private set

    fun updateProfiles(value: EtaProfiles) {
        savedProfiles = value
    }

    suspend fun recentId(context: Context, target: String?): String? = withContext(Dispatchers.IO) {
        val store = EtaChatStore(context.applicationContext, target)
        etaReadChatPart(store::draftConversations).getOrNull()?.firstOrNull()?.id?.let { return@withContext it }
        val prefs = context.getSharedPreferences("eta-composer-drafts", Context.MODE_PRIVATE)
        if (!prefs.getString(etaLegacyComposerKey(target, null), null).isNullOrEmpty()) null
        else store.archive.conversations().firstOrNull()?.id
    }

    fun open(context: Context, runtime: Runtime, entry: EtaLaunchContext, id: String, seed: EtaChatSeed): EtaChatModel =
        sessions.get(Key(entry.target, id)) {
            directories.entries.removeAll { it.value.get() == null }
            val app = context.applicationContext
            val store = EtaChatStore(app, entry.target)
            val directory = directories[entry.target]?.get()
                ?: EtaChatDirectory(store.archive::conversations, store::draftConversations).also { directories[entry.target] = WeakReference(it) }
            val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    EtaChatModel(app, runtime, entry, id, seed, store, directory) as T
            }
            Slot(owner.viewModelStore, ViewModelProvider(owner, factory)[EtaChatModel::class.java])
        }.model
}
