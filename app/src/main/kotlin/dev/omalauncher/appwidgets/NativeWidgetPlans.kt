package dev.omalauncher.appwidgets

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred

internal enum class PlacementState(val wire: String) {
    Preview("preview"), Waiting("awaiting_user"), Placed("placed"), Cancelled("cancelled"), Failed("failed"), Stale("stale"),
}

internal class NativeWidgetTicket<T>(val owner: String, val change: T, val expires: Long) {
    val token = UUID.randomUUID().toString()
    val done = CompletableDeferred<Unit>()
    var state = PlacementState.Preview
        private set

    fun start(): Boolean {
        if (state != PlacementState.Preview) return false
        state = PlacementState.Waiting
        return true
    }

    fun finish(outcome: PlacementState) {
        if (state != PlacementState.Waiting) return
        require(outcome != PlacementState.Preview && outcome != PlacementState.Waiting)
        state = outcome
        done.complete(Unit)
    }
}

internal class NativeWidgetPlans<T>(private val clock: () -> Long) {
    private val plans = linkedMapOf<String, NativeWidgetTicket<T>>()

    fun preview(owner: String, change: T): NativeWidgetTicket<T> {
        val now = clock()
        plans.values.removeAll { it.expires <= now && it.state != PlacementState.Waiting }
        if (plans.size >= 16) {
            val oldest = requireNotNull(plans.values.firstOrNull { it.state != PlacementState.Waiting }) {
                "Finish the pending widget setup first."
            }
            plans.remove(oldest.token)
        }
        val ticket = NativeWidgetTicket(owner, change, now + 300_000L)
        plans[ticket.token] = ticket
        return ticket
    }

    fun find(owner: String, token: String): NativeWidgetTicket<T> =
        requireNotNull(plans[token]?.takeIf { it.owner == owner && (it.expires > clock() || it.state == PlacementState.Waiting) }) {
            "Unknown or expired plan. Inspect the live grid before previewing again."
        }
}
