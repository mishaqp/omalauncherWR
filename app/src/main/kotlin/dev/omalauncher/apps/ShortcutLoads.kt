package dev.omalauncher.apps

import androidx.annotation.MainThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

@MainThread
internal class ShortcutLoads<K>(private val scope: CoroutineScope) {
    private val loads = HashMap<K, Job>()

    operator fun contains(key: K) = key in loads

    fun cancelAll() {
        loads.values.toList().forEach { it.cancel() }
        loads.clear()
    }

    fun refresh(key: K, catalog: Job?, load: suspend () -> Unit) {
        val next = scope.launch(start = CoroutineStart.LAZY) {
            try {
                catalog?.join()
                load()
            } finally {
                loads.remove(key, coroutineContext.job)
            }
        }
        loads.put(key, next)?.cancel()
        next.start()
    }
}
