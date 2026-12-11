package dev.omalauncher.eta

import java.util.UUID
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaHistorySearchTest {
    private val id = "11111111-2222-4333-8444-555555555555"
    private val other = "22222222-2222-4333-8444-555555555555"

    private class Files {
        val data = linkedMapOf<String, String>()
        val reads = mutableListOf<String>()

        fun archive(history: String = ETA_GENERAL_HISTORY_NAME, writable: Boolean = true) = EtaConversationArchive(
            history, { name, _ -> reads += name; data[name] },
            { name, contents -> check(writable); data[name] = contents },
            { name -> check(writable); data.remove(name) },
        )

        fun search(query: String, knownTargets: List<String> = emptyList(), active: () -> Unit = {}): List<EtaHistoryHit> =
            searchEtaHistory(query, etaHistoryScopes(data.keys, knownTargets), { archive(it.historyName, writable = false) }, active)
    }

    @Test fun findsBodyBeyondThePreviewAndReturnsTheDisplayIndex() {
        val files = Files()
        val body = "Filler text. ".repeat(900) + "Ünique\n    proof lives here." + " More content.".repeat(30)
        val visible = EtaMessage("assistant", body)
        files.archive().save(id, null, listOf(
            EtaMessage("user", "Unrelated opening", providerMessage = "private provider block"),
            EtaMessage("tool", "private raw tool data"),
            visible.copy(providerMessage = "undisplayed wire text", providerOrigin = EtaProviderId.DEEPSEEK),
            EtaMessage("user", "   "),
            EtaMessage("assistant", "Unrelated last answer"),
        ))

        val hit = files.search("  üNIQUE proof  ").single()
        assertEquals(id, hit.conversationId)
        assertEquals(1, hit.messageIndex)
        assertEquals("Unrelated opening", hit.title)
        assertEquals("Ünique proof", hit.snippet.substring(hit.snippetMatch))
        assertEquals(EtaHistoryMatch.Message, hit.kind)
        assertEquals(etaHistoryMessageKey(visible), hit.messageKey)
        assertTrue(hit.snippet.startsWith("…") && hit.snippet.endsWith("…"))
        assertTrue(hit.snippet.length <= 154)
        for (hidden in listOf("private provider block", "private raw tool data", "undisplayed wire text")) {
            assertTrue(files.search(hidden).isEmpty())
        }
    }

    @Test fun localizedConversationLabelsAndUnsentDraftPreviewsStaySearchable() {
        val saved = EtaConversationSummary(id, "omalauncher kwgt capture clock.owl", "Ready")
        val draft = EtaConversationSummary(other, "", "Draft with a\n new clue")
        assertTrue(etaHistorySummaryMatches(saved, "Captura del relój", etaHistoryQuery("Relój")))
        assertTrue(etaHistorySummaryMatches(draft, "New chat", etaHistoryQuery("NEW CLUE")))
        assertFalse(etaHistorySummaryMatches(saved, "Captura del relój", etaHistoryQuery("  ")))
    }

    @Test fun summariesAreImmediatelyAvailableAndOnlyReplacedByHitsInTheSameScope() {
        val files = Files()
        val widget = etaHistoryName("calendar.owl")
        files.archive(widget).save(id, null, listOf(EtaMessage("user", "Meeting")))
        val summaries = listOf(EtaConversationSummary(id, "Meeting", ""), EtaConversationSummary(other, "", "Meeting draft"))
        assertEquals(summaries, etaHistorySummaryCandidates(summaries, ETA_GENERAL_HISTORY_NAME, null))
        val hits = files.search("meeting", listOf("calendar.owl"))
        assertEquals(summaries, etaHistorySummaryCandidates(summaries, ETA_GENERAL_HISTORY_NAME, hits))
        assertEquals(listOf(summaries.last()), etaHistorySummaryCandidates(summaries, widget, hits))
    }

    @Test fun findsAnAttachmentOnlyMessageAndTheExactSavedToolCard() {
        val files = Files()
        files.archive().save(id, null, listOf(
            EtaMessage("user", "Please inspect this"),
            EtaMessage("user", "", attachmentNames = listOf("quarterly-zebra.csv")),
            EtaMessage("activity", "", journal = listOf(
                EtaToolCard("First tool", EtaToolStatus.Done, "nothing unusual"),
                EtaToolCard("Second tool", EtaToolStatus.Done, "The retained result has a Glint token."),
            )),
        ))

        val attachment = files.search("ZEBRA.CSV").single()
        assertEquals(1, attachment.messageIndex)
        assertEquals(EtaHistoryMatch.Attachment, attachment.kind)
        assertEquals("quarterly-zebra.csv", attachment.snippet)
        val tool = files.search("glint").single()
        assertEquals(2, tool.messageIndex)
        assertEquals(EtaHistoryMatch.Tool, tool.kind)
        assertEquals(1, tool.toolIndex)
        assertEquals("Glint", tool.snippet.substring(tool.snippetMatch))
        assertEquals(1, files.search("second tool").single().toolIndex)
    }

    @Test fun discoversOnlyCommittedScopeNamesAndNeverGuessesTargets() {
        val widget = etaHistoryName("calendar.owl")
        val removed = etaHistoryName("removed.owl")
        val pending = etaHistoryName("pending.owl")
        val filenames = listOf("index-$widget", widget, "index-$removed.bak", "history.bin.bak", "index-$pending.new",
            "../index-history.bin", "$id-$widget", "sent-$id-$widget", "history-1234.bin", "profiles.bin", "config.bin")

        assertEquals(listOf(
            EtaHistoryScope(widget, "calendar.owl"), EtaHistoryScope(ETA_GENERAL_HISTORY_NAME, null), EtaHistoryScope(removed, null),
        ), etaHistoryScopes(filenames, listOf("calendar.owl", "pending.owl"), widget))
        assertFalse(etaHistoryNameValid("index-$widget"))
        assertFalse(etaHistoryNameValid("../$widget"))
    }

    @Test fun searchesGeneralKnownAndUnroutableScopesWithoutMutatingArchiveOrReadingOtherFiles() {
        val files = Files()
        val widget = etaHistoryName("calendar.owl")
        val removed = etaHistoryName("removed.owl")
        files.archive().save(id, null, listOf(EtaMessage("user", "General beacon")))
        files.archive(widget).save(id, null, listOf(EtaMessage("user", "Calendar beacon")))
        files.archive(removed).save(id, null, listOf(EtaMessage("user", "Removed beacon")))
        files.data["profiles.bin"] = "beacon profile data"
        files.data["image-0-$removed"] = "beacon image data"
        files.reads.clear()
        val before = files.data.toMap()

        val hits = files.search("beacon", listOf("calendar.owl"))
        assertEquals(listOf(ETA_GENERAL_HISTORY_NAME, widget, removed), hits.map { it.scopeName })
        assertEquals(listOf(null, "calendar.owl", null), hits.map { it.target })
        assertEquals(listOf(false, false, true), hits.map { it.historicalOnly })
        val readOnly = files.archive(removed, writable = false).searchConversation(hits.last().conversationId)!!
        assertEquals("Removed beacon", readOnly.messages[etaHistoryMessageIndex(hits.last(), readOnly.messages)!!].text)
        assertEquals(before, files.data)
        assertFalse(files.reads.any { it.contains("profiles") || it.startsWith("image-") })
    }

    @Test fun findsLegacyBodyWithoutAnIndexAndSkipsBrokenConversations() {
        val files = Files()
        files.data[ETA_GENERAL_HISTORY_NAME] = """[{"role":"user","text":"Earlier signal"},{"role":"assistant","text":"still here"}]"""
        val removed = etaHistoryName("removed.owl")
        files.archive(removed).save(id, null, listOf(EtaMessage("user", "Was not the signal")))
        val broken = files.archive(removed).save(other, null, listOf(EtaMessage("user", "Invalidated signal")))
        files.data["${broken.revision}-$other-$removed"] = "not valid JSON"
        files.data["index-${etaHistoryName("broken.owl")}"] = "also broken"

        val hits = files.search("signal")
        assertEquals(listOf("legacy", id), hits.map { it.conversationId })
        assertEquals(0, hits.first().messageIndex)
        assertNull(files.data["index-$ETA_GENERAL_HISTORY_NAME"])
    }

    @Test fun boundsSnippetsAndResultsWhileMakingSpaceForOtherScopes() {
        val files = Files()
        val query = "q".repeat(ETA_HISTORY_QUERY_LIMIT)
        val needle = "🧩".repeat(39) + query + "🧩".repeat(39)
        val archive = files.archive()
        repeat(10) {
            val chat = UUID.nameUUIDFromBytes("chat-$it".encodeToByteArray()).toString()
            archive.save(chat, null, listOf(EtaMessage("user", "Title")) + List(9) { EtaMessage("assistant", needle) })
        }
        val widget = etaHistoryName("widget.owl")
        files.archive(widget).save(id, null, listOf(EtaMessage("user", "Widget query"), EtaMessage("assistant", needle)))

        val hits = files.search(query + "ignored", listOf("widget.owl"))
        assertEquals(ETA_HISTORY_HIT_LIMIT, hits.size)
        assertEquals(widget, hits[1].scopeName)
        assertTrue(hits.groupingBy { it.scopeName to it.conversationId }.eachCount().values.all { it <= 6 })
        for (hit in hits) {
            assertEquals(query, hit.snippet.substring(hit.snippetMatch))
            assertFalse('\uFFFD' in hit.snippet.encodeToByteArray().decodeToString(throwOnInvalidSequence = true))
            assertEquals(hit.snippet, hit.snippet.encodeToByteArray().decodeToString(throwOnInvalidSequence = true))
        }
    }

    @Test fun blankQueriesDoNoArchiveWorkAndScanningHonorsCancellation() {
        val files = Files()
        files.archive().save(id, null, listOf(EtaMessage("user", "Something")))
        files.reads.clear()
        assertTrue(files.search(" \n\t ").isEmpty())
        assertTrue(files.reads.isEmpty())

        var checks = 0
        assertThrows(CancellationException::class.java) {
            files.search("something") { if (++checks > 2) throw CancellationException() }
        }
        assertEquals(listOf("index-history.bin"), files.reads)
    }

    @Test fun recoversTheSameDisplayRowAfterAppendOrShiftButNotAmbiguousOrRemovedRows() {
        val files = Files()
        val question = EtaMessage("user", "Earlier")
        val answer = EtaMessage("assistant", "Target row")
        files.archive().save(id, null, listOf(question, answer))
        val hit = files.search("target").single()
        assertEquals(1, etaHistoryMessageIndex(hit, listOf(question, answer, question)))
        assertEquals(0, etaHistoryMessageIndex(hit, listOf(answer, question)))
        assertNull(etaHistoryMessageIndex(hit, listOf(answer, question, answer)))
        assertNull(etaHistoryMessageIndex(hit, listOf(question, question)))
    }
}
