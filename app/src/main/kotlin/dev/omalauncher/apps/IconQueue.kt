package dev.omalauncher.apps

import androidx.annotation.MainThread
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@MainThread
internal class IconQueue(private val first: Set<String>) {
    private val priority = ArrayDeque<suspend () -> Unit>()
    private val remaining = ArrayDeque<suspend () -> Unit>()

    fun add(key: String, load: suspend () -> Unit) {
        if (key in first) priority.addLast(load) else remaining.addLast(load)
    }

    suspend fun load() = coroutineScope {
        repeat(minOf(WORKERS, priority.size + remaining.size)) {
            launch {
                while (isActive) {
                    val next = priority.removeFirstOrNull() ?: remaining.removeFirstOrNull() ?: break
                    next()
                }
            }
        }
    }

    companion object {
        const val WORKERS = 4
    }
}
