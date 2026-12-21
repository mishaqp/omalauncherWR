package dev.omalauncher.eta

import android.content.Context
import android.os.Build
import android.os.SystemClock
import dev.omalauncher.BuildConfig
import dev.omalauncher.diagnostics.Area
import dev.omalauncher.diagnostics.LauncherDiagnostics
import dev.omalauncher.diagnostics.LauncherReport
import dev.omalauncher.diagnostics.ProblemWindow
import dev.omalauncher.diagnostics.Signal
import dev.omalauncher.linux.EtaRootCheck
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaCodexConnectionCode(val wire: String) {
    HttpConnectionFailed("httpConnectionFailed"),
    StreamConnectionFailed("responseStreamConnectionFailed"),
    StreamDisconnected("responseStreamDisconnected"),
    RetryLimit("responseTooManyFailedAttempts"),
}

internal enum class EtaCodexConnectionDetail(val wire: String, private vararg val signatures: String) {
    StreamClosed("stream_closed", "stream closed before response.completed"),
    ResetByPeer("reset_by_peer", "connection reset by peer"),
    Dns("dns", "dns resolution failed", "temporary failure in name resolution", "failed to lookup address information",
        "name or service not known", "dns error"),
    Timeout("timeout", "connection timed out", "operation timed out", "request timed out", "timed out waiting for response",
        "idle timeout waiting for sse", "connection timeout"),
    Tls("tls", "tls handshake failed", "tls error", "certificate verify failed", "invalid peer certificate");

    companion object {
        fun match(value: Any?): EtaCodexConnectionDetail? {
            val fragment = (value as? String)?.take(512) ?: return null
            return entries.firstOrNull { detail -> detail.signatures.any { fragment.contains(it, ignoreCase = true) } }
        }
    }
}

internal data class EtaCodexConnectionError(
    val code: EtaCodexConnectionCode,
    val httpStatus: Int?,
    val detail: EtaCodexConnectionDetail? = null,
) {
    fun summary() = if (detail == null) this else copy(detail = null)

    companion object {
        fun decode(code: Any?, status: Any?, detail: Any? = null): EtaCodexConnectionError? {
            val known = EtaCodexConnectionCode.entries.firstOrNull { it.wire == code } ?: return null
            val signal = EtaCodexConnectionDetail.entries.firstOrNull { it.wire == detail }
            return EtaCodexConnectionError(known, (status as? Int)?.takeIf { it in 400..599 }, signal)
        }
    }
}

internal data class EtaCodexError(val issue: EtaDiagnosticsIssue, val connection: EtaCodexConnectionError? = null)

internal enum class EtaDiagnosticsIssue {
    ServiceStart, ServiceEnded, StartupTimeout, TurnTimeout, Resume, Arch, CliMissing, Workspace, Busy,
    Permission, Protocol, Options, OutputLimit, ToolLimit, History, Authentication, Network, RateLimit,
    StreamInterrupted, ProviderRejected, ProviderUnavailable, CliUnavailable, InputLimit, ContextLimit, ThreadOpen, TurnRejected, TurnFailed, EmptyReply,
    SessionChanged, AccessChanged, AccessRevoked, AccessUnsupported, ScopeInvalid, ReadOnlyInterrupted,
    PrivacyBlocked, OutputUnconfirmed, RetryCancelled, RecordingEnded, Other;

    companion object {
        fun fromProviderFailure(failure: Exception): EtaDiagnosticsIssue = when (failure) {
            is EtaHttpException -> fromHttpStatus(failure.status)
            is java.net.SocketTimeoutException, is EtaProviderTimeout -> TurnTimeout
            is EtaResponseFailure -> failure.issue
            is java.io.EOFException -> StreamInterrupted
            is java.net.UnknownHostException, is java.net.SocketException, is javax.net.ssl.SSLException -> Network
            is EtaPageNotCreated -> TurnFailed
            is org.json.JSONException, is IllegalArgumentException, is IllegalStateException, is java.io.IOException -> Protocol
            else -> Other
        }

        fun fromHttpStatus(status: Int): EtaDiagnosticsIssue = when (status) {
            401 -> Authentication
            403 -> Permission
            408, 504 -> TurnTimeout
            429 -> RateLimit
            in 400..499 -> ProviderRejected
            in 500..599 -> ProviderUnavailable
            else -> Other
        }

        fun codexError(error: JSONObject?): EtaCodexError? {
            val info = error?.opt("codexErrorInfo")?.takeUnless { it == JSONObject.NULL }
                ?: error?.optJSONObject("data")?.opt("codexErrorInfo")
            val kind = when (info) {
                is String -> info
                is JSONObject -> info.keys().asSequence().singleOrNull()
                else -> null
            } ?: return null
            val connection = EtaCodexConnectionError.decode(kind, (info as? JSONObject)?.optJSONObject(kind)?.opt("httpStatusCode"))
            if (connection != null) {
                val detail = EtaCodexConnectionDetail.match(error?.opt("additionalDetails"))
                    ?: EtaCodexConnectionDetail.match(error?.opt("message"))
                return EtaCodexError(connection.httpStatus?.let(::fromHttpStatus) ?: Network, connection.copy(detail = detail))
            }
            val issue = when (kind) {
                "contextWindowExceeded" -> ContextLimit
                "sessionBudgetExceeded", "usageLimitExceeded", "apiKeySpendLimitExceeded", "projectSpendLimitExceeded",
                "organizationSpendLimitExceeded", "rateLimitExceeded" -> RateLimit
                "flexUnavailable", "serverOverloaded", "internalServerError", "policyCapacityUnavailable" -> ProviderUnavailable
                "modelNotFound" -> Options
                "unauthorized" -> Authentication
                "tooManyDenials", "sandboxError", "inferenceHookDenied", "cyberPolicy", "bioPolicy",
                "misalignmentPolicyViolation" -> Permission
                "badRequest" -> ProviderRejected
                "threadRollbackFailed" -> Resume
                "activeTurnNotSteerable" -> Busy
                else -> return null
            }
            return EtaCodexError(issue)
        }

        fun codexRpcError(error: JSONObject?): EtaCodexError? {
            if (error == null) return null
            codexError(error)?.let { return it }
            val data = error.optJSONObject("data")
            val issue = when {
                error.opt("code") == -32001 -> Busy
                data?.opt("reason") == "serverShuttingDown" -> CliUnavailable
                data?.opt("input_error_code") == "input_too_large" -> InputLimit
                else -> return null
            }
            return EtaCodexError(issue)
        }

        fun fromReason(reason: String): EtaDiagnosticsIssue = when (reason) {
            "startup_timeout" -> StartupTimeout
            "turn_timeout" -> TurnTimeout
            "resume_failed", "resume_mismatch", "invalid_thread", "thread_missing" -> Resume
            "linux_stopped" -> Arch
            "launch_failed" -> CliUnavailable
            "thread_failed" -> ThreadOpen
            "codex_missing", "qwen_missing", "opencode_missing", "agent_missing", "command_missing" -> CliMissing
            "workspace_missing" -> Workspace
            "thread_busy", "lock_unavailable" -> Busy
            "permission_unavailable", "root_unavailable", "approval_overflow" -> Permission
            "protocol_error", "protocol_limit", "initialize_failed", "invalid_frame", "frame_too_large",
            "io_failed", "write_failed", "process_exited" -> Protocol
            "options_unavailable" -> Options
            "turn_failed" -> TurnFailed
            "empty_reply" -> EmptyReply
            ETA_TOOL_LOOP -> ToolLimit
            ETA_CONSOLE_OUTPUT_LIMIT, "max_tokens", "max_turn_requests" -> OutputLimit
            "authentication_required" -> Authentication
            else -> Other
        }
    }
}

internal data class EtaDiagnosticRun(
    val version: String,
    val versionCode: Int,
    val androidSdk: Int,
    val cli: EtaConsoleAgent?,
    val api: EtaProviderId?,
    val phase: EtaPhase,
    val outcome: EtaRunOutcome?,
    val issue: EtaDiagnosticsIssue?,
    val elapsedMs: Long,
    val readyMs: Long?,
    val firstReplyMs: Long?,
    val toolMs: Long?,
    val qwenRoute: EtaQwenSessionOpen?,
    val turnSentMs: Long? = null,
    val turnAcceptedMs: Long? = null,
    val retryCount: Int = 0,
    val retryIssue: EtaDiagnosticsIssue? = null,
    val codexOpen: EtaCodexSessionOpen? = null,
    val firstModelActivityMs: Long? = null,
    val lastRetryConnection: EtaCodexConnectionError? = null,
    val failureConnection: EtaCodexConnectionError? = null,
    val screenStage: EtaReviewStage? = null,
    val screenCalls: Int? = null,
    val launch: EtaConsoleLaunch? = null,
    val filesReadyMs: Long? = null,
    val sessionTag: String? = null,
    val trace: EtaTraceSnapshot? = null,
    val access: EtaAccessGrant? = null,
    val rounds: Int = 0,
    val tools: Int = 0,
    val tokens: Long? = null,
    val retryDelay: Long? = null,
    val networkTimeline: List<EtaNetworkSample> = emptyList(),
    val codexFailureCode: EtaCodexFailureCode? = null,
    val codexReplyCheck: EtaCodexReplyCheck? = null,
) {
    fun networkJson() = networkTimeline.takeIf { cli == EtaConsoleAgent.Codex && it.isNotEmpty() }
        ?.let { JSONArray(it.map(EtaNetworkSample::json)) }

    fun json(): JSONObject = JSONObject().put("schema", 1).put("app_version", version).put("app_version_code", versionCode)
        .put("android_sdk", androidSdk).putOpt("agent_cli", cli?.bin).putOpt("api_provider", api?.name)
        .put("phase", phase.name).putOpt("outcome", outcome?.name).putOpt("issue", issue?.name)
        .putOpt("session_tag", etaValidSessionTag(sessionTag)).putOpt("activity", trace?.json())
        .putOpt("screen_stage", screenStage?.name).putOpt("screen_calls", screenCalls)
        .put("elapsed_ms", elapsedMs).putOpt("agent_ready_ms", readyMs).putOpt("first_reply_ms", firstReplyMs)
        .putOpt("tool_activity_ms", toolMs).putOpt("qwen_open", qwenRoute?.method)
        .putOpt("cli_process_start_ms", launch?.processMs).putOpt("cli_acquire_ms", launch?.acquireMs)
        .putOpt("cli_warm", launch?.warm).putOpt("cli_fallback", launch?.fallback)
        .putOpt("cli_environment", launch?.environment?.wire)
        .putOpt("cli_access_mode", access?.mode?.name)
        .putOpt("cli_access_scope", access?.takeUnless { it.mode == EtaAccessMode.Default }?.scope?.name)
        .putOpt("files_ready_ms", filesReadyMs)
        .putOpt("rounds", rounds.takeIf { it > 0 }).putOpt("tools", tools.takeIf { it > 0 })
        .putOpt("reported_tokens", tokens).putOpt("retry_wait_ms", retryDelay)
        .putOpt("turn_sent_ms", turnSentMs).putOpt("turn_accepted_ms", turnAcceptedMs)
        .putOpt("retry_count", retryCount.takeIf { it > 0 }).putOpt("last_retry_issue", retryIssue?.name)
        .putOpt("codex_open", codexOpen?.wire).putOpt("first_model_activity_ms", firstModelActivityMs)
        .putOpt("last_retry_code", lastRetryConnection?.code?.wire).putOpt("last_retry_http_status", lastRetryConnection?.httpStatus)
        .putOpt("failure_code", failureConnection?.code?.wire).putOpt("failure_http_status", failureConnection?.httpStatus)
        .putOpt("codex_failure_reason", codexFailureCode?.wire?.takeIf { cli == EtaConsoleAgent.Codex })
        .putOpt("codex_reply_check", codexReplyCheck?.wire?.takeIf { cli == EtaConsoleAgent.Codex && codexFailureCode?.canCheckReply == true })
        .putOpt("network_timeline", networkJson())

    companion object {
        private val versionPattern = Regex("[a-zA-Z0-9._+\\-]{1,48}")

        fun capture(
            version: String, versionCode: Int, androidSdk: Int, cli: EtaConsoleAgent?, api: EtaProviderId?,
            telemetry: EtaRunTelemetry, issue: EtaDiagnosticsIssue?, observedAt: Long = telemetry.began,
        ): EtaDiagnosticRun {
            fun stamp(time: Long?): Long? = time?.minus(telemetry.began)?.coerceAtLeast(0)
            val now = telemetry.ended ?: observedAt
            val codex = telemetry.codex.takeIf { cli == EtaConsoleAgent.Codex }
            return EtaDiagnosticRun(version.takeIf(versionPattern::matches) ?: "unknown", versionCode, androidSdk,
                cli, api.takeIf { cli == null }, telemetry.phase, telemetry.outcome, issue, stamp(now) ?: 0L,
                stamp(telemetry.agentReady), stamp(telemetry.firstReply), telemetry.toolActivity?.millisAt(now), telemetry.qwenOpen,
                stamp(telemetry.turnSent), stamp(telemetry.turnAccepted), telemetry.retryCount.coerceIn(0, ETA_CODEX_RETRY_COUNT_LIMIT),
                telemetry.retryIssue, codex?.open, stamp((telemetry.firstCliActivity ?: codex?.firstModelActivity).takeIf { cli != null }),
                codex?.lastRetryConnection, codex?.failureConnection,
                telemetry.screenStage, telemetry.round.coerceIn(0, ETA_REVIEW_CALLS).takeIf { telemetry.screenStage != null },
                telemetry.cliLaunch.takeIf { cli != null }, stamp(telemetry.filesReady).takeIf { cli != null },
                etaValidSessionTag(telemetry.sessionTag), telemetry.trace, telemetry.access.takeIf { cli != null },
                telemetry.round, telemetry.trace?.toolCount ?: telemetry.toolCount, telemetry.reportedTokens.takeIf { telemetry.usageReports > 0 },
                telemetry.retryAt?.let { (it - now).coerceAtLeast(0) },
                codexFailureCode = codex?.failureCode, codexReplyCheck = codex?.replyCheck)
        }

        fun decode(json: JSONObject): EtaDiagnosticRun? {
            if (json.optInt("schema") != 1) return null
            val version = json.optString("app_version").takeIf(versionPattern::matches) ?: return null
            val code = json.optInt("app_version_code", -1).takeIf { it >= 0 } ?: return null
            val sdk = json.optInt("android_sdk", -1).takeIf { it in 1..1000 } ?: return null
            val phase = EtaPhase.entries.firstOrNull { it.name == json.opt("phase") } ?: return null
            fun millis(key: String) = json.optLong(key, -1).takeIf { it >= 0 }
            val retries = json.optInt("retry_count", 0).coerceIn(0, ETA_CODEX_RETRY_COUNT_LIMIT)
            val cli = EtaConsoleAgent.entries.firstOrNull { it.bin == json.opt("agent_cli") }
            val codex = cli == EtaConsoleAgent.Codex
            val failureCode = if (codex) EtaCodexFailureCode.decode(json.opt("codex_failure_reason")) else null
            val replyCheck = if (failureCode?.canCheckReply == true) {
                EtaCodexReplyCheck.entries.firstOrNull { it.wire == json.opt("codex_reply_check") }
            } else null
            fun launch(): EtaConsoleLaunch? {
                if (cli == null) return null
                return EtaConsoleLaunch(millis("cli_process_start_ms") ?: return null, millis("cli_acquire_ms") ?: return null,
                    json.opt("cli_warm") as? Boolean ?: return null, json.opt("cli_fallback") as? Boolean ?: return null,
                    EtaConsoleEnvironment.entries.firstOrNull { it.wire == json.opt("cli_environment") })
            }
            fun access(): EtaAccessGrant? {
                if (cli == null) return null
                val mode = EtaAccessMode.entries.firstOrNull { it.name == json.opt("cli_access_mode") } ?: return null
                if (mode == EtaAccessMode.Default) return EtaAccessGrant()
                val scope = EtaAccessScope.entries.firstOrNull { it.name == json.opt("cli_access_scope") } ?: return null
                return EtaAccessGrant(mode, scope)
            }
            val stage = EtaReviewStage.entries.firstOrNull { it.name == json.opt("screen_stage") }
            val elapsed = millis("elapsed_ms") ?: return null
            return EtaDiagnosticRun(version, code, sdk, cli,
                EtaProviderId.entries.firstOrNull { it.name == json.opt("api_provider") }, phase,
                EtaRunOutcome.entries.firstOrNull { it.name == json.opt("outcome") },
                EtaDiagnosticsIssue.entries.firstOrNull { it.name == json.opt("issue") }, elapsed,
                millis("agent_ready_ms"), millis("first_reply_ms"), millis("tool_activity_ms"),
                EtaQwenSessionOpen.entries.firstOrNull { it.method == json.opt("qwen_open") },
                millis("turn_sent_ms"), millis("turn_accepted_ms"), retries,
                EtaDiagnosticsIssue.entries.firstOrNull { retries > 0 && it.name == json.opt("last_retry_issue") },
                EtaCodexSessionOpen.entries.firstOrNull { codex && it.wire == json.opt("codex_open") },
                millis("first_model_activity_ms").takeIf { cli != null },
                EtaCodexConnectionError.decode(json.opt("last_retry_code"), json.opt("last_retry_http_status")).takeIf { codex && retries > 0 },
                EtaCodexConnectionError.decode(json.opt("failure_code"), json.opt("failure_http_status")).takeIf { codex },
                stage, json.optInt("screen_calls", 0).coerceIn(0, ETA_REVIEW_CALLS).takeIf { stage != null },
                launch(), millis("files_ready_ms").takeIf { cli != null },
                etaValidSessionTag(json.opt("session_tag")), json.optJSONObject("activity")?.let(EtaTraceSnapshot::decode), access(),
                json.optInt("rounds", 0).coerceAtLeast(0), json.optInt("tools", 0).coerceAtLeast(0),
                (json.opt("reported_tokens") as? Number)?.toLong()?.takeIf { it >= 0 }, millis("retry_wait_ms"),
                if (codex) EtaNetworkSample.decode(json.optJSONArray("network_timeline"), elapsed) else emptyList(),
                failureCode, replyCheck)
        }
    }
}

internal const val ETA_DIAGNOSTIC_LOG_LIMIT = 64

internal class EtaDiagnosticJournal(private val files: EtaPrivateFiles, private val temporary: Boolean = false) {
    private data class Entry(val key: UUID, val run: EtaDiagnosticRun, val network: Boolean)
    private data class State(val recording: Boolean, val entries: List<Entry>)

    fun read(active: Set<UUID>? = null): Pair<Boolean, List<EtaDiagnosticRun>> = files.locked {
        val state = readState()
        state.recording to state.entries.map { entry ->
            val run = if (active != null && entry.key !in active && entry.run.outcome == null && entry.run.issue == null) {
                entry.run.copy(issue = EtaDiagnosticsIssue.RecordingEnded)
            } else entry.run
            val summary = run.trace
            if (!entry.network && (summary == null || summary.toolCount == 0)) return@map run
            runCatching {
                val bytes = files.read("trace-${entry.key}.json", MAX_TRACE_BYTES) ?: return@map run
                val details = JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
                val trace = EtaTraceSnapshot.decode(details)?.takeIf { it.copy(calls = emptyList()) == summary }
                val timeline = if (entry.network && run.cli == EtaConsoleAgent.Codex && details.optLong("network_elapsed_ms", -1) == run.elapsedMs) {
                    EtaNetworkSample.decode(details.optJSONArray("network_timeline"), run.elapsedMs)
                } else emptyList()
                run.copy(trace = trace ?: summary, networkTimeline = timeline)
            }.getOrDefault(run)
        }
    }

    fun setRecording(recording: Boolean) = files.locked {
        val current = readState()
        if (recording != current.recording) save(current.copy(recording = recording))
    }

    fun record(key: UUID, run: EtaDiagnosticRun) = files.locked {
        val current = readState()
        if (!current.recording && !temporary) return@locked
        val index = current.entries.indexOfFirst { it.key == key }
        val trace = run.trace
        val network = run.networkJson()
        if (network != null || trace != null && trace.calls.isNotEmpty()) {
            val details = trace?.json() ?: JSONObject()
            if (network != null) details.put("network_timeline", network).put("network_elapsed_ms", run.elapsedMs)
            val bytes = details.toString().encodeToByteArray()
            check(bytes.size <= MAX_TRACE_BYTES)
            files.write("trace-$key.json", bytes)
        }
        val entry = Entry(key, run.copy(trace = trace?.copy(calls = emptyList()), networkTimeline = emptyList()), network != null)
        val entries = if (index < 0) current.entries + entry else current.entries.toMutableList().apply { set(index, entry) }
        val kept = entries.takeLast(ETA_DIAGNOSTIC_LOG_LIMIT)
        save(current.copy(entries = kept))
        if (index < 0) {
            val names = kept.mapTo(mutableSetOf()) { "trace-${it.key}.json" }
            for (file in files.names()) if (file.startsWith("trace-") && file.endsWith(".json") && file !in names) files.delete(file)
        }
    }

    private fun readState(): State {
        val bytes = files.read("journal.json", MAX_BYTES) ?: return State(false, emptyList())
        val json = JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
        val entries = json.getJSONArray("entries")
        val start = (entries.length() - ETA_DIAGNOSTIC_LOG_LIMIT).coerceAtLeast(0)
        val records = (start until entries.length()).mapNotNull { index ->
            val entry = entries.optJSONObject(index) ?: return@mapNotNull null
            val key = runCatching { UUID.fromString(entry.getString("key")) }.getOrNull() ?: return@mapNotNull null
            val run = entry.optJSONObject("run")?.let(EtaDiagnosticRun::decode) ?: return@mapNotNull null
            Entry(key, run, entry.opt("network") == true)
        }
        return State(json.getBoolean("recording"), records)
    }

    private fun save(state: State) {
        val entries = JSONArray(state.entries.map { entry ->
            JSONObject().put("key", entry.key.toString()).put("run", entry.run.json()).putOpt("network", entry.network.takeIf { it })
        })
        val bytes = JSONObject().put("recording", state.recording).put("entries", entries).toString().encodeToByteArray()
        check(bytes.size <= MAX_BYTES)
        files.write("journal.json", bytes)
    }

    private companion object {
        const val MAX_BYTES = 160 * 1024
        const val MAX_TRACE_BYTES = 64 * 1024
    }
}

internal data class EtaRootDiagnostic(val agent: EtaConsoleAgent?, val result: EtaRootCheck) {
    fun json() = JSONObject().put("schema", 1).putOpt("agent_cli", agent?.bin).put("check_result", result.name)
        .putOpt("source", "API".takeIf { agent == null })
}

internal data class EtaIncident(val window: ProblemWindow, val runs: List<EtaDiagnosticRun>)

internal data class EtaDiagnosticSnapshot(
    val recording: Boolean, val lastRun: EtaDiagnosticRun?, val logs: List<EtaDiagnosticRun>, val writeFailed: Boolean,
    val rootCheck: EtaRootDiagnostic? = null, val incident: EtaIncident? = null,
) {
    fun selected(includeLogs: Boolean) = EtaDiagnosticExport(lastRun, logs.takeIf { includeLogs }.orEmpty(),
        rootCheck?.takeIf { includeLogs || lastRun == null || lastRun.cli == it.agent }, includeEta = true, incident = incident)
}

internal data class EtaDiagnosticExport(
    val lastRun: EtaDiagnosticRun?, val logs: List<EtaDiagnosticRun>, val rootCheck: EtaRootDiagnostic? = null,
    val launcher: LauncherReport? = null, val includePast: Boolean = false, val includeEta: Boolean = false,
    val incident: EtaIncident? = null,
) {
    val hasContent: Boolean get() = launcher != null || lastRun != null || logs.isNotEmpty() || rootCheck != null

    fun files(): Map<String, String> = buildMap {
        launcher?.let { putAll(it.files(includePast, includeEta)) }
        if (includeEta && incident != null && incident.window == launcher?.problem?.window && incident.runs.isNotEmpty()) {
            put("eta-problem.json", JSONArray(incident.runs.map(EtaDiagnosticRun::json)).toString())
        }
        lastRun?.let { put("last-run.json", it.json().toString(2)) }
        rootCheck?.let { put("last-root-check.json", it.json().toString(2)) }
        if (logs.isNotEmpty()) put("recorded-runs.json", JSONArray(logs.map(EtaDiagnosticRun::json)).toString(2))
    }

    fun writeZip(target: OutputStream) {
        require(hasContent)
        ZipOutputStream(target).use { zip ->
            for ((name, contents) in files()) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(contents.encodeToByteArray())
                zip.closeEntry()
            }
        }
    }
}

internal object EtaDiagnostics {
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private val lock = Any()
    private val active = mutableSetOf<UUID>()
    private var latest: Pair<UUID, EtaDiagnosticRun>? = null
    private var writeFailed = false
    private var lastRootCheck: EtaRootDiagnostic? = null

    fun rootChecked(agent: EtaConsoleAgent?, result: EtaRootCheck) {
        synchronized(lock) { lastRootCheck = EtaRootDiagnostic(agent, result) }
    }

    fun refused(context: Context, agent: EtaConsoleAgent?, grant: EtaAccessGrant, reason: EtaDiagnosticsIssue) {
        val now = SystemClock.elapsedRealtime()
        val snapshot = capture(agent, null, EtaRunTelemetry(now, ended = now, outcome = EtaRunOutcome.Paused, access = grant), reason)
        val key = UUID.randomUUID()
        synchronized(lock) { latest = key to snapshot }
        LauncherDiagnostics.event(Area.Eta, Signal.Denied)
        save(journal(context), key, snapshot)
    }

    fun start(context: Context, localAgent: EtaConsoleAgent?, provider: EtaProviderId?, telemetry: EtaRunTelemetry): Run {
        val snapshot = capture(localAgent, provider, telemetry, null)
        val key = UUID.randomUUID()
        synchronized(lock) {
            latest = key to snapshot
            active += key
        }
        LauncherDiagnostics.event(Area.Eta, Signal.Request)
        val journal = journal(context)
        save(journal, key, snapshot)
        val network = if (localAgent == EtaConsoleAgent.Codex && telemetry.codex != null) {
            EtaNetworkTrace.android(context.applicationContext, telemetry.began)
        } else null
        return Run(journal, key, snapshot, telemetry.began, network)
    }

    suspend fun read(context: Context): EtaDiagnosticSnapshot = withContext(worker) {
        val keys = synchronized(lock) { active.toSet() }
        val (recording, entries) = journal(context).read(keys)
        val incident = LauncherDiagnostics.readProblem { folder, window ->
            runCatching { EtaIncident(window, incidentJournal(folder).read(keys).second) }
        }
        synchronized(lock) {
            EtaDiagnosticSnapshot(recording, latest?.second, entries, writeFailed || incident?.isFailure == true,
                lastRootCheck, incident?.getOrNull())
        }
    }

    suspend fun setRecording(context: Context, recording: Boolean) = withContext(worker) {
        if (!recording) LauncherDiagnostics.stopProblem()
        journal(context).setRecording(recording)
        synchronized(lock) { writeFailed = false }
    }

    private fun incidentJournal(folder: File) =
        EtaDiagnosticJournal(EtaChatStore(folder, null).privateFiles("diagnostics-v1"), temporary = true)

    private fun journal(context: Context) = EtaDiagnosticJournal(EtaChatStore(context.applicationContext, null).privateFiles("diagnostics-v1"))

    private fun capture(agent: EtaConsoleAgent?, provider: EtaProviderId?, telemetry: EtaRunTelemetry, issue: EtaDiagnosticsIssue?) =
        EtaDiagnosticRun.capture(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, Build.VERSION.SDK_INT,
            agent, provider, telemetry, issue, SystemClock.elapsedRealtime())

    private fun save(journal: EtaDiagnosticJournal, key: UUID, snapshot: EtaDiagnosticRun) {
        LauncherDiagnostics.duringProblem { folder -> incidentJournal(folder).record(key, snapshot) }
        scope.launch {
            val failed = runCatching { journal.record(key, snapshot) }.isFailure
            synchronized(lock) { writeFailed = failed }
        }
    }

    class Run internal constructor(
        private val journal: EtaDiagnosticJournal,
        private val key: UUID,
        private var previous: EtaDiagnosticRun,
        private val began: Long,
        private val network: EtaNetworkTrace?,
    ) {
        private var lastSaveMs = 0L

        @Synchronized
        fun recovery(event: EtaNetworkRecovery) {
            if (network == null || previous.outcome != null) return
            val elapsed = (SystemClock.elapsedRealtime() - began).coerceAtLeast(previous.elapsedMs)
            publish(previous.copy(elapsedMs = elapsed, networkTimeline = network.mark(elapsed, event)))
        }

        @Synchronized
        fun update(telemetry: EtaRunTelemetry, issue: EtaDiagnosticsIssue? = null) {
            val snapshot = capture(previous.cli, previous.api, telemetry, issue)
            publish(network?.observe(snapshot, telemetry.codex?.checkingReply == true) ?: snapshot)
        }

        private fun publish(current: EtaDiagnosticRun) {
            if (current == previous || current.outcome == null &&
                current.copy(elapsedMs = previous.elapsedMs, toolMs = previous.toolMs) == previous) return
            previous = current
            synchronized(lock) {
                if (current.outcome != null) active -= key
                if (current.outcome != null || latest?.first == key) latest = key to current
            }
            if (current.outcome != null) {
                val signal = when (current.outcome) {
                    EtaRunOutcome.Completed -> Signal.Done
                    EtaRunOutcome.Failed -> Signal.Failure
                    EtaRunOutcome.Stopped -> Signal.Cancel
                    EtaRunOutcome.Paused -> Signal.Paused
                    EtaRunOutcome.NeedsInput -> Signal.Waiting
                }
                LauncherDiagnostics.event(Area.Eta, signal, current.tools, began)
            }
            if (current.outcome == null && current.trace != null && current.elapsedMs - lastSaveMs < 2_000) return
            lastSaveMs = current.elapsedMs
            save(journal, key, current)
        }
    }
}
