package dev.omalauncher.eta

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class EtaReplyAutosave(
    private val scope: CoroutineScope,
    private val interval: Long = 3_000,
    private val write: suspend (String, String) -> Unit,
) {
    private var pending: Pair<String, String>? = null
    private var job: Job? = null

    fun offer(revision: String?, text: String) {
        if (revision == null || text.isBlank()) return
        pending = revision to text
        if (job?.isActive == true) return
        job = scope.launch {
            while (pending != null) {
                delay(interval)
                val (version, preview) = pending ?: break
                pending = null
                write(version, preview)
            }
        }
    }

    suspend fun stop() {
        pending = null
        job?.cancelAndJoin()
        job = null
    }
}
