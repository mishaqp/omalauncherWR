package dev.omalauncher.eta

import java.io.IOException
import dev.omalauncher.eta.vendor.AgentConversationCodec
import org.json.JSONArray
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaConversationArchiveTest {
    private val id = "11111111-2222-4333-8444-555555555555"
    private val firstTurn = listOf(EtaMessage("user", "First question"), EtaMessage("assistant", "First answer"))

    private class Files {
        val contents = mutableMapOf<String, String>()
        val writes = mutableListOf<String>()
        var failNextIndexWrite = false

        fun open() = EtaConversationArchive(
            "history.bin",
            { name, limit -> contents[name]?.also { require(it.encodeToByteArray().size <= limit) } },
            { name, text ->
                if (name == "index-history.bin" && failNextIndexWrite) {
                    failNextIndexWrite = false
                    throw IOException("Simulated index write failure")
                }
                contents[name] = text
                writes += name
            },
            { name -> contents.remove(name) },
        )
    }

    @Test
    fun opensOldIndexAndBothOriginalHistoryFilenames() {
        val files = Files()
        files.contents["index-history.bin"] = """
            [
              {"id":"legacy","title":"Oldest chat","preview":"Oldest reply"},
              {"id":"$id","title":"Another chat","preview":"Another reply"}
            ]
        """.trimIndent()
        files.contents["history.bin"] = """
            [{"role":"user","text":"Oldest chat"},{"role":"assistant","text":"Oldest reply"}]
        """.trimIndent()
        files.contents["$id-history.bin"] = """
            [{"role":"user","text":"Another chat"},{"role":"assistant","text":"Another reply","message":"original wire data","provider":"DEEPSEEK"}]
        """.trimIndent()
        val archive = files.open()
        val oldest = listOf(EtaMessage("user", "Oldest chat"), EtaMessage("assistant", "Oldest reply"))
        val another = listOf(
            EtaMessage("user", "Another chat"),
            EtaMessage("assistant", "Another reply", "original wire data", EtaProviderId.DEEPSEEK),
        )

        assertEquals(
            listOf(
                EtaConversationSummary("legacy", "Oldest chat", "Oldest reply"),
                EtaConversationSummary(id, "Another chat", "Another reply"),
            ),
            archive.conversations(),
        )
        assertEquals(oldest, archive.history("legacy").messages)
        val original = archive.history(id)
        assertFalse(original.inFlight)
        assertEquals(another, original.messages)
        val updated = another + EtaMessage("user", "Follow-up")
        val committed = archive.save(id, original.revision, updated)

        val reopened = files.open()
        assertEquals(updated, reopened.history(id).messages)
        assertEquals(committed.revision, reopened.history(id).revision)
        assertEquals(oldest, reopened.history("legacy").messages)
    }

    @Test
    fun savingAnotherConversationPreservesAnExistingRunMarker() {
        val files = Files()
        files.contents["index-history.bin"] = """
            [{"id":"$id","title":"Question","preview":"Working","in_flight":true}]
        """.trimIndent()
        val secondId = "22222222-2222-4333-8444-555555555555"
        files.open().save(secondId, null, firstTurn)

        val entries = JSONArray(files.contents.getValue("index-history.bin"))
        val original = (0 until entries.length()).map(entries::getJSONObject).single { it.getString("id") == id }
        assertTrue(original.optBoolean("in_flight"))
    }

    @Test
    fun reopeningKeepsPartialProgressAndFinishingOnlyWritesTheIndex() {
        val files = Files()
        val writer = files.open()
        val prompt = firstTurn.take(1)
        val start = writer.save(id, null, prompt, inFlight = true)
        val progress = prompt + EtaMessage("tool", "Already completed")
        val checkpoint = writer.save(id, start.revision, progress, inFlight = true)

        assertEquals(EtaHistorySnapshot(checkpoint.revision, progress, true), files.open().history(id))
        files.writes.clear()
        assertTrue(writer.finishRun(id, checkpoint.revision))
        assertEquals(listOf("index-history.bin"), files.writes)
        assertEquals(EtaHistorySnapshot(checkpoint.revision, progress), files.open().history(id))
        assertTrue(writer.finishRun(id, checkpoint.revision))
        assertEquals(listOf("index-history.bin"), files.writes)
    }

    @Test
    fun workspaceIsScopedToItsChatAndSurvivesCheckpointAndProcessReopen() {
        val files = Files()
        val archive = files.open()
        val secondId = "22222222-2222-4333-8444-555555555555"
        val start = archive.save(id, null, firstTurn, inFlight = true, initialWorkspace = EtaWorkspace.HOME)
        archive.save(secondId, null, firstTurn)
        assertEquals(EtaWorkspace.HOME, files.open().history(id).workspace)
        assertNull(files.open().history(secondId).workspace)
        archive.setWorkspace(id, start.revision, EtaWorkspace.WIDGETS)
        assertTrue(files.open().history(id).inFlight)
        val updated = archive.save(id, start.revision, firstTurn, initialWorkspace = EtaWorkspace.HOME)
        assertEquals(EtaWorkspace.WIDGETS, files.open().history(id).workspace)
        assertThrows(EtaHistoryConflict::class.java) { archive.setWorkspace(id, start.revision, null) }
        archive.setWorkspace(id, updated.revision, null)
        assertNull(files.open().history(id).workspace)
        assertEquals(firstTurn, files.open().history(id).messages)
        assertThrows(IllegalArgumentException::class.java) { archive.setWorkspace(id, updated.revision, "relative") }
    }

    @Test
    fun staleCompletionCannotFinishANewerCheckpointOrReviveADeletedConversation() {
        val files = Files()
        val firstWindow = files.open()
        val secondWindow = files.open()
        val start = firstWindow.save(id, null, firstTurn, inFlight = true)
        val newer = secondWindow.save(id, start.revision, firstTurn + EtaMessage("user", "Follow-up"), inFlight = true)

        files.writes.clear()
        assertFalse(firstWindow.finishRun(id, start.revision))
        assertFalse(firstWindow.finishRun(id, null))
        assertTrue(secondWindow.history(id).inFlight)
        assertTrue(files.writes.isEmpty())

        secondWindow.save(id, newer.revision, emptyList())
        files.writes.clear()
        assertFalse(firstWindow.finishRun(id, newer.revision))
        assertFalse(firstWindow.finishRun(id, null))
        assertEquals(EtaHistorySnapshot(), files.open().history(id))
        assertTrue(files.writes.isEmpty())
    }

    @Test
    fun failedCompletionKeepsCheckpointAndMarkerForRetry() {
        val files = Files()
        val writer = files.open()
        val checkpoint = writer.save(id, null, firstTurn, inFlight = true)
        files.failNextIndexWrite = true

        assertThrows(IOException::class.java) { writer.finishRun(id, checkpoint.revision) }
        assertEquals(EtaHistorySnapshot(checkpoint.revision, firstTurn, true), files.open().history(id))
        assertTrue(writer.finishRun(id, checkpoint.revision))
        assertFalse(files.open().history(id).inFlight)
    }

    @Test
    fun staleWindowCannotReplaceOrClearANewerEditOrReviveAClearedChat() {
        val files = Files()
        val firstWindow = files.open()
        val secondWindow = files.open()
        val beforeCreation = secondWindow.history(id)
        assertNull(beforeCreation.revision)
        val initial = firstWindow.save(id, beforeCreation.revision, firstTurn)
        assertNotNull(initial.revision)
        assertThrows(EtaHistoryConflict::class.java) { secondWindow.save(id, beforeCreation.revision, firstTurn) }

        val older = secondWindow.history(id)
        assertEquals(initial.revision, older.revision)
        val edited = firstTurn + EtaMessage("user", "Second question")
        val newer = firstWindow.save(id, initial.revision, edited)
        assertNotEquals(older.revision, newer.revision)
        assertThrows(EtaHistoryConflict::class.java) { secondWindow.checkRevision(id, older.revision) }
        assertThrows(EtaHistoryConflict::class.java) { secondWindow.save(id, older.revision, firstTurn) }
        assertThrows(EtaHistoryConflict::class.java) { secondWindow.save(id, older.revision, emptyList()) }
        assertEquals(edited, secondWindow.history(id).messages)

        secondWindow.save(id, newer.revision, emptyList())
        assertThrows(EtaHistoryConflict::class.java) { firstWindow.save(id, newer.revision, edited) }
        assertTrue(files.open().history(id).messages.isEmpty())
        assertTrue(files.open().conversations().isEmpty())
    }

    @Test
    fun failedIndexWritePreservesReadableMessagesRevisionAndSummaryForEditsAndClears() {
        val files = Files()
        val writer = files.open()
        val committed = writer.save(id, null, firstTurn)
        val before = writer.conversations()

        for (replacement in listOf(firstTurn + EtaMessage("user", "New question"), emptyList())) {
            files.failNextIndexWrite = true
            assertThrows(IOException::class.java) { writer.save(id, committed.revision, replacement) }
            val reader = files.open()
            val persisted = reader.history(id)
            assertEquals(committed.revision, persisted.revision)
            assertEquals(firstTurn, persisted.messages)
            assertEquals(before, reader.conversations())
        }
    }

    @Test
    fun longConversationRoundTripsWhileDisplayHidesRawToolRows() {
        val files = Files()
        val turns = (1..190).flatMap { turn ->
            listOf(EtaMessage("user", "Question $turn"), EtaMessage("assistant", "Answer $turn"))
        }
        val transcript = turns.toMutableList().apply {
            add(1, EtaMessage("tool", "raw result", "wire data", EtaProviderId.DEEPSEEK))
        }
        val saved = files.open().save(id, null, transcript)

        val reloaded = files.open().history(id)
        assertEquals(saved.revision, reloaded.revision)
        assertEquals(transcript, reloaded.messages)
        assertEquals(turns, etaDisplayHistory(reloaded.messages))
    }

    @Test
    fun attachmentOnlyMessageSurvivesReopeningWithFileNamesAndNoContent() {
        val files = Files()
        val archive = files.open()
        val photo = EtaAttachment.Image("Домашний экран.jpg", byteArrayOf(91, 73, 24))
        val textFile = EtaAttachment.Text("layout.owl", "local payload that must not enter the archive")
        val names = listOf(photo.name, textFile.name)
        val user = EtaMessage("user", "", attachmentNames = names)
        archive.save(id, null, listOf(user))

        val reloaded = files.open()
        assertEquals(listOf(user), reloaded.history(id).messages)
        assertEquals(listOf(user), etaDisplayHistory(reloaded.history(id).messages))
        assertEquals("Домашний экран.jpg, layout.owl", reloaded.conversations().single().title)
        assertTrue(files.contents.values.none { "local payload" in it || "W0kY" in it })
        assertTrue("local payload" !in textFile.toString())
        val wire = AgentConversationCodec.restore(reloaded.history(id).messages, EtaProviderId.OPENAI).single()
        assertEquals("[Previously attached files (names only; contents are not part of this turn): Домашний экран.jpg, layout.owl]", wire.getString("content"))
    }

    @Test
    fun oversizedUpdateLeavesPreviousConversationReadable() {
        val files = Files()
        val writer = files.open()
        val before = writer.save(id, null, firstTurn)
        val tooLarge = firstTurn + EtaMessage("user", "x".repeat(8 * 1024 * 1024 + 1))

        assertThrows(Exception::class.java) { writer.save(id, before.revision, tooLarge) }

        val persisted = files.open().history(id)
        assertEquals(before.revision, persisted.revision)
        assertEquals(firstTurn, persisted.messages)
    }
}
