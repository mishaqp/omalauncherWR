package dev.omalauncher.eta

import dev.omalauncher.diagnostics.Area
import dev.omalauncher.diagnostics.LauncherEvent
import dev.omalauncher.diagnostics.LauncherReport
import dev.omalauncher.diagnostics.LauncherSession
import dev.omalauncher.diagnostics.Signal
import dev.omalauncher.linux.EtaRootCheck
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EtaDiagnosticsTest {
    private val request = EtaRunTelemetry(began = 1_000, image = EtaImageDelivery.Sending,
        summary = "private prompt at /home/person/incoming/file")

    @Test fun preparationStopsAreDiagnosableEvenWithoutAFirstReply() {
        for (reason in listOf("SessionChanged", "AccessChanged", "AccessRevoked", "AccessUnsupported",
            "ScopeInvalid", "ReadOnlyInterrupted", "PrivacyBlocked", "OutputUnconfirmed")) {
            val run = EtaDiagnosticRun.capture("2.1.0-oml.72", 210, 37, EtaConsoleAgent.Codex, null,
                request.copy(ended = 1_010, outcome = EtaRunOutcome.Paused,
                    access = EtaAccessGrant(EtaAccessMode.Android, EtaAccessScope.Always)), EtaDiagnosticsIssue.valueOf(reason))
            val json = JSONObject(unpack(EtaDiagnosticExport(run, emptyList())).getValue("last-run.json"))
            assertEquals(reason, EtaDiagnosticRun.decode(json)?.issue?.name)
            assertFalse(json.toString().contains("private"))
        }
    }

    @Test fun distinctRunsAndHistoricalDiagnosticsAreNotSilentlyCombined() {
        val check = EtaRootDiagnostic(EtaConsoleAgent.Codex, EtaRootCheck.Ready)
        val run = report(request)
        val snapshot = EtaDiagnosticSnapshot(true, run, listOf(run), false, check)
        assertEquals(setOf("last-run.json"), unpack(snapshot.selected(false)).keys)
        assertTrue("last-root-check.json" in unpack(snapshot.selected(true)))
        assertFalse(snapshot.copy(lastRun = null, rootCheck = null).selected(false).hasContent)
        assertEquals("API", EtaRootDiagnostic(null, EtaRootCheck.Ready).json().getString("source"))
    }

    @Test fun allowlistedCountersAndMissingFinalStatusAreVisibleAfterAProcessRestart() {
        val files = MemoryFiles()
        val journal = EtaDiagnosticJournal(files)
        val run = report(request.copy(round = 4, toolCount = 3, reportedTokens = 510, usageReports = 2))
        val key = UUID.randomUUID()
        journal.setRecording(true)
        journal.record(key, run)
        assertNull(journal.read(setOf(key)).second.single().issue)
        val archived = journal.read(emptySet()).second.single()
        assertNull(archived.outcome)
        assertEquals("RecordingEnded", archived.issue?.name)
        assertEquals(4, archived.json().getInt("rounds"))
        assertEquals(3, archived.json().getInt("tools"))
        assertEquals(510, archived.json().getInt("reported_tokens"))
        assertFalse(archived.json().toString().contains("private"))
    }

    @Test fun apiRetriesAndFailureTypesSurviveTheExportWithoutPrivateData() {
        val timing = request.progress(EtaEvent.Progress(3, EtaPhase.Requesting, retry = EtaDiagnosticsIssue.StreamInterrupted), 1_200)
        for (api in listOf(EtaProviderId.DEEPSEEK, EtaProviderId.CUSTOM)) {
            val run = EtaDiagnosticRun.capture("1.20.0-oml.44", 174, 37, null, api,
                timing.copy(ended = 2_500, outcome = EtaRunOutcome.Failed), EtaDiagnosticsIssue.OutputLimit)
            val json = JSONObject(unpack(EtaDiagnosticExport(run, emptyList())).getValue("last-run.json"))
            val decoded = checkNotNull(EtaDiagnosticRun.decode(json))
            assertEquals(api, decoded.api)
            assertEquals(EtaDiagnosticsIssue.OutputLimit, decoded.issue)
            assertEquals(1, decoded.retryCount)
            assertEquals(EtaDiagnosticsIssue.StreamInterrupted, decoded.retryIssue)
            assertFalse(json.toString().contains("private"))
        }
    }

    @Test fun accessMetadataIsAllowlistedAndOlderRunsStayUnknown() {
        val raw = report(request.copy(cliLaunch = EtaConsoleLaunch(3, 5, warm = false, fallback = false))).json()
        assertFalse(raw.has("cli_environment"))
        assertFalse(raw.has("cli_access_mode"))
        raw.put("cli_access_mode", "Android").put("cli_access_scope", "Always").put("cli_environment", "chroot")
        val run = checkNotNull(EtaDiagnosticRun.decode(raw))
        val data = JSONObject(unpack(EtaDiagnosticExport(run, emptyList())).getValue("last-run.json"))
        assertEquals("Android", data.optString("cli_access_mode"))
        assertEquals("Always", data.optString("cli_access_scope"))
        assertEquals("chroot", data.optString("cli_environment"))
        raw.put("cli_access_mode", "private").put("cli_access_scope", "private").put("cli_environment", "/private")
        assertFalse(checkNotNull(EtaDiagnosticRun.decode(raw)).json().toString().contains("private"))
    }

    @Test fun rootChecksCanBeExportedEvenWhenNoPromptWasSent() {
        val check = EtaRootDiagnostic(EtaConsoleAgent.Codex, EtaRootCheck.Cancelled)
        val snapshot = EtaDiagnosticSnapshot(false, null, emptyList(), false, check)
        val entries = unpack(snapshot.selected(false))
        assertEquals(setOf("last-root-check.json"), entries.keys)
        val data = JSONObject(entries.values.single())
        assertEquals(setOf("schema", "agent_cli", "check_result"), data.keys().asSequence().toSet())
        assertEquals("codex", data.getString("agent_cli"))
        assertEquals("Cancelled", data.getString("check_result"))
    }

    @Test fun aRequestedGrantIsSeparateFromEvidenceOfStartingAProcess() {
        val grant = EtaAccessGrant(EtaAccessMode.Android, EtaAccessScope.Always)
        val run = report(request.copy(access = grant), EtaDiagnosticsIssue.Permission)
        assertEquals(grant, run.access)
        assertFalse(run.json().has("cli_environment"))
        assertEquals(run, EtaDiagnosticRun.decode(run.json()))
        val ordinary = report(request.copy(access = EtaAccessGrant(),
            cliLaunch = EtaConsoleLaunch(20, 1, warm = true, fallback = false, environment = EtaConsoleEnvironment.Proot)))
        val data = ordinary.json()
        assertEquals("Default", data.getString("cli_access_mode"))
        assertFalse(data.has("cli_access_scope"))
        assertEquals("proot", data.getString("cli_environment"))
        assertEquals(ordinary, EtaDiagnosticRun.decode(data))
        data.remove("agent_cli")
        assertNull(EtaDiagnosticRun.decode(data)!!.access)
        assertNull(EtaDiagnosticRun.decode(data)!!.launch)
    }

    @Test fun qwenKeepsLaunchAndPreparationMeasurementsWithoutCopyingUntrustedMetadata() {
        val raw = report(request.copy(ended = 2_500)).json()
            .put("qwen_open", "session/reuse").put("first_model_activity_ms", 401)
            .put("cli_process_start_ms", 27).put("cli_acquire_ms", 31)
            .put("cli_warm", true).put("cli_fallback", false)
            .put("files_ready_ms", 60).put("cli_stderr", "private console output")
        val run = checkNotNull(EtaDiagnosticRun.decode(raw))
        val data = run.json()
        assertEquals(401L, data.optLong("first_model_activity_ms", -1))
        assertEquals(27L, data.optLong("cli_process_start_ms", -1))
        assertEquals(31L, data.optLong("cli_acquire_ms", -1))
        assertEquals(60L, data.optLong("files_ready_ms", -1))
        assertEquals(true, data.opt("cli_warm"))
        assertEquals(false, data.opt("cli_fallback"))
        assertEquals("session/reuse", data.optString("qwen_open"))
        assertFalse(data.toString().contains("private"))
        val bad = checkNotNull(EtaDiagnosticRun.decode(raw.put("cli_warm", "private").put("files_ready_ms", -1))).json()
        assertFalse(bad.has("cli_warm"))
        assertFalse(bad.has("files_ready_ms"))
        assertEquals(report(request), EtaDiagnosticRun.decode(report(request).json()))
    }

    @Test fun capturingParallelPreparationSeparatesDurationsFromTimeSinceSend() {
        val timing = EtaLocalRunTiming()
        timing.record(EtaLocalCodexEvent.Ready("session", qwenOpen = EtaQwenSessionOpen.Reused), 1_120)
        timing.record(EtaLocalCodexEvent.TurnSent, 1_140)
        timing.record(EtaLocalCodexEvent.ModelActivity, 1_400)
        timing.record(EtaLocalCodexEvent.Text("first text"), 1_600)
        val run = report(request.copy(ended = 2_500, filesReady = 1_100, firstCliActivity = timing.firstActivity,
            firstReply = timing.firstReply, turnSent = timing.turnSent, qwenOpen = timing.qwenOpen,
            cliLaunch = EtaConsoleLaunch(20, 1, warm = true, fallback = false)))
        assertEquals(100L, run.filesReadyMs)
        assertEquals(400L, run.firstModelActivityMs)
        assertEquals(600L, run.firstReplyMs)
        assertEquals(140L, run.turnSentMs)
        assertEquals(20L, run.launch?.processMs)
        assertEquals(1L, run.launch?.acquireMs)
        assertEquals(run, EtaDiagnosticRun.decode(run.json()))
    }

    @Test fun photoReviewRecordsOnlyTheKnownStageAndBoundedNumberOfCalls() {
        val run = report(request.copy(phase = EtaPhase.Tools, screenStage = EtaReviewStage.Compare, round = 2))
        val data = run.json()
        assertEquals("Compare", data.getString("screen_stage"))
        assertEquals(2, data.getInt("screen_calls"))
        assertEquals(run, EtaDiagnosticRun.decode(data))
        assertFalse(data.toString().contains("private prompt"))
        val bad = checkNotNull(EtaDiagnosticRun.decode(data.put("screen_stage", "/private/photo").put("screen_calls", 900)))
        assertFalse(bad.json().has("screen_stage"))
        assertFalse(bad.json().has("screen_calls"))
        assertFalse(report(request).json().has("screen_calls"))
    }

    @Test fun temporaryCaptureDoesNotChangeThePermanentJournalOrEscapeTheSelectedWindow() {
        val history = EtaDiagnosticJournal(MemoryFiles())
        val capture = EtaDiagnosticJournal(MemoryFiles(), temporary = true)
        val key = UUID.randomUUID()
        val run = report(request)
        history.record(key, run)
        capture.record(key, run)
        assertEquals(false to emptyList<EtaDiagnosticRun>(), history.read())
        assertEquals(false to listOf(run), capture.read())
        val stamp = dev.omalauncher.diagnostics.ProblemWindow(1_200, 1_200, 1200)
        val problem = dev.omalauncher.diagnostics.ProblemReport(stamp, listOf(LauncherSession(211, 37, 0,
            listOf(LauncherEvent(32, Area.Eta, Signal.Request)))))
        val report = LauncherReport(LauncherSession(211, 37, 0, emptyList()), emptyList(), "{}", false, false, problem = problem)
        val payload = EtaDiagnosticExport(null, emptyList(), launcher = report, includeEta = true,
            incident = EtaIncident(stamp, listOf(run)))
        val files = unpack(payload)
        assertTrue("eta-problem.json" in files)
        assertFalse("private" in files.toString())
        assertFalse("eta-problem.json" in unpack(payload.copy(incident = EtaIncident(stamp.copy(started = 3000), listOf(run)))))
        val omitted = unpack(payload.copy(includeEta = false))
        assertFalse("eta-problem.json" in omitted)
        assertFalse("Request" in omitted.toString())
        assertFalse("problem" in unpack(payload.copy(launcher = report.copy(problem = null))).toString())
    }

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

    @Test fun codexProgressAndAllowlistedFailuresSurviveJournalAndZipExport() {
        val run = request.copy(ended = 2_000, turnSent = 1_120, turnAccepted = 1_250, firstReply = 1_500,
            retryCount = 2, retryIssue = EtaDiagnosticsIssue.Network, outcome = EtaRunOutcome.Failed,
            codex = EtaCodexProgress(open = EtaCodexSessionOpen.ReusedThread, firstModelActivity = 1_400,
                lastRetryConnection = EtaCodexConnectionError(EtaCodexConnectionCode.StreamConnectionFailed, null)))
        val secret = "untrusted diagnostic text or path"
        val failures = listOf(
            "contextWindowExceeded" to EtaDiagnosticsIssue.ContextLimit,
            JSONObject("""{"responseStreamDisconnected":{"httpStatusCode":429}}""") to EtaDiagnosticsIssue.RateLimit,
            JSONObject("""{"responseStreamConnectionFailed":{"httpStatusCode":null}}""") to EtaDiagnosticsIssue.Network,
            "serverOverloaded" to EtaDiagnosticsIssue.ProviderUnavailable,
            "unauthorized" to EtaDiagnosticsIssue.Authentication,
            "modelNotFound" to EtaDiagnosticsIssue.Options,
        )
        val journal = EtaDiagnosticJournal(MemoryFiles())
        journal.setRecording(true)
        for ((index, sample) in failures.withIndex()) {
            val error = JSONObject().put("message", secret).put("codexErrorInfo", sample.first)
            val issue = EtaDiagnosticsIssue.codexError(error)?.issue
            assertEquals(sample.second, issue)
            journal.record(UUID(0, index.toLong()), EtaDiagnosticRun.capture("1.19.0-oml.27", 155, 37,
                EtaConsoleAgent.Codex, null, run, issue))
        }
        val (_, saved) = journal.read()
        val archive = unpack(EtaDiagnosticExport(saved.last(), saved))
        val reports = org.json.JSONArray(archive.getValue("recorded-runs.json"))
        assertEquals(failures.map { it.second.name }, (0 until reports.length()).map { reports.getJSONObject(it).getString("issue") })
        val last = JSONObject(archive.getValue("last-run.json"))
        assertEquals(120L, last.getLong("turn_sent_ms"))
        assertEquals(250L, last.getLong("turn_accepted_ms"))
        assertEquals(500L, last.getLong("first_reply_ms"))
        assertEquals(2, last.getInt("retry_count"))
        assertEquals("Network", last.getString("last_retry_issue"))
        assertEquals("reused_thread", last.getString("codex_open"))
        assertEquals(400L, last.getLong("first_model_activity_ms"))
        assertEquals("responseStreamConnectionFailed", last.getString("last_retry_code"))
        assertFalse(archive.values.any { secret in it })
        assertNull(EtaDiagnosticsIssue.codexError(JSONObject().put("codexErrorInfo", secret)))
    }

    @Test fun codexKeepsTheOriginalFailureAndReplyCheckEvenWhenTheReplyWasRecovered() {
        val journal = EtaDiagnosticJournal(MemoryFiles())
        journal.setRecording(true)
        for ((index, found) in listOf(true, false).withIndex()) {
            val timing = EtaLocalRunTiming(EtaCodexProgress())
            timing.record(EtaLocalCodexEvent.TurnAccepted, 1_050)
            timing.record(EtaLocalCodexEvent.CheckingReply(EtaCodexFailureCode.WriteFailed), 1_100)
            if (found) timing.record(EtaLocalCodexEvent.Done("private saved reply"), 1_175)
            timing.finish(1_200, if (found) null else "write_failed")
            val outcome = if (found) EtaRunOutcome.Completed else EtaRunOutcome.Failed
            val run = request.copy(ended = 1_200, outcome = outcome, codex = timing.codex)
            journal.record(UUID(1, index.toLong()), EtaDiagnosticRun.capture("1", 1, 37, EtaConsoleAgent.Codex, null,
                run, if (found) null else EtaDiagnosticsIssue.Protocol))
        }
        val saved = journal.read().second
        val archive = unpack(EtaDiagnosticExport(saved.last(), saved))
        val records = org.json.JSONArray(archive.getValue("recorded-runs.json"))
        val recovered = records.getJSONObject(0)
        assertEquals("write_failed", recovered.getString("codex_failure_reason"))
        assertEquals("found", recovered.getString("codex_reply_check"))
        assertFalse(recovered.has("issue"))
        val failed = JSONObject(archive.getValue("last-run.json"))
        assertEquals("Protocol", failed.getString("issue"))
        assertEquals("write_failed", failed.getString("codex_failure_reason"))
        assertEquals("unavailable", failed.getString("codex_reply_check"))
        assertFalse(archive.values.any { "private" in it })
    }

    @Test fun codexProtocolReasonsAreExactAndNeverIncludeArbitraryTextOrAnotherAgent() {
        fun capture(reason: String, agent: EtaConsoleAgent? = EtaConsoleAgent.Codex): JSONObject {
            val timing = EtaLocalRunTiming(EtaCodexProgress())
            timing.finish(1_100, reason)
            return EtaDiagnosticRun.capture("1", 1, 37, agent, null,
                request.copy(ended = 1_100, outcome = EtaRunOutcome.Failed, codex = timing.codex), EtaDiagnosticsIssue.Protocol).json()
        }
        for (reason in listOf("process_exited", "io_failed", "write_failed", "invalid_frame", "frame_too_large",
                "protocol_error", "protocol_limit", "initialize_failed")) {
            val json = capture(reason)
            assertEquals(reason, json.getString("codex_failure_reason"))
            assertFalse(json.has("codex_reply_check"))
            assertEquals(EtaDiagnosticsIssue.Protocol, EtaDiagnosticsIssue.fromReason(reason))
        }
        val privateReason = "write_failed: private stderr /home/person/request"
        val old = capture(privateReason)
        assertFalse(old.has("codex_failure_reason"))
        assertEquals(EtaDiagnosticsIssue.Protocol, EtaDiagnosticRun.decode(old)?.issue)
        for (agent in listOf(EtaConsoleAgent.Qwen, null)) {
            val other = capture("process_exited", agent)
            assertFalse(other.has("codex_failure_reason"))
            val forged = other.put("codex_failure_reason", "process_exited").put("codex_reply_check", "found")
            val clean = requireNotNull(EtaDiagnosticRun.decode(forged)).json()
            assertFalse(clean.has("codex_failure_reason"))
            assertFalse(clean.has("codex_reply_check"))
        }
        old.put("codex_failure_reason", privateReason).put("codex_reply_check", "private response")
        val clean = requireNotNull(EtaDiagnosticRun.decode(old)).json()
        assertFalse(clean.has("codex_failure_reason"))
        assertFalse(clean.has("codex_reply_check"))
        assertFalse("private" in clean.toString())
        val impossible = capture("invalid_frame").put("codex_reply_check", "found")
        assertFalse(requireNotNull(EtaDiagnosticRun.decode(impossible)).json().has("codex_reply_check"))
    }

    @Test fun appServerErrorsUseStableCodesAndNeverUseTheErrorMessageAsEvidence() {
        fun error(code: Int, data: JSONObject = JSONObject()) = JSONObject().put("code", code)
            .put("message", "serverShuttingDown input_too_large").put("data", data)
        assertEquals(EtaDiagnosticsIssue.Busy, EtaDiagnosticsIssue.codexRpcError(error(-32001))?.issue)
        assertEquals(EtaDiagnosticsIssue.CliUnavailable,
            EtaDiagnosticsIssue.codexRpcError(error(-32600, JSONObject().put("reason", "serverShuttingDown")))?.issue)
        assertEquals(EtaDiagnosticsIssue.InputLimit,
            EtaDiagnosticsIssue.codexRpcError(error(-32602, JSONObject().put("input_error_code", "input_too_large")))?.issue)
        assertNull(EtaDiagnosticsIssue.codexRpcError(error(-32603)))
    }

    @Test fun codexConnectionDetailsSurviveExportWithoutCopyingUntrustedFields() {
        val saved = report(request.copy(ended = 2_000, outcome = EtaRunOutcome.Failed), EtaDiagnosticsIssue.Network).json()
            .put("agent_cli", "codex")
            .put("codex_open", "prewarmed")
            .put("first_model_activity_ms", 300)
            .put("retry_count", 1)
            .put("last_retry_code", "responseStreamDisconnected")
            .put("last_retry_http_status", 503)
            .put("failure_code", "responseTooManyFailedAttempts")
            .put("failure_http_status", "untrusted error text")
        val row = checkNotNull(EtaDiagnosticRun.decode(saved))
        val exported = JSONObject(unpack(EtaDiagnosticExport(row, emptyList())).getValue("last-run.json"))
        assertEquals("prewarmed", exported.optString("codex_open"))
        assertEquals(300L, exported.optLong("first_model_activity_ms", -1))
        assertEquals("responseStreamDisconnected", exported.optString("last_retry_code"))
        assertEquals(503, exported.optInt("last_retry_http_status"))
        assertEquals("responseTooManyFailedAttempts", exported.optString("failure_code"))
        assertFalse(exported.has("failure_http_status"))
        saved.put("last_retry_code", "secret in unsupported error code")
        val untrusted = checkNotNull(EtaDiagnosticRun.decode(saved)).json()
        assertFalse(untrusted.has("last_retry_code"))
        assertFalse(untrusted.has("last_retry_http_status"))
    }

    @Test fun codexRetryTimelineSurvivesWithoutToolsAndSeparatesRetryFromTerminalCause() {
        var signal = EtaNetworkSignal(EtaNetworkStatus.Available, EtaNetworkTransport.Wifi, true)
        val network = EtaNetworkTrace { signal }
        val run = EtaDiagnosticRun.capture("2.1.0-oml.73", 213, 37, EtaConsoleAgent.Codex, null, request, null)
        val disconnected = EtaCodexConnectionError(EtaCodexConnectionCode.StreamDisconnected, null)
        for (i in 1..9) {
            if (i == 4) signal = EtaNetworkSignal(EtaNetworkStatus.Offline, changed = true)
            if (i == 5) signal = EtaNetworkSignal(EtaNetworkStatus.Available, EtaNetworkTransport.Cellular, false, true)
            if (i == 6) signal = signal.copy(validated = true, changed = false)
            val update = run.copy(elapsedMs = 12_000L * i, retryCount = i, retryIssue = EtaDiagnosticsIssue.Network, lastRetryConnection = disconnected)
            repeat(3) { network.observe(update, false) }
        }
        val last = network.observe(run.copy(elapsedMs = 160_138, retryCount = 9, retryIssue = EtaDiagnosticsIssue.Network,
            lastRetryConnection = disconnected, outcome = EtaRunOutcome.Paused, issue = EtaDiagnosticsIssue.Network), false)
        val files = MemoryFiles()
        val key = UUID.randomUUID()
        val journal = EtaDiagnosticJournal(files)
        journal.record(key, last)
        assertTrue(files.names().isEmpty())
        journal.setRecording(true)
        journal.record(key, last)
        val restored = EtaDiagnosticJournal(files).read().second.single()
        assertEquals(last, restored)
        val exported = unpack(EtaDiagnosticExport(null, listOf(restored)))
        val rows = org.json.JSONArray(exported.getValue("recorded-runs.json")).getJSONObject(0).getJSONArray("network_timeline")
        assertEquals(11, rows.length())
        assertEquals("Started", rows.getJSONObject(0).getString("event"))
        assertEquals("Offline", rows.getJSONObject(4).getString("status"))
        assertEquals(60_000L, rows.getJSONObject(5).getLong("elapsed_ms"))
        assertTrue(rows.getJSONObject(5).getBoolean("network_changed"))
        assertFalse(rows.getJSONObject(5).getBoolean("validated"))
        assertEquals("Cellular", rows.getJSONObject(5).getString("transport"))
        assertTrue(rows.getJSONObject(6).getBoolean("validated"))
        assertEquals("responseStreamDisconnected", rows.getJSONObject(9).getString("code"))
        assertFalse(rows.getJSONObject(9).has("http_status"))
        assertEquals("Finished", rows.getJSONObject(10).getString("event"))
        assertFalse(rows.getJSONObject(10).has("code"))
        files.delete("trace-$key.json")
        assertEquals(last.copy(networkTimeline = emptyList()), journal.read().second.single())
    }

    @Test fun codexStreamDetailsStayInTheNetworkTimelineAsAnAllowlistedSignalOnly() {
        val secret = "private-token-at-private-host"
        val error = JSONObject().put("message", "Reconnecting... 1/2")
            .put("codexErrorInfo", JSONObject().put("responseStreamDisconnected", JSONObject().put("httpStatusCode", JSONObject.NULL)))
            .put("additionalDetails", "stream disconnected before completion: stream closed before response.completed $secret")
        val problem = checkNotNull(EtaDiagnosticsIssue.codexError(error))
        assertEquals(EtaDiagnosticsIssue.Network, problem.issue)
        assertEquals(EtaCodexConnectionDetail.StreamClosed, problem.connection?.detail)
        assertFalse(problem.toString().contains(secret))
        val observed = EtaDiagnosticRun.capture("2.1.0-oml.73", 213, 37, EtaConsoleAgent.Codex, null,
            request.copy(retryCount = 1, retryIssue = problem.issue, ended = 2000, outcome = EtaRunOutcome.Paused,
                codex = EtaCodexProgress(lastRetryConnection = problem.connection)), problem.issue)
        val run = EtaNetworkTrace { EtaNetworkSignal() }.observe(observed, false)
        val files = MemoryFiles()
        val journal = EtaDiagnosticJournal(files)
        journal.setRecording(true)
        journal.record(UUID.randomUUID(), run)
        val saved = journal.read().second.single()
        assertEquals(run, saved)
        val exported = unpack(EtaDiagnosticExport(saved, listOf(saved)))
        for (text in exported.values) {
            assertFalse(text.contains(secret))
            assertFalse(text.contains("stream closed before response.completed"))
            assertFalse(text.contains("Reconnecting..."))
        }
        val record = JSONObject(exported.getValue("last-run.json"))
        assertEquals(saved, EtaDiagnosticRun.decode(record))
        val retry = record.getJSONArray("network_timeline").getJSONObject(1)
        assertEquals("stream_closed", retry.getString("detail"))
        retry.put("detail", secret)
        assertFalse(checkNotNull(EtaDiagnosticRun.decode(record)).json().toString().contains(secret))
        retry.put("code", "unknown").put("detail", "stream_closed")
        assertFalse(checkNotNull(EtaDiagnosticRun.decode(record)).json().toString().contains("stream_closed"))
        record.remove("network_timeline")
        assertFalse(record.toString().contains("stream_closed"))
    }

    @Test fun codexDetailsUseBoundedStringFragmentsAndNeverChangeTheFailureClassification() {
        fun problem(details: Any, message: String = "", code: String = "responseStreamConnectionFailed") =
            EtaDiagnosticsIssue.codexError(JSONObject().put("additionalDetails", details).put("message", message)
                .put("codexErrorInfo", JSONObject().put(code, JSONObject().put("httpStatusCode", 503))))
        val samples = mapOf("Connection reset by peer (os error 104)" to EtaCodexConnectionDetail.ResetByPeer,
            "temporary failure in name resolution" to EtaCodexConnectionDetail.Dns,
            "request timed out" to EtaCodexConnectionDetail.Timeout, "TLS handshake failed" to EtaCodexConnectionDetail.Tls)
        for ((message, expected) in samples) {
            val result = checkNotNull(problem(JSONObject.NULL, message))
            assertEquals(expected, result.connection?.detail)
            assertEquals(503, result.connection?.httpStatus)
            assertEquals(EtaDiagnosticsIssue.ProviderUnavailable, result.issue)
        }
        assertEquals(EtaCodexConnectionDetail.Dns, problem("dns error", "operation timed out")?.connection?.detail)
        assertNull(problem("other error")?.connection?.detail)
        assertNull(problem("x".repeat(512) + "TLS handshake failed")?.connection?.detail)
        assertNull(problem(JSONObject().put("message", "request timed out"))?.connection?.detail)
        assertNull(problem("connection reset by peer", code = "other"))
        assertEquals(EtaDiagnosticsIssue.Authentication, problem("connection reset by peer", code = "unauthorized")?.issue)
    }

    @Test fun networkTraceKeepsOnlyKnownSignalsAndDistinguishesReadbackAndResumption() {
        val network = EtaNetworkTrace { EtaNetworkSignal() }
        val run = EtaDiagnosticRun.capture("2.1.0-oml.73", 213, 37, EtaConsoleAgent.Codex, null, request, null)
        assertFalse(network.observe(run.copy(outcome = EtaRunOutcome.Completed), false).json().has("network_timeline"))
        val failed = run.copy(elapsedMs = 1500, failureConnection = EtaCodexConnectionError(EtaCodexConnectionCode.StreamConnectionFailed, 503))
        repeat(4) { network.observe(failed, true) }
        network.mark(2000, EtaNetworkRecovery.Waiting)
        network.mark(3000, EtaNetworkRecovery.Resuming)
        val complete = network.observe(run.copy(elapsedMs = 3200, outcome = EtaRunOutcome.Completed), false)
        assertEquals(listOf("Started", "CheckingReply", "Failure", "Waiting", "Resuming", "Finished"),
            complete.networkTimeline.map { it.event.name })
        val raw = complete.json()
        assertEquals(complete, EtaDiagnosticRun.decode(raw))
        val rows = raw.getJSONArray("network_timeline")
        assertEquals(503, rows.getJSONObject(2).getInt("http_status"))
        rows.getJSONObject(0).put("ssid", "secret").put("transport", "secret").put("validated", "secret")
        rows.getJSONObject(1).put("event", "secret")
        rows.getJSONObject(2).put("code", "secret").put("http_status", 401).put("issue", "secret")
        rows.getJSONObject(4).put("elapsed_ms", 4000)
        val restored = checkNotNull(EtaDiagnosticRun.decode(raw))
        assertEquals(4, restored.networkTimeline.size)
        assertFalse(restored.json().toString().contains("secret"))
        assertFalse(restored.json().toString().contains("http_status"))
        assertTrue(checkNotNull(EtaDiagnosticRun.decode(raw.put("agent_cli", "qwen"))).networkTimeline.isEmpty())
    }

    @Test fun manyRecoverySignalsFitAlongsideToolCallsAndPreserveStartAndRecentEvents() {
        val network = EtaNetworkTrace { EtaNetworkSignal(EtaNetworkStatus.Available, EtaNetworkTransport.Vpn, true) }
        val trace = EtaRunTrace(0)
        repeat(ETA_TRACE_LIMIT) { index ->
            trace.tool("call-$index", EtaToolClassification(EtaToolCategory.Command), false, false, 10L + index)
            trace.tool("call-$index", EtaToolClassification(EtaToolCategory.Command), true, false, 11L + index)
            network.mark(10L + index, EtaNetworkRecovery.Retry, EtaDiagnosticsIssue.ProviderUnavailable,
                EtaCodexConnectionError(EtaCodexConnectionCode.StreamConnectionFailed, 502))
        }
        val run = EtaDiagnosticRun.capture("2.1.0-oml.73", 213, 37, EtaConsoleAgent.Codex, null,
            request.copy(ended = 2_000, trace = trace.finish(1000), outcome = EtaRunOutcome.Paused), EtaDiagnosticsIssue.Network)
        network.mark(900, EtaNetworkRecovery.Blocked)
        val last = network.observe(run, false)
        assertEquals(ETA_NETWORK_SAMPLE_LIMIT, last.networkTimeline.size)
        assertEquals(EtaNetworkRecovery.Started, last.networkTimeline.first().event)
        assertEquals(EtaNetworkRecovery.Blocked, last.networkTimeline.takeLast(2).first().event)
        assertEquals(EtaNetworkRecovery.Finished, last.networkTimeline.last().event)
        val journal = EtaDiagnosticJournal(MemoryFiles(), temporary = true)
        journal.record(UUID.randomUUID(), last)
        assertEquals(last, journal.read().second.single())
    }

    @Test fun sessionTagsAreStableOnlyWithinTheSameAgentAndInstallation() {
        val files = MemoryFiles()
        val actual = "codex-original-secret-thread"
        val tag = etaSessionTag(files, "codex", actual)
        assertEquals(24, tag.length)
        assertEquals(tag, etaSessionTag(files, "codex", actual))
        assertFalse(tag == etaSessionTag(files, "qwen", actual))
        assertFalse(tag == etaSessionTag(files, "codex", "next"))
        assertFalse(tag == etaSessionTag(MemoryFiles(), "codex", actual))
        val data = report(request.copy(sessionTag = tag)).json()
        assertFalse(data.toString().contains(actual))
        assertEquals(tag, EtaDiagnosticRun.decode(data)?.sessionTag)
        assertNull(EtaDiagnosticRun.decode(data.put("session_tag", actual))?.sessionTag)
        assertFalse(report(request.copy(sessionTag = actual)).json().has("session_tag"))
    }

    @Test fun timelineIsRedactedAndRoundTripsThroughContinuousRecordingAndZipExport() {
        val files = MemoryFiles()
        val journal = EtaDiagnosticJournal(files)
        val trace = EtaRunTrace(1000)
        val read = etaApiToolCategory("arch_read_file", JSONObject().put("path", "/root/private/file"))
        trace.record(EtaEvent.Progress(1, EtaPhase.Requesting), 1030)
        repeat(2) { index ->
            trace.record(EtaEvent.ToolStarted("arch_read_file", classification = read), 1040L + 100 * index)
            trace.record(EtaEvent.ToolFinished("arch_read_file", EtaToolResult("sensitive content")), 1060L + 100 * index)
        }
        val run = report(request.copy(ended = 1300, trace = trace.finish(1300), outcome = EtaRunOutcome.Completed))
        val key = UUID(12, 31)
        journal.record(key, run)
        assertTrue(files.names().isEmpty())
        journal.setRecording(true)
        journal.record(key, run)
        val saved = EtaDiagnosticJournal(files).read().second.single()
        assertEquals(run, saved)
        val exported = unpack(EtaDiagnosticExport(saved, listOf(saved)))
        val data = JSONObject(exported.getValue("last-run.json")).getJSONObject("activity")
        assertEquals(2, data.getInt("tool_count"))
        assertEquals(1, data.getInt("repeated_reads"))
        assertEquals(40L, data.getLong("tools_ms"))
        assertEquals("read", data.getJSONArray("timeline").getJSONObject(0).getString("action"))
        for (secret in listOf("private", "sensitive", key.toString(), read.readKeys.single())) {
            assertFalse(exported.values.any { it.contains(secret) })
        }
        files.write("trace-$key.json", "not-json".toByteArray())
        val summary = journal.read().second.single()
        assertTrue(summary.trace!!.calls.isEmpty())
        assertEquals(2, summary.trace.toolCount)
    }

    @Test fun maximumTracesRemainBoundedAndAreEvictedWithTheirOwnRun() {
        val files = MemoryFiles()
        val journal = EtaDiagnosticJournal(files)
        val trace = EtaRunTrace(1)
        repeat(ETA_TRACE_LIMIT) { i ->
            trace.tool("call-$i", EtaToolClassification(EtaToolCategory.Verify), false, false, 10L + i)
            trace.tool("call-$i", EtaToolClassification(EtaToolCategory.Verify), true, false, 11L + i)
        }
        val completed = report(request.copy(ended = 3400, trace = trace.finish(2401)))
        journal.setRecording(true)
        for (i in 0..ETA_DIAGNOSTIC_LOG_LIMIT) journal.record(UUID(1, i.toLong()), completed)
        assertFalse("trace-${UUID(1, 0)}.json" in files.names())
        assertEquals(ETA_DIAGNOSTIC_LOG_LIMIT, files.names().count { it.startsWith("trace-") })
        assertEquals(List(ETA_DIAGNOSTIC_LOG_LIMIT) { completed }, journal.read().second)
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

    @Test fun launcherOnlyArchivesExcludeAgentWindowsAndTaskCounters() {
        val sample = LauncherSession(210, 37, 0, listOf(
            LauncherEvent(5, Area.Home, Signal.Start),
            LauncherEvent(10, Area.Service, Signal.Ready),
            LauncherEvent(20, Area.Tasks, Signal.Start, value = 2),
            LauncherEvent(21, Area.Eta, Signal.Request),
        ))
        val state = """{"active_frames":[{"area":"Home"},{"area":"Eta","drawn":153}],"completed_frames":[{"area":"Home"},{"area":"Eta","drawn":500}]}"""
        val report = LauncherReport(sample, listOf(sample), state, true, false, "[1]")
        val archive = EtaDiagnosticExport(null, emptyList(), launcher = report)
        assertEquals(setOf("oml-runtime.json", "oml-session.json"), unpack(archive).keys)
        val files = unpack(archive.copy(includePast = true))
        for (name in listOf("oml-session.json", "oml-history.json", "oml-runtime.json")) {
            val text = files.getValue(name)
            assertTrue("Home" in text)
            assertFalse("Eta" in text || "Service" in text || "Tasks" in text)
        }
        assertEquals("[1]", files.getValue("android-exits.json"))
        val onlyTotals = report.copy(runtime = """{"completed_frames":[{"area":"Eta"},{"area":"Home"}]}""")
        val filtered = onlyTotals.files(includeHistory = false, includeEta = false).getValue("oml-runtime.json")
        assertTrue("Home" in filtered)
        assertFalse("Eta" in filtered)
        val full = EtaDiagnosticSnapshot(false, null, emptyList(), false).selected(false)
            .copy(launcher = report, includePast = true)
        assertTrue("Eta" in unpack(full).getValue("oml-runtime.json"))
        assertTrue("Tasks" in unpack(full).getValue("oml-session.json"))
        assertTrue("Service" in unpack(full).getValue("oml-history.json"))
    }
}
