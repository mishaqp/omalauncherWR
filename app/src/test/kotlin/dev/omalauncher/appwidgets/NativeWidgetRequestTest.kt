package dev.omalauncher.appwidgets

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NativeWidgetRequestTest {
    private fun cli(vararg args: String) = NativeWidgetRequest.parse(androidWidgetCommand(args.toList()))

    @Test fun waitingForTheChatMayExtendOnlyItsOwnUnexpiredPreviewOnce() {
        var now = 0L
        val plans = NativeWidgetPlans<String> { now }
        val ticket = plans.preview("chat", "one")
        val unrelated = plans.preview("another", "two")
        now = 298_000
        assertTrue(runCatching { plans.forForeground("another", ticket.token) }.isFailure)
        assertSame(ticket, plans.forForeground("chat", ticket.token))
        now += 60_000
        assertSame(ticket, plans.forForeground("chat", ticket.token))
        assertTrue(runCatching { plans.forForeground("another", unrelated.token) }.isFailure)
        now += 70_000
        assertTrue(runCatching { plans.find("chat", ticket.token) }.isFailure)
    }

    @Test fun cliAndApiShareStrictWidgetParameters() {
        val fromShell = cli("preview", "--page", "3", "--widget", "slot", "--x", "0", "--y", "2", "--w", "4")
        assertEquals(NativeWidgetRequest.parse(JSONObject("""{"action":"preview","page":3,"widget_id":"slot","x":0,"y":2,"w":4}""")), fromShell)
        assertEquals("Clock 2", cli("list", "--query", "Clock 2").query)
        assertEquals("token", cli("apply", "token").plan)
        assertEquals("token", cli("status", "token").plan)
        assertEquals("weather", cli("preview", "--provider", "weather").provider)
        assertNull(cli("inspect").page)
    }

    @Test fun invalidArgumentsCannotChangeThePlanOrTarget() {
        for (command in listOf(
            "list --page 0", "preview", "preview --provider p --widget w", "inspect --x 2", "preview --provider p --x 0",
            "preview --widget w --w -1", "apply p --page 2", "apply", "status", "inspect --page 2 --page 3",
            "remove --widget w", "list --offset 4000000000", "preview --widget w --activity a", "preview --widget w --h 0",
        )) assertTrue(command, runCatching { cli(*command.split(' ').toTypedArray()) }.isFailure)
        for (value in listOf("1", 1.01, JSONObject.NULL, true)) {
            val args = JSONObject().put("action", "inspect").put("page", value)
            assertTrue(runCatching { NativeWidgetRequest.parse(args) }.isFailure)
        }
    }

    @Test fun retriesCanOnlyObserveTheCompletedPlacement() {
        val plans = NativeWidgetPlans<String> { 0 }
        val first = plans.preview("chat", "one")
        var installs = 0
        repeat(3) {
            val ticket = plans.find("chat", first.token)
            if (ticket.start()) {
                installs++
                ticket.finish(PlacementState.Placed)
            }
        }
        assertEquals(1, installs)
        assertEquals(PlacementState.Placed, first.state)
        val stale = plans.preview("chat", "two")
        assertTrue(stale.start())
        stale.finish(PlacementState.Stale)
        assertFalse(stale.start())
    }

    @Test fun issuedPlansArePrivateExpireAndCannotReplayEvenAfterCancellation() {
        var time = 0L
        val plans = NativeWidgetPlans<String> { time }
        val ticket = plans.preview("cli", "widget")
        assertTrue(runCatching { plans.find("api", ticket.token) }.isFailure)
        assertSame(ticket, plans.find("cli", ticket.token))
        assertTrue(ticket.start())
        assertFalse(ticket.start())
        repeat(30) { plans.preview("api", "more") }
        assertSame(ticket, plans.find("cli", ticket.token))
        ticket.finish(PlacementState.Cancelled)
        ticket.finish(PlacementState.Placed)
        assertTrue(ticket.done.isCompleted)
        assertEquals(PlacementState.Cancelled, ticket.state)
        assertFalse(ticket.start())
        val expired = plans.preview("api", "old")
        time += 300_000L
        assertTrue(runCatching { plans.find("api", expired.token) }.isFailure)
    }
}
