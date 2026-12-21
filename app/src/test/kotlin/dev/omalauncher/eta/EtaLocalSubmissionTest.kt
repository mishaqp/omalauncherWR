package dev.omalauncher.eta

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EtaLocalSubmissionTest {
    private val chat = "1737e80a-7285-49c7-aec9-485abc5adff1"
    private val thread = "55555555-2222-4333-8444-555555555555"
    private val request = "11111111-2222-4333-8444-555555555555"
    private val quote = requireNotNull(etaQuote(listOf(EtaMessage("assistant", "Quoted source")), 0))
    private val file = EtaAttachment.Text("notes.txt", "Full text, including line breaks\nЗаметки")
    private val draft = EtaDraft("Inspect this file", listOf(file), referenceOverride = false, quote = quote)

    @Test fun anOccupiedTerminalNeverReachesTheHistoryCheckpointOrConsumesAnEditedDraft() = runBlocking {
        val data = mutableMapOf<String, ByteArray>()
        fun storage() = EtaDraftStorage("history.bin", data, { name, _ -> data[name] }, { name, bytes -> data[name] = bytes },
            { data.remove(it) }, { data.keys.toList() })
        for (agent in EtaConsoleAgent.entries) {
            val submission = EtaLocalSubmission(draft)
            storage().save(chat, draft)
            val edited = draft.copy(text = "Also explain", attachments = listOf(file, file.copy(content = "New version")))
            var current = edited
            var ready = false
            val runtime = EtaLocalCodexRuntime({ true }, { ProcessBuilder("sh", "-c", "exit 75").start() }, { it.destroyForcibly() })
            val failure = runCatching {
                val resume = if (agent == EtaConsoleAgent.OpenCode) "ses_1234567890abABCDEFGHIJKLMN" else thread
                runtime.run(chat, resume, null, "Help", draft.text, draft.attachments, agent = agent, approve = { false },
                    onEvent = {
                        if (it is EtaLocalCodexEvent.Ready) ready = true
                        current = submission.consume(it, current) ?: current
                    })
            }.exceptionOrNull() as EtaLocalCodexFailure
            assertEquals("thread_busy", failure.reason)
            assertFalse(ready)
            storage().save(chat, submission.finish(ready, failure.reason, current) ?: current)
            assertEquals(edited, storage().load(chat))
        }
    }

    @Test fun confirmedValidationFailuresLeaveFilesAndQuoteIntactButUnknownDeliveryCannotBeReplayed() {
        for (reason in listOf("options_unavailable", "images_not_supported", "frame_too_large", "startup_timeout")) {
            val submission = EtaLocalSubmission(draft)
            assertNull(submission.consume(EtaLocalCodexEvent.Ready(thread), draft))
            assertNull(submission.finish(true, reason, draft))
            assertTrue(submission.pending)
        }
        val unknown = EtaLocalSubmission(draft)
        assertEquals(EtaDraft(), unknown.finish(true, "process_exited", draft))
        assertFalse(unknown.pending)
    }

    @Test fun durableTeamCheckpointKeepsTheNextDraftEvenIfTheLeaderNeverBecomesReady() {
        val submission = EtaLocalSubmission(draft)
        val next = file.copy(content = "Next file")
        val edited = draft.copy(text = "Next prompt", attachments = listOf(file, next))
        val remaining = requireNotNull(submission.onCheckpoint(team = true, ephemeral = false, current = edited))
        assertEquals("Next prompt", remaining.text)
        assertSame(next, remaining.attachments.single())
        assertNull(remaining.quote)
        assertFalse(submission.pending)
        assertNull(submission.finish(false, "startup_timeout", remaining))
        assertNull(submission.consume(EtaLocalCodexEvent.TurnSent, draft))
        assertEquals(EtaDraft(), EtaLocalSubmission(draft).onCheckpoint(true, false, draft))
    }

    @Test fun ordinaryAndEphemeralConsolesStillWaitForActualDelivery() {
        for ((team, ephemeral) in listOf(false to false, false to true, true to true)) {
            val submission = EtaLocalSubmission(draft)
            assertNull(submission.onCheckpoint(team, ephemeral, draft))
            assertTrue(submission.pending)
            assertNull(submission.finish(false, "thread_busy", draft))
            assertEquals(EtaDraft(), submission.consume(EtaLocalCodexEvent.TurnSent, draft))
        }
    }

    @Test fun onlyOriginalInputsAreConsumedOnceForBothConsoleProtocols() {
        for (event in listOf(EtaLocalCodexEvent.TurnSent, EtaLocalCodexEvent.Text("Qwen reply"))) {
            val submission = EtaLocalSubmission(draft)
            val nextFile = file.copy()
            val current = draft.copy(text = "Next", attachments = listOf(file, nextFile), quote = quote.copy(excerpt = "New quote"))
            val remaining = requireNotNull(submission.consume(event, current))
            assertEquals("Next", remaining.text)
            assertSame(nextFile, remaining.attachments.single())
            assertEquals(current.quote, remaining.quote)
            assertNull(submission.consume(EtaLocalCodexEvent.Done("Done"), remaining))
            assertNull(submission.finish(true, null, remaining))
        }
        assertFalse(EtaLocalCodexEvent.TurnSent.confirmsDelivery())
        assertTrue(EtaLocalCodexEvent.TurnAccepted.confirmsDelivery())
    }

    @Test fun reconnectCanRetryAfterBusyButNeverAfterTheHistoryCheckpointEvenIfTheProcessDies() {
        val queued = EtaQueuedMessage(request, draft.text, draft.attachments, quote, EtaQueueDelivery.OnReconnect)
        val prompt = EtaMessage("user", draft.text, requestId = request)
        assertTrue(queued.stillPending(emptyList()))
        assertFalse(queued.stillPending(listOf(prompt)))
        assertFalse(queued.copy(delivery = EtaQueueDelivery.VerifyDelivery).stillPending(emptyList()))
    }

    @Test fun aBusyReadbackCanRetryOnTheNextForegroundWithoutLoopingInTheCurrentOne() = runBlocking {
        val prompt = EtaMessage("user", draft.text, requestId = request)
        val history = EtaHistorySnapshot("rev", listOf(prompt), inFlight = true, localCodex = EtaLocalChat(thread))
        val key = requireNotNull(history.restartRequest())
        val surface = flowOf(null, key, null, key, null, key).restartChecksForSurface()
        assertEquals(listOf(key), surface.toList())
        assertEquals(listOf(key), surface.toList())
        assertNotEquals(key, history.copy(revision = "other").restartRequest())
        assertNotEquals(key, history.copy(localCodex = EtaLocalChat(chat)).restartRequest())
        assertNotEquals(key, history.copy(messages = listOf(prompt.copy(requestId = chat))).restartRequest())
        assertNull(history.copy(inFlight = false).restartRequest())
        assertNull(history.copy(messages = listOf(prompt, EtaMessage("assistant", "Done"))).restartRequest())
        assertNull(history.copy(messages = listOf(prompt.copy(liveClarification = true))).restartRequest())
    }
}
