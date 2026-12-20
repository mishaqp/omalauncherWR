package dev.omalauncher.eta

import kotlinx.coroutines.CompletableDeferred

internal fun etaTaskCapacity(limit: Int, availableBytes: Long, lowMemory: Boolean): Int {
    val capacity = if (lowMemory) 1 else (availableBytes / (32L * 1024 * 1024)).coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
    return if (limit > 0) minOf(capacity, limit) else capacity
}

internal class EtaTaskScheduler(private val capacity: () -> Int) {
    internal class Ticket(val writer: Boolean) {
        internal var ready = CompletableDeferred<Unit>()
        val queued get() = !ready.isCompleted
        suspend fun await() = ready.await()
    }

    private val pending = ArrayList<Ticket>()
    private val running = mutableSetOf<Ticket>()
    private val parked = mutableSetOf<Ticket>()

    fun submit(writer: Boolean): Ticket = Ticket(writer).also {
        pending.add(it)
        drain()
    }

    fun park(ticket: Ticket): Boolean {
        if (ticket.writer || !running.remove(ticket)) return false
        parked.add(ticket)
        drain()
        return true
    }

    fun rejoin(ticket: Ticket): Boolean {
        if (!parked.remove(ticket)) return false
        ticket.ready = CompletableDeferred()
        pending.add(ticket)
        drain()
        return true
    }

    fun finish(ticket: Ticket) {
        parked.remove(ticket)
        if (pending.remove(ticket)) ticket.ready.cancel()
        running.remove(ticket)
        drain()
    }

    fun drain() {
        if (pending.isEmpty()) return
        val available = capacity()
        while (pending.isNotEmpty() && running.size < available) {
            val exclusive = running.any { it.writer }
            val index = if (exclusive) pending.indexOfFirst { !it.writer } else 0
            if (index < 0) return
            val ticket = pending.removeAt(index)
            running.add(ticket)
            ticket.ready.complete(Unit)
        }
    }
}

internal class EtaTaskSurfaces {
    private val owners = mutableSetOf<Any>()
    val visible get() = owners.isNotEmpty()

    fun update(owner: Any, visible: Boolean) {
        if (visible) owners.add(owner) else owners.remove(owner)
    }
}
