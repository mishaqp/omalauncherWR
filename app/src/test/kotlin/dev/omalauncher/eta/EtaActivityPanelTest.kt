package dev.omalauncher.eta

import dev.omalauncher.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EtaActivityPanelTest {
    private fun command(detail: String?, status: EtaToolStatus = EtaToolStatus.Done) =
        EtaToolCard("commandExecution", status, detail)

    @Test fun theCompactListKeepsRunningFailedAndRecentActionsAheadOfEarlierWork() {
        val cards = listOf(command("read"), command("search"), command("preview", EtaToolStatus.Failed),
            command("docs"), command("listFiles"), command("verify", EtaToolStatus.Running))
        assertEquals(listOf(R.string.eta_activity_verify, R.string.eta_activity_preview, R.string.eta_activity_list),
            etaCompactActivity(cards).map { it.label })
        assertEquals(emptyList<EtaActivityGroup>(), etaCompactActivity(cards.take(3)))
    }

    @Test fun deliveryHintEndsOnceAReplyOrToolArrives() {
        val sent = EtaRunTelemetry(began = 1, image = EtaImageDelivery.Sent)
        assertEquals(true, sent.showImageDelivery())
        assertEquals(false, sent.copy(firstReply = 2).showImageDelivery())
        assertEquals(false, sent.copy(ended = 4).showImageDelivery())
        val trace = EtaRunTrace(1)
        trace.tool("read", EtaToolClassification(EtaToolCategory.Read), false, false, 2)
        assertEquals(false, sent.copy(trace = trace.snapshot()).showImageDelivery())
    }

    @Test fun apiActionsKeepTheirMeaningAfterCompletionAndReopening() {
        val listing = EtaToolCard("owl_list", EtaToolStatus.Running, category = EtaToolCategory.Docs)
        val finished = etaApplyToolUpdate(listOf(listing), EtaToolCard("owl_list", EtaToolStatus.Done, "guide content"))
        val restored = decodeEtaRunJournal(encodeEtaRunJournal(finished)).single()
        assertEquals(R.string.eta_activity_docs, restored.activityLabel())
        assertEquals("guide content", restored.activityOutput())
        assertEquals(R.string.eta_activity_list, restored.copy(category = null).activityLabel())
    }

    @Test fun cliActivityUsesLocalizedActionsWithoutExposingTokensOrOldCommands() {
        val actions = mapOf(
            "read" to R.string.eta_activity_read,
            "search" to R.string.eta_activity_search,
            "listFiles" to R.string.eta_activity_list,
            "verify" to R.string.eta_activity_verify,
            "write" to R.string.eta_chat_tool_files,
            "preview" to R.string.eta_activity_preview,
            "install" to R.string.eta_activity_install,
            "docs" to R.string.eta_activity_docs,
            "unknown" to R.string.eta_chat_tool_command,
        )
        for ((token, label) in actions) {
            val card = command(token)
            assertEquals(label, card.activityLabel())
            assertNull(card.activityOutput())
        }
        for (detail in listOf(null, "cat /root/private", "read\nprivate")) {
            assertEquals(R.string.eta_chat_tool_command, command(detail).activityLabel())
            assertNull(command(detail).activityOutput())
        }
    }

    @Test fun meaningfulResultsRemainExpandableAndAreNotClassifiedByTheirContent() {
        val result = EtaToolCard("arch_read_file", EtaToolStatus.Done, "write")
        assertEquals(R.string.eta_activity_read, result.activityLabel())
        assertEquals("write", result.activityOutput())
        assertEquals("widget.owl", result.copy(name = "fileChange", text = "widget.owl").activityOutput())
        assertEquals(R.string.eta_chat_tool_search, result.copy(name = "webSearch").activityLabel())
        val classified = result.copy(name = "mcpToolCall", text = "docs")
        assertEquals(R.string.eta_activity_docs, classified.activityLabel())
        assertNull(classified.activityOutput())
        assertEquals("source / tool", classified.copy(text = "source / tool").activityOutput())
    }

    @Test fun summaryKeepsErrorsAndRunningStepsSeparateWithoutChangingSearchPositions() {
        val cards = listOf(
            command("read"), command("verify", EtaToolStatus.Failed),
            EtaToolCard("owl_read", EtaToolStatus.Done, "source"),
            command("verify", EtaToolStatus.Running), command("verify"),
        )
        val original = cards.toList()
        assertEquals(listOf(
            EtaActivityGroup(R.string.eta_activity_verify, EtaToolStatus.Running, 1),
            EtaActivityGroup(R.string.eta_activity_verify, EtaToolStatus.Failed, 1),
            EtaActivityGroup(R.string.eta_activity_read, EtaToolStatus.Done, 2),
            EtaActivityGroup(R.string.eta_activity_verify, EtaToolStatus.Done, 1),
        ), etaActivityGroups(cards))
        assertEquals(original, cards)
    }

    @Test fun qwenProgressDoesNotWaitForACodexTurnAcceptance() {
        val starting = EtaRunTelemetry(began = 1)
        val ready = starting.copy(agentReady = 2, qwenOpen = EtaQwenSessionOpen.Reused)
        val sent = ready.copy(turnSent = 3)
        val thinking = sent.copy(firstCliActivity = 4)
        fun status(run: EtaRunTelemetry) =
            etaLiveWorkStatus(null, run, emptyList(), false, false, EtaConsoleAgent.Qwen)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_activity_start_qwen), status(starting))
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_codex_sending), status(ready))
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_codex_waiting_for_model), status(sent))
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_chat_status_running), status(thinking))
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_chat_model_replying),
            status(thinking.copy(firstReply = 5, phase = EtaPhase.FirstText)))
    }

    @Test fun screenStagesAndApiWaitAreVisibleButApprovalTakesPriority() {
        val api = EtaRunTelemetry(began = 1, round = 1, phase = EtaPhase.Requesting)
        fun status(run: EtaRunTelemetry, waiting: Boolean = false) =
            etaLiveWorkStatus(null, run, emptyList(), waiting, false)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_codex_waiting_for_model), status(api))
        val preview = api.copy(screenStage = EtaReviewStage.Render)
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_screen_rendering), status(preview))
        assertEquals(EtaLiveWorkStatus.Label(R.string.eta_chat_status_wait), status(preview, waiting = true))
    }
}
