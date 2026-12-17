package dev.omalauncher.apps

import androidx.annotation.MainThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class Batched<K, V>(
    private val scope: CoroutineScope,
    private val nextFrame: suspend () -> Unit,
    private val write: (Map<K, V>) -> Unit,
) {
    private var pending = LinkedHashMap<K, V>()
    private var waiting: Job? = null

    @MainThread
    fun put(
        key: K,
        value: V,
        now: Boolean = false,
    ) {
        pending[key] = value
        when {
            now -> flush()
            waiting?.isActive != true ->
                waiting =
                    scope.launch {
                        nextFrame()
                        waiting = null
                        flush()
                    }
        }
    }

    @MainThread
    fun flush() {
        waiting?.cancel()
        waiting = null
        if (pending.isEmpty()) return
        val batch = pending
        pending = LinkedHashMap()
        write(batch)
    }
}
