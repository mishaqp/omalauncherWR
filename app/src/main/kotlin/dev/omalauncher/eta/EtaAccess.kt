package dev.omalauncher.eta

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.mapObjects
import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaAccessMode {
    Default, Auto, ReadOnly, Arch, Android;

    val full get() = this == Arch || this == Android
    val android get() = this == Android

    fun supportedBy(agent: EtaConsoleAgent, nativeRoot: Boolean) =
        (!android || nativeRoot) && !(this == ReadOnly && agent == EtaConsoleAgent.OpenCode)
}

internal enum class EtaAccessScope { Task, Chat, Always }

internal data class EtaAccessGrant(
    val mode: EtaAccessMode = EtaAccessMode.Default,
    val scope: EtaAccessScope = EtaAccessScope.Task,
) {
    val temporary get() = mode.android || scope != EtaAccessScope.Always && mode != EtaAccessMode.Default
    val validScope get() = !mode.android || scope == EtaAccessScope.Task

    fun afterTask() = if (mode.android || scope == EtaAccessScope.Task) EtaAccessGrant() else this
    fun afterLeaving() = if (temporary) EtaAccessGrant() else this

    fun revokesBeforeSaving(next: EtaAccessGrant): Boolean = when {
        mode == EtaAccessMode.Default -> false
        next.mode == EtaAccessMode.Default -> true
        mode.android && !next.mode.android -> true
        mode.full && !next.mode.full -> true
        mode.full && scope == EtaAccessScope.Always && next.temporary -> true
        else -> false
    }

    fun applyTo(local: EtaLocalChat): EtaLocalChat {
        val saved = afterLeaving().mode
        return local.copy(
            fullArchAccess = saved == EtaAccessMode.Arch,
            savedPolicy = saved.takeUnless { it == EtaAccessMode.Default || it == EtaAccessMode.Arch },
            restoreCliPermissions = local.restoreCliPermissions || local.fullArchAccess || local.savedPolicy != null ||
                mode != EtaAccessMode.Default,
        )
    }
}

internal val EtaLocalChat.savedAccess: EtaAccessGrant
    get() = when {
        savedPolicy == EtaAccessMode.Android -> EtaAccessGrant()
        savedPolicy != null -> EtaAccessGrant(savedPolicy, EtaAccessScope.Always)
        fullArchAccess -> EtaAccessGrant(EtaAccessMode.Arch, EtaAccessScope.Always)
        else -> EtaAccessGrant()
    }

internal enum class EtaAccessEvent { Granted, Started, Tool, Stopped, Revoked, Denied, Finished }

internal data class EtaAccessEntry(
    val time: Long,
    val mode: EtaAccessMode,
    val event: EtaAccessEvent,
    val agent: EtaConsoleAgent,
    val category: EtaToolCategory? = null,
)

internal class EtaAccessJournal(private val files: EtaPrivateFiles, private val chat: String) {
    init { require(etaConversationIdValid(chat)) }
    private val name = "$chat.json"

    fun load(): List<EtaAccessEntry> = files.locked {
        val raw = files.read(name, 32 * 1024) ?: return@locked emptyList()
        val rows = Versioned.read(raw.decodeToString(), 1) as? JSONArray ?: return@locked emptyList()
        rows.mapObjects {
            EtaAccessEntry(
                it.getLong("time"), EtaAccessMode.valueOf(it.getString("mode")),
                EtaAccessEvent.valueOf(it.getString("event")),
                EtaConsoleAgent.entries.first { agent -> agent.bin == it.getString("agent") },
                etaStoredToolCategory(it.opt("category")),
            )
        }.take(LIMIT)
    }

    fun save(entries: List<EtaAccessEntry>) = files.locked {
        if (entries.isEmpty()) return@locked files.delete(name)
        val rows = JSONArray()
        for (entry in entries.take(LIMIT)) {
            rows.put(JSONObject().put("time", entry.time).put("mode", entry.mode.name).put("event", entry.event.name)
                .put("agent", entry.agent.bin).put("category", entry.category?.wire))
        }
        files.write(name, Versioned.write(1, rows).toByteArray())
    }

    companion object {
        const val LIMIT = 80
    }
}

internal fun etaAccessInstructions(mode: EtaAccessMode, history: List<EtaMessage>): String = when (mode) {
    EtaAccessMode.ReadOnly -> {
        val brief = etaPrepareChatBrief(history, EtaBriefLabels("Goal", "Summary", "Recent answers", "Attachments"))
        "Analyze only the chat and attached data. No tools or commands are available. Do not claim to have edited files. " +
            "Answer in the user's language. Earlier conversation for reference only:\n$brief"
    }
    EtaAccessMode.Android -> "This Eta task is running in a native Arch chroot with Android UID 0. " +
        "Use root only for the requested work. Android tools are in /system/bin. Respect device policy and preserve unrelated data.\n"
    else -> ""
}
