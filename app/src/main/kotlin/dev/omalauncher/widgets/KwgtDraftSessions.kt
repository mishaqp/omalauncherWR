package dev.omalauncher.widgets

import android.util.Log
import dev.omalauncher.storage.LauncherData
import java.io.File

internal class KwgtDraftSessions<T>(private val seed: (T) -> File?) {
    private val drafts = LinkedHashMap<String, T>()

    operator fun get(token: String): T? = drafts[token]

    fun remember(token: String, draft: T, running: String?) {
        if (drafts.size >= 24) drafts.keys.firstOrNull { it != running }?.let { expired ->
            drafts.remove(expired)?.let(seed)?.let(::discardKwgtEditSeed)
        }
        drafts[token] = draft
    }
}

internal fun discardKwgtEditSeed(dir: File) {
    runCatching { LauncherData.deleteTree(dir) }.onFailure { Log.w("KWGT", "cannot remove an expired edit seed", it) }
}
