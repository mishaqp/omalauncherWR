package dev.omalauncher.eta

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class EtaArchLinkTest {
    private val first = UUID.randomUUID().toString()
    private val second = UUID.randomUUID().toString()

    @Test fun onlyInstalledAgentKindsAndValidTurnsAreAccepted() {
        assertEquals(EtaConsoleAgent.Codex, etaArchRequest(first, "codex", "Review the README")?.agent)
        assertEquals(EtaConsoleAgent.Qwen, etaArchRequest(first, "qwen", "Review the README")?.agent)
        assertNull(etaArchRequest(first, "bash", "Anything"))
        assertNull(etaArchRequest("../../a", "codex", "Anything"))
        assertNull(etaArchRequest(first, "codex", " "))
        assertNull(etaArchRequest(first, "qwen", "x".repeat(4097)))
    }

    @Test fun reasoningUsesTheExactOptionIdWithoutSelectingAModelOrSpeed() {
        assertTrue(etaArchRequest(first, "codex", "Hello")!!.settings.isEmpty)
        assertEquals(EtaConsoleSettings(reasoning = "ultra"),
            etaArchRequest(first, "codex", "Hello", reasoning = "ultra")?.settings)
        assertEquals(EtaConsoleSettings(reasoning = "very-high"),
            etaArchRequest(first, "qwen", "Hello", reasoning = "very-high")?.settings)
        for (invalid in listOf("", " high", "high ", "high\u0000", "x".repeat(257))) {
            assertNull(etaArchRequest(first, "qwen", "Hello", reasoning = invalid))
        }
    }

    @Test fun offerListsOnlyReasoningForTheCurrentModelAndCapsItsSize() {
        val active = EtaConsoleModelOptions("active", "Active", (1..50).map { EtaConsoleChoice("level-$it", "Level $it") })
        val other = EtaConsoleModelOptions("other", "Other", listOf(EtaConsoleChoice("unused", "Unused")))
        val catalogue = EtaConsoleCatalogue(listOf(other, active), EtaConsoleSettings(model = active.id))
        assertEquals((1..32).map { "level-$it" }, catalogue.etaArchReasoningLevels())
        assertTrue(catalogue.copy(current = EtaConsoleSettings()).etaArchReasoningLevels().isEmpty())
    }

    @Test fun carriesBoundedImageAndTextAsSeparateInputsForBothAgents() {
        val jpeg = byteArrayOf(-1, -40, -1, -39)
        for (agent in listOf("codex", "qwen")) {
            val request = etaArchRequest(first, agent, "Compare these", "screen.jpg", jpeg, "notes.txt", "Example\ntext")!!
            assertEquals("Compare these", request.prompt)
            assertArrayEquals(jpeg, (request.attachments[0] as EtaAttachment.Image).jpeg)
            assertEquals(EtaAttachment.Text("notes.txt", "Example\ntext"), request.attachments[1])
        }
        assertTrue(etaArchRequest(first, "codex", "Legacy request")!!.attachments.isEmpty())
    }

    @Test fun rejectsIncompleteOrOversizedAttachmentsWithoutDowngradingToTextOnly() {
        assertNull(etaArchRequest(first, "codex", "Hello", imageName = "missing.jpg"))
        assertNull(etaArchRequest(first, "qwen", "Hello", imageName = "fake.jpg", jpeg = byteArrayOf(1, 2, 3, 4)))
        assertNull(etaArchRequest(first, "codex", "Hello", imageName = "large.jpg", jpeg = ByteArray(256 * 1024 + 1)))
        assertNull(etaArchRequest(first, "codex", "Hello", textName = "../a", textFile = "Hello"))
        assertNull(etaArchRequest(first, "qwen", "Hello", textName = "a", textFile = "a\u0000b"))
        assertNull(etaArchRequest(first, "qwen", "Hello", textName = "a", textFile = "Я".repeat(8_193)))
    }

    @Test fun emitsStreamingTextAndOneFinalResult() = runBlocking {
        val events = mutableListOf<EtaArchEvent>()
        val finished = CompletableDeferred<Unit>()
        val bridge = EtaArchRuns(this, { true }) { request, delta ->
            assertEquals(EtaConsoleAgent.Qwen, request.agent)
            delta("Go")
            delta("od")
            "Good"
        }
        bridge.start("client", etaArchRequest(first, "qwen", "Hello")!!) {
            events += it
            if (it is EtaArchEvent.Done) finished.complete(Unit)
        }
        withTimeout(3_000) { finished.await() }
        assertEquals(listOf(EtaArchEvent.Started, EtaArchEvent.Text("Go"), EtaArchEvent.Text("od"), EtaArchEvent.Done("Good")), events)
    }

    @Test fun busyOrForeignClientCannotReplaceOrStopTheLiveTurn() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val seen = mutableListOf<EtaArchEvent>()
        val bridge = EtaArchRuns(this, { true }) { _, _ ->
            entered.complete(Unit)
            awaitCancellation()
        }
        bridge.start("client-a", etaArchRequest(first, "codex", "Wait here")!!) {
            seen += it
            if (it == EtaArchEvent.Stopped) stopped.complete(Unit)
        }
        withTimeout(3_000) { entered.await() }
        val other = mutableListOf<EtaArchEvent>()
        bridge.start("client-b", etaArchRequest(second, "codex", "Another turn")!!, other::add)
        assertEquals(listOf(EtaArchEvent.Failed("busy")), other)
        assertFalse(bridge.stop("client-b", first))
        assertFalse(bridge.stop("client-a", second))
        assertTrue(bridge.stop("client-a", first))
        withTimeout(3_000) { stopped.await() }
        assertEquals(listOf(EtaArchEvent.Started, EtaArchEvent.Stopped), seen)
    }

    @Test fun stoppedArchDoesNotStartAnAgent() = runBlocking {
        val seen = mutableListOf<EtaArchEvent>()
        val bridge = EtaArchRuns(this, { false }) { _, _ -> throw AssertionError("Arch is stopped") }
        bridge.start("client", etaArchRequest(first, "codex", "Hello")!!, seen::add)
        assertEquals(listOf(EtaArchEvent.Failed("arch_stopped")), seen)
    }

    @Test fun stoppingBeforeDispatchReleasesTheSlot() = runBlocking {
        val events = mutableListOf<EtaArchEvent>()
        val stopped = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val bridge = EtaArchRuns(this, { true }) { request, _ ->
            assertEquals(second, request.id)
            "Second turn"
        }
        bridge.start("client", etaArchRequest(first, "codex", "Cancel immediately")!!) {
            events += it
            if (it == EtaArchEvent.Stopped) stopped.complete(Unit)
        }
        assertTrue(bridge.stop("client", first))
        withTimeout(3_000) { stopped.await() }
        bridge.start("client", etaArchRequest(second, "codex", "New turn")!!) {
            events += it
            if (it is EtaArchEvent.Done) done.complete(Unit)
        }
        withTimeout(3_000) { done.await() }
        assertEquals(listOf(EtaArchEvent.Stopped, EtaArchEvent.Started, EtaArchEvent.Done("Second turn")), events)
    }
}
