package dev.omalauncher.eta

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaDiagnosticsTest {
    private val request = EtaRunTelemetry(began = 1_000, image = EtaImageDelivery.Sending,
        summary = "private prompt at /home/person/incoming/file")

    @Test fun continuousRecordingSurvivesReopeningAndStopsWhenTurnedOff() {
        val files = MemoryFiles()
        val journal = EtaDiagnosticJournal(files)
        val run = report(request)
        val key = UUID(0, 1)

        assertEquals(false to emptyList<EtaDiagnosticRun>(), journal.read())
        journal.record(key, run)
        assertTrue(files.names().isEmpty())

        journal.setRecording(true)
        val restarted = EtaDiagnosticJournal(files)
        restarted.record(key, run)
        assertEquals(true to listOf(run), restarted.read())

        val completed = report(request.copy(ended = 2_000, outcome = EtaRunOutcome.Completed))
        restarted.record(key, completed)
        assertEquals(true to listOf(completed), journal.read())

        restarted.setRecording(false)
        journal.record(UUID(0, 2), run)
        assertEquals(false to listOf(completed), EtaDiagnosticJournal(files).read())
    }

    @Test fun theJournalKeepsOnlyTheNewestRunsAndUpdatesConcurrentRunsInPlace() {
        val journal = EtaDiagnosticJournal(MemoryFiles())
        journal.setRecording(true)
        val total = ETA_DIAGNOSTIC_LOG_LIMIT + 10L
        for (index in 1..total) journal.record(UUID(0, index), report(request.copy(ended = request.began + index)))
        val replacement = report(request.copy(ended = 1_900, outcome = EtaRunOutcome.Paused))
        journal.record(UUID(0, 11), replacement)
        val (recording, entries) = journal.read()
        assertTrue(recording)
        assertEquals(ETA_DIAGNOSTIC_LOG_LIMIT, entries.size)
        assertEquals(replacement, entries.first())
        assertEquals(total, entries.last().elapsedMs)
    }

    @Test fun exportedReportsExcludeTheJournalKeyRawErrorsAndChatText() {
        val files = MemoryFiles()
        val journal = EtaDiagnosticJournal(files)
        val key = UUID(18, 19)
        val work = report(request.copy(ended = 1_600, agentReady = 1_150, firstReply = 1_240,
            phase = EtaPhase.Tools, outcome = EtaRunOutcome.Failed, qwenOpen = EtaQwenSessionOpen.Resume,
            toolActivity = EtaToolActivityTime(42)), EtaDiagnosticsIssue.fromReason("details with private /root/a and secret"))
        journal.setRecording(true)
        journal.record(key, work)
        val snapshot = EtaDiagnosticSnapshot(true, work, journal.read().second, false)
        assertEquals(setOf("last-run.json"), unpack(snapshot.selected(false)).keys)
        val archive = unpack(snapshot.selected(true))
        assertEquals(snapshot.selected(true).files(), archive)
        assertEquals(setOf("last-run.json", "recorded-runs.json"), archive.keys)
        val json = JSONObject(archive.getValue("last-run.json"))
        assertEquals("1.19.0-oml.26", json.getString("app_version"))
        assertEquals("Tools", json.getString("phase"))
        assertEquals("Failed", json.getString("outcome"))
        assertEquals("Other", json.getString("issue"))
        assertEquals(600L, json.getLong("elapsed_ms"))
        assertEquals(150L, json.getLong("agent_ready_ms"))
        assertEquals(240L, json.getLong("first_reply_ms"))
        assertEquals(42L, json.getLong("tool_activity_ms"))
        assertEquals("session/resume", json.getString("qwen_open"))
        assertFalse(json.has("api_provider"))
        val text = archive.values.joinToString()
        for (excluded in listOf(key.toString(), "/home/person", "/root/a", "secret", "private prompt")) {
            assertFalse(text.contains(excluded))
        }
    }

    @Test fun unknownFieldsFromStorageAreNeverCopiedToExports() {
        val record = report(request).json().put("prompt", "bad").put("issue", "a password")
        val restored = EtaDiagnosticRun.decode(record)
        assertNotNull(restored)
        assertFalse(restored!!.json().has("prompt"))
        assertFalse(restored.json().has("issue"))
    }

    @Test fun httpFailuresKeepTheirCauseThroughJournalAndZipExport() {
        val journal = EtaDiagnosticJournal(MemoryFiles())
        val cases = mapOf(429 to "RateLimit", 401 to "Authentication", 403 to "Permission", 408 to "TurnTimeout",
            504 to "TurnTimeout", 422 to "ProviderRejected", 503 to "ProviderUnavailable")
        journal.setRecording(true)
        for ((status, _) in cases) {
            journal.record(UUID(0, status.toLong()), report(request, EtaDiagnosticsIssue.fromHttpStatus(status)))
        }
        val (_, saved) = journal.read()
        val archive = unpack(EtaDiagnosticExport(null, saved))
        val records = org.json.JSONArray(archive.getValue("recorded-runs.json"))
        assertEquals(cases.values.toList(), (0 until records.length()).map { records.getJSONObject(it).getString("issue") })
    }

    private fun report(run: EtaRunTelemetry, issue: EtaDiagnosticsIssue? = null) =
        EtaDiagnosticRun.capture("1.19.0-oml.26", 154, 36, EtaConsoleAgent.Qwen, EtaProviderId.CODEX, run, issue)

    private fun unpack(export: EtaDiagnosticExport): Map<String, String> {
        val buffer = ByteArrayOutputStream()
        export.writeZip(buffer)
        return ZipInputStream(ByteArrayInputStream(buffer.toByteArray())).use { zip ->
            buildMap {
                var entry = zip.nextEntry
                while (entry != null) {
                    put(entry.name, zip.readBytes().decodeToString())
                    entry = zip.nextEntry
                }
            }
        }
    }

    private class MemoryFiles : EtaPrivateFiles {
        private val data = mutableMapOf<String, ByteArray>()
        override fun read(name: String, maxBytes: Int): ByteArray? = data[name]?.also { check(it.size <= maxBytes) }
        override fun write(name: String, bytes: ByteArray) { data[name] = bytes }
        override fun delete(name: String) { data.remove(name) }
        override fun names(): List<String> = data.keys.toList()
        override fun <T> locked(action: () -> T): T = synchronized(data, action)
    }
}
