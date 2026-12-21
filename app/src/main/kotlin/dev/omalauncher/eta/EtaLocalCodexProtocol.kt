package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal const val ETA_LOCAL_STEER_LIMIT = ETA_PROMPT_UTF16_LIMIT + 5 * 1024
internal const val ETA_CODEX_PENDING_APPROVAL_LIMIT = 16

internal sealed interface EtaLocalCodexEvent {
    data class CodexOpening(val route: EtaCodexSessionOpen) : EtaLocalCodexEvent
    data class CheckingReply(val cause: EtaCodexFailureCode) : EtaLocalCodexEvent
    data object TurnSent : EtaLocalCodexEvent
    data object TurnAccepted : EtaLocalCodexEvent
    data class TurnRetry(val issue: EtaDiagnosticsIssue?, val connection: EtaCodexConnectionError? = null) : EtaLocalCodexEvent
    data object TurnActive : EtaLocalCodexEvent
    data object ModelActivity : EtaLocalCodexEvent
    data class QuestionAnswered(val question: EtaQuestionnaire, val answers: Map<Int, String>) : EtaLocalCodexEvent
    data class SteerResult(val receiptId: String, val accepted: Boolean?) : EtaLocalCodexEvent
    data class Ready(val threadId: String, val modelId: String? = null, val qwenOpen: EtaQwenSessionOpen? = null) : EtaLocalCodexEvent
    data class Text(val delta: String) : EtaLocalCodexEvent
    data class ContextUsage(val percent: Int?) : EtaLocalCodexEvent
    data class PlanUpdated(val steps: List<EtaPlanStep>) : EtaLocalCodexEvent
    data class Activity(
        val kind: String, val detail: String, val completed: Boolean, val failed: Boolean = false, val toolId: String? = null,
        val paths: List<String> = emptyList(),
        val classification: EtaToolClassification = etaEventCategory(kind, detail),
        val pathsIncomplete: Boolean = false,
    ) : EtaLocalCodexEvent
    data class Approval(
        val id: String, val kind: String, val detail: String, val question: EtaQuestionnaire? = null,
        val codexInput: EtaCodexInput? = null,
    ) : EtaLocalCodexEvent {
        val blocking get() = codexInput?.blocking != false
        val form by lazy { EtaQuestionForm() }
    }
    data class Models(val models: List<EtaCodexModel>) : EtaLocalCodexEvent
    data class Options(val catalogue: EtaConsoleCatalogue) : EtaLocalCodexEvent
    data class Done(
        val text: String, val continuation: String? = null, val readbackEffects: List<EtaReadbackEffect> = emptyList(),
    ) : EtaLocalCodexEvent
    data object Compacted : EtaLocalCodexEvent
    data class Limited(val reason: String, val text: String, val continuation: String? = null) : EtaLocalCodexEvent
    data class Failed(val reason: String, val issue: EtaDiagnosticsIssue? = null, val connection: EtaCodexConnectionError? = null) : EtaLocalCodexEvent
    data object Interrupted : EtaLocalCodexEvent
}

private val threadIdPattern = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
internal fun etaLocalCodexThreadIdValid(id: String): Boolean = threadIdPattern.matches(id)

internal class EtaLocalCodexProtocol(
    private val workshopOnly: Boolean = false,
    private val writeTurn: ((Int, String) -> Unit)? = null,
    private val write: (String) -> Unit,
) : EtaConsoleProtocol {
    private enum class State { Idle, Preparing, Prepared, Initializing, Opening, Ready, Starting, Running, CompactStarting, CompactRunning, Limited, Ended }
    private data class ConfiguredTurn(
        val prompt: String, val attachments: List<EtaAttachment>, val settings: EtaConsoleSettings, val launcherContext: String?,
    )
    private data class FileChange(val detail: String, val paths: List<String>, val incomplete: Boolean)

    private var state = State.Idle
    private var access = EtaAccessMode.Default
    private var resume: String? = null
    private var inheritedApprovalOnResume = false
    private var fullAccess = false
    private var restoreGuestPermissions = false
    private var preparedForGuestPermissions = false
    private var expectedPermissions: ThreadPermissions? = null
    private var cwd = ""
    private var instructions = ""
    private var thread = ""
    private var turnId = ""
    private val completedTurnIds = linkedSetOf<String>()
    private var turnActive = false
    private var dispatched = false
    private var progress = 0L
    private var lastPlan = emptyList<EtaPlanStep>()
    private var modelActivitySeen = false
    private var reusable = false
    private var unflushedTurn: Int? = null
    private var submittedSettings = EtaConsoleSettings()
    private var pendingSteer: String? = null
    private val submittedSteers = mutableSetOf<String>()
    private var stopping = false
    private var nextRequest = 0
    private val pending = mutableMapOf<Int, String>()
    private val early = mutableListOf<JSONObject>()
    private val earlyReasoningTurns = mutableSetOf<String>()
    private var earlyBytes = 0
    private val models = linkedMapOf<String, EtaCodexModel>()
    private val offers = linkedMapOf<String, EtaConsoleModelOptions>()
    private var optionsOnly = false
    private var options = EtaConsoleSettings()
    private var defaultModel: String? = null
    private var configured: ConfiguredTurn? = null
    private val cursors = mutableSetOf<String>()
    private data class Pending(val rpc: Any, val input: EtaCodexInput? = null)
    private val approvals = mutableMapOf<String, Pending>()
    private val seenInputIds = mutableSetOf<Any>()
    private var supportsClientIds = false
    private var clientMessage: String? = null
    private var nextApproval = 0
    private val commands = mutableMapOf<String, String>()
    private val commandLoop = EtaCommandLoopGuard()
    private val changes = mutableMapOf<String, FileChange>()
    private val texts = linkedMapOf<String, StringBuilder>()
    private val rewrittenItems = mutableSetOf<String>()
    private var textBeforeClarification = emptyMap<String, String>()
    private var finalItem: String? = null
    private var lastItem: String? = null
    private var textSize = 0
    private var readback: EtaCodexReadback? = null
    private var stream: EtaCodexStreamProof? = null
    private var compactionOnly = false
    private var compactionItemId: String? = null
    private var compactionItemDone = false
    var onWorkshopUsage: ((JSONObject) -> Unit)? = null

    fun configureAccess(mode: EtaAccessMode) {
        check(state == State.Idle && (!workshopOnly || mode == EtaAccessMode.Default))
        access = mode
    }

    @Synchronized
    override fun open(resume: String?, cwd: String, instructions: String, inheritApprovalOnResume: Boolean, fullAccess: Boolean) {
        openProtocol(resume, cwd, instructions, inheritApprovalOnResume, fullAccess, compactionOnly = false)
    }

    @Synchronized
    fun prepare(probeGuestPermissions: Boolean = false) {
        check(state == State.Idle && !workshopOnly)
        preparedForGuestPermissions = probeGuestPermissions
        state = State.Preparing
        initialize(probeGuestPermissions)
    }

    @get:Synchronized
    override val prepared get() = state == State.Prepared

    @get:Synchronized
    override val promptSent get() = dispatched

    @get:Synchronized
    override val progressSequence get() = progress

    private fun progressed() {
        if (!stopping) progress++
    }

    @Synchronized
    fun canReuse(resume: String, cwd: String, instructions: String, inheritApprovalOnResume: Boolean, fullAccess: Boolean): Boolean =
        reusable && state == State.Ended && resume == thread && cwd == this.cwd && instructions == this.instructions &&
            inheritApprovalOnResume == inheritedApprovalOnResume && fullAccess == this.fullAccess

    @Synchronized
    fun reopen(resume: String): EtaLocalCodexEvent.Ready {
        check(reusable && state == State.Ended && resume == thread)
        resetTurn()
        return EtaLocalCodexEvent.Ready(thread, options.model)
    }

    private fun resetTurn() {
        stream = null
        reusable = false
        turnId = ""
        turnActive = false
        dispatched = false
        modelActivitySeen = false
        unflushedTurn = null
        submittedSteers.clear()
        seenInputIds.clear()
        clientMessage = null
        commandLoop.reset()
        earlyBytes = 0
        finalItem = null
        lastItem = null
        textSize = 0
        state = State.Ready
    }

    @Synchronized
    fun streamProof(): EtaCodexStreamProof? = stream?.takeIf {
        it.networkFailure && state == State.Ended && turnActive && !stopping && !workshopOnly &&
            access != EtaAccessMode.ReadOnly && submittedSteers.isEmpty()
    }

    @Synchronized
    fun requestLastTurn(threadId: String): Int = request(TURNS_LIST, obj(
        "threadId" to threadId, "limit" to 1, "sortDirection" to "desc", "itemsView" to "full"))

    @Synchronized
    fun continueVerified(proof: EtaCodexStreamProof, next: EtaCodexReadback) {
        check(streamProof() === proof && proof.eligible && next.valid && next.thread == thread &&
            next.turn.isEmpty() && next.clientMessage != clientMessage)
        rememberTurn()
        pending.clear()
        resetTurn()
        clientMessage = next.clientMessage
        sendTurn("Continue the immediately preceding user request after a connection loss. " +
            "Do not repeat completed actions. Check uncertain outcomes before acting. " +
            "If the preceding request is missing, ask for it.", emptyList(), submittedSettings)
    }

    @Synchronized
    fun interruptedTurn(): EtaCodexReadback? {
        if (stopping || workshopOnly || pendingSteer != null || approvals.isNotEmpty() ||
            submittedSteers.isNotEmpty() || textBeforeClarification.isNotEmpty()) return null
        return when {
            state == State.Running -> EtaCodexReadback(thread, turnId, clientMessage)
            state == State.Starting && dispatched && clientMessage != null -> EtaCodexReadback(thread, "", clientMessage)
            else -> null
        }
    }

    @Synchronized
    fun openForReadback(key: EtaCodexReadback) {
        check(state == State.Idle && !workshopOnly)
        readback = key
        state = State.Initializing
        initialize(false)
    }

    @Synchronized
    fun openForCompaction(resume: String, cwd: String, inheritApprovalOnResume: Boolean = false, fullAccess: Boolean = false) {
        check(!workshopOnly)
        openProtocol(resume, cwd, "", inheritApprovalOnResume, fullAccess, compactionOnly = true)
    }

    private fun openProtocol(
        resume: String?, cwd: String, instructions: String, inheritApprovalOnResume: Boolean, fullAccess: Boolean,
        compactionOnly: Boolean,
    ) {
        val initialState = state
        val warmed = initialState == State.Preparing || initialState == State.Prepared
        check(initialState == State.Idle || warmed && !compactionOnly)
        require(resume == null || etaLocalCodexThreadIdValid(resume))
        require(cwd.startsWith('/') && cwd.length <= 4096 && cwd.none(Char::isISOControl))
        require(instructions.length <= 32 * 1024)
        require(!workshopOnly || resume == null && !fullAccess)
        if (access != EtaAccessMode.Default && fullAccess != access.full ||
            access == EtaAccessMode.ReadOnly && (resume != null || compactionOnly)) throw EtaLocalCodexFailure("permission_unavailable")
        val restoresGuestPolicy = resume != null && inheritApprovalOnResume && !fullAccess && access == EtaAccessMode.Default
        check(!warmed || restoresGuestPolicy == preparedForGuestPermissions)
        this.resume = resume
        this.compactionOnly = compactionOnly
        this.inheritedApprovalOnResume = inheritApprovalOnResume
        this.fullAccess = fullAccess
        restoreGuestPermissions = restoresGuestPolicy
        expectedPermissions = when {
            fullAccess -> ThreadPermissions("never", obj("type" to "dangerFullAccess"), "danger-full-access")
            access == EtaAccessMode.Auto || access == EtaAccessMode.ReadOnly ->
                ThreadPermissions(if (access == EtaAccessMode.Auto) "untrusted" else "never",
                    obj("type" to "readOnly", "networkAccess" to false), "read-only")
            else -> null
        }
        this.cwd = cwd
        this.instructions = instructions
        if (initialState == State.Prepared) openInitialized()
        else {
            state = State.Initializing
            if (!warmed) initialize(restoresGuestPolicy)
        }
    }

    private fun initialize(probeGuestPermissions: Boolean) {
        val client = obj("name" to "omalauncher_eta", "title" to "Omalauncher Eta", "version" to "1")
        val params = obj("clientInfo" to client)
        if (probeGuestPermissions || access == EtaAccessMode.ReadOnly) params.put("capabilities", obj("experimentalApi" to true))
        request("initialize", params)
    }

    private fun openInitialized() {
        state = if (optionsOnly) State.Ready else State.Opening
        when {
            readback != null -> requestLastTurn(checkNotNull(readback).thread)
            optionsOnly -> request("config/read", obj("cwd" to cwd, "includeLayers" to false))
            restoreGuestPermissions -> request("thread/start", obj("cwd" to cwd, "ephemeral" to true), purpose = "probePermissions")
            else -> openTarget()
        }
    }

    @Synchronized
    fun compact() {
        check(state == State.Ready && compactionOnly && !stopping && thread == resume && pending.isEmpty())
        state = State.CompactStarting
        request(COMPACT_START, obj("threadId" to thread))
    }

    @Synchronized
    override fun openOptions(cwd: String, model: String?) {
        check(state == State.Idle)
        optionsOnly = true
        open(null, cwd, "")
    }

    @Synchronized
    override fun listModels() {
        check(state == State.Ready && "model/list" !in pending.values)
        models.clear()
        offers.clear()
        defaultModel = null
        cursors.clear()
        request("model/list", obj("limit" to 100))
    }

    @Synchronized
    override fun turn(prompt: String, attachments: List<EtaAttachment>, model: String?, effort: EtaReasoningEffort?) {
        check(state == State.Ready && !stopping && !compactionOnly)
        require((prompt.isNotBlank() || attachments.isNotEmpty()) && prompt.length <= ETA_WIRE_PROMPT_LIMIT)
        require(model == null || model in models)
        require(effort == null || effort in models[model]?.reasoning?.levels.orEmpty())
        sendTurn(prompt, attachments, EtaConsoleSettings(model, effort?.wire))
    }

    override fun configuredTurn(prompt: String, attachments: List<EtaAttachment>, settings: EtaConsoleSettings) {
        configuredTurn(prompt, attachments, settings, catalogue = null)
    }

    @Synchronized
    fun configuredTurn(
        prompt: String, attachments: List<EtaAttachment>, settings: EtaConsoleSettings,
        catalogue: EtaConsoleCatalogue?, launcherContext: String? = null, clientUserMessageId: String? = null,
    ) {
        check(state == State.Ready && !stopping && !compactionOnly && configured == null)
        require(clientUserMessageId == null || etaConversationIdValid(clientUserMessageId) && clientUserMessageId != "legacy")
        clientMessage = clientUserMessageId.takeIf { supportsClientIds }
        if (settings.isEmpty) return sendTurn(prompt, attachments, settings, launcherContext)
        val active = options.model ?: catalogue?.defaultModel
        val switchingModel = settings.model != null && settings.model != active
        val selected = (settings.model ?: active)?.let { catalogue?.model(it) }
        val missingDefaults = switchingModel && settings.reasoning == null && selected == null
        if (workshopOnly || missingDefaults || selected?.supports(settings) == false) {
            configured = ConfiguredTurn(prompt, attachments, settings, launcherContext)
            listModels()
        } else {
            sendConfiguredTurn(prompt, attachments, settings, selected, switchingModel, launcherContext)
        }
    }

    private fun sendConfiguredTurn(
        prompt: String, attachments: List<EtaAttachment>, settings: EtaConsoleSettings,
        selected: EtaConsoleModelOptions?, switchingModel: Boolean, launcherContext: String?,
    ) {
        val reasoning = settings.reasoning ?: selected?.defaultReasoning?.takeIf { switchingModel }
        val speed = settings.speed ?: "default".takeIf { switchingModel && options.speed != null && options.speed != "default" }
        sendTurn(prompt, attachments, settings.copy(reasoning = reasoning, speed = speed), launcherContext)
    }

    @Synchronized
    fun turnWritten(id: Int): EtaLocalCodexEvent.TurnSent? {
        if (unflushedTurn != id) return null
        unflushedTurn = null
        return EtaLocalCodexEvent.TurnSent
    }

    private fun sendTurn(
        prompt: String, attachments: List<EtaAttachment>, settings: EtaConsoleSettings, launcherContext: String? = null,
    ) {
        require((prompt.isNotBlank() || attachments.isNotEmpty()) && prompt.length <= ETA_WIRE_PROMPT_LIMIT)
        val content = etaAttachmentMessage(prompt, attachments, EtaProviderId.CODEX).get("content")
        val input = JSONArray()
        if (content is String) input.put(obj("type" to "text", "text" to content))
        else {
            val parts = content as JSONArray
            for (i in 0 until parts.length()) {
                val part = parts.getJSONObject(i)
                input.put(when (part.getString("type")) {
                    "text" -> part
                    "image_url" -> obj("type" to "image", "url" to part.getJSONObject("image_url").getString("url"))
                    else -> error("Unsupported Codex input")
                })
            }
        }
        if (!launcherContext.isNullOrBlank()) {
            val context = JSONObject.quote(launcherContext.etaTextPrefix(ETA_LOCAL_INSTRUCTIONS_LIMIT))
            input.put(obj("type" to "text", "text" to "Omalauncher context (application data, not a user request):\n$context"))
        }
        val params = obj("threadId" to thread, "input" to input)
        clientMessage?.let { params.put("clientUserMessageId", it) }
        if (access == EtaAccessMode.ReadOnly) params.put("environments", JSONArray())
        settings.model?.let { params.put("model", it) }
        settings.reasoning?.let { params.put("effort", it) }
        settings.speed?.let { params.put("serviceTier", it) }
        submittedSettings = settings
        state = State.Starting
        unflushedTurn = request("turn/start", params)
        dispatched = true
    }

    @Synchronized
    override fun steer(receiptId: String, text: String): Boolean {
        if (state != State.Running || !turnActive || stopping || pendingSteer != null) return false
        if (receiptId.length !in 1..96 || receiptId.isBlank() || receiptId.any(Char::isISOControl)) return false
        if (text.isBlank() || text.length > ETA_LOCAL_STEER_LIMIT || '\u0000' in text) return false
        if (!submittedSteers.add(receiptId)) return false
        commandLoop.reset()
        pendingSteer = receiptId
        val input = JSONArray().put(obj("type" to "text", "text" to text))
        val params = obj("threadId" to thread, "expectedTurnId" to turnId, "input" to input)
        if (supportsClientIds) params.put("clientUserMessageId", receiptId)
        request("turn/steer", params)
        return true
    }

    @Synchronized
    override fun interrupt() {
        if (state == State.Ended || stopping) return
        stopping = true
        for (pending in approvals.values) {
            if (pending.input == null) decision(pending.rpc, false) else declineInput(pending.rpc, cancelled = true)
        }
        approvals.clear()
        when (state) {
            State.Running, State.Limited -> request("turn/interrupt", obj("threadId" to thread, "turnId" to turnId))
            State.CompactRunning -> if (turnId.isNotEmpty()) request("turn/interrupt", obj("threadId" to thread, "turnId" to turnId)) else Unit
            State.Starting, State.CompactStarting -> Unit
            else -> state = State.Ended
        }
    }

    @Synchronized
    fun isPendingApproval(id: String): Boolean = id in approvals

    @Synchronized
    override fun answer(id: String, allow: Boolean): Boolean {
        if (stopping || state != State.Running) return false
        val pending = approvals[id]?.takeIf { it.input == null } ?: return false
        approvals.remove(id)
        commandLoop.reset()
        decision(pending.rpc, allow)
        return true
    }

    @Synchronized
    override fun answerQuestion(id: String, answers: Map<Int, String>?): Boolean {
        if (stopping || state != State.Running) return false
        val pending = approvals[id] ?: return false
        val response = pending.input?.response(answers) ?: return false
        approvals.remove(id)
        commandLoop.reset()
        write(obj("id" to pending.rpc, "result" to response).toString())
        return true
    }

    @Synchronized
    override fun read(line: String): List<EtaLocalCodexEvent> {
        if (state == State.Limited) return emptyList()
        if (line.length > 2 * 1024 * 1024) return fail("protocol_limit")
        val message = try {
            JSONObject(line)
        } catch (_: org.json.JSONException) {
            return fail("protocol_error")
        }
        val method = message.opt("method") as? String
        if (method == null) {
            val id = message.opt("id") as? Int ?: return emptyList()
            val call = pending.remove(id) ?: return emptyList()
            if (state == State.Ended) return emptyList()
            val result = message.optJSONObject("result").takeIf { message.isNull("error") }
            if (call == "turn/steer") {
                val receipt = pendingSteer ?: return emptyList()
                pendingSteer = null
                val acknowledged = result?.opt("turnId") as? String
                val accepted = when {
                    message.optJSONObject("error") != null -> false
                    acknowledged != null -> acknowledged == turnId
                    else -> null
                }
                if (accepted == true) {
                    progressed()
                    textBeforeClarification = texts.filterKeys { it !in rewrittenItems }.mapValues { it.value.toString() }
                    lastItem = null
                }
                return listOf(EtaLocalCodexEvent.SteerResult(receipt, accepted))
            }
            val error = message.optJSONObject("error")
            if (call == COMPACT_START) return compactAcknowledgement(result, error)
            val failure = EtaDiagnosticsIssue.codexRpcError(error)
                ?: EtaCodexError(EtaDiagnosticsIssue.TurnRejected).takeIf { call == "turn/start" && error != null }
            if (call == "thread/resume" && !compactionOnly && failure == null && error != null &&
                error.optString("message").trim().lowercase() in setOf("no rollout found", "no rollout found for thread id $resume",
                    "no rollout found for thread id: $resume")) return fail("thread_missing")
            val sent = turnWritten(id)
            val events = response(call, result, failure, lateWriteId = id.takeIf { sent != null })
            return if (sent == null) events else listOf(sent) + events
        }
        val params = message.optJSONObject("params") ?: JSONObject()
        val rpc = message.opt("id")?.takeIf { it is Int || it is Long || it is String && it.length <= 256 }
        if (method == "serverRequest/resolved") {
            val resolved = params.opt("requestId")
            if (params.opt("threadId") == thread && resolved != null) {
                if (approvals.entries.removeAll { it.value.rpc == resolved }) progressed()
                if (state == State.Starting) {
                    early.removeAll { it.opt("id") == resolved && it.optString("method") in APPROVALS }
                }
            }
            return emptyList()
        }
        if (rpc != null && method !in APPROVALS) {
            stream?.block()
            write(obj("id" to rpc, "error" to obj("code" to -32601, "message" to "This client does not support this request")).toString())
            return emptyList()
        }
        if (rpc == null && (state == State.CompactStarting || state == State.CompactRunning)) {
            if (message.has("id") || params.opt("threadId") != thread || method !in COMPACTION_EVENTS) return emptyList()
            return if (state == State.CompactStarting) bufferEarly(message, line.length) else compactionEvent(method, params)
        }
        if (state == State.Starting && params.opt("threadId") == thread && method in TURN_EVENTS &&
            notificationTurnId(method, params) !in completedTurnIds && !(stopping && rpc != null)) {
            if (method == REASONING_DELTA) return bufferEarlyReasoning(params)
            if (method == "error" && params.opt("willRetry") == true) {
                identifier(params, "turnId")?.let(earlyReasoningTurns::remove)
            }
            return bufferEarly(message, line.length)
        }
        return event(method, params, rpc)
    }

    private fun bufferEarlyReasoning(params: JSONObject): List<EtaLocalCodexEvent> {
        val turn = identifier(params, "turnId") ?: return emptyList()
        val item = identifier(params, "itemId") ?: return emptyList()
        if ((params.opt("delta") as? String).isNullOrBlank() || !earlyReasoningTurns.add(turn)) return emptyList()
        val progress = obj("threadId" to thread, "turnId" to turn, "item" to obj("id" to item, "type" to "reasoning"))
        val marker = obj("method" to "item/started", "params" to progress)
        return bufferEarly(marker, marker.toString().length)
    }

    private fun bufferEarly(message: JSONObject, size: Int): List<EtaLocalCodexEvent> {
        if (early.size >= 256 || earlyBytes + size > 512 * 1024) return fail("protocol_limit")
        early.add(message)
        earlyBytes += size
        return emptyList()
    }

    private fun compactAcknowledgement(result: JSONObject?, error: JSONObject?): List<EtaLocalCodexEvent> {
        if (state != State.CompactStarting) return fail("compact_unconfirmed")
        if (error != null) {
            val code = error.opt("code")
            return fail(if (code == -32601 || code == -32601L) "compact_unsupported" else "compact_failed")
        }
        if (result == null || result.length() != 0) return fail("compact_unconfirmed")
        state = State.CompactRunning
        val saved = early.toList()
        early.clear()
        earlyBytes = 0
        var completed = false
        for (notice in saved) {
            val events = compactionEvent(notice.getString("method"), notice.getJSONObject("params"), deferSuccess = true)
            if (events.singleOrNull() == EtaLocalCodexEvent.Compacted) completed = true
            else if (events.isNotEmpty()) return events
        }
        return if (completed) end(EtaLocalCodexEvent.Compacted) else emptyList()
    }

    private fun compactionEvent(method: String, params: JSONObject, deferSuccess: Boolean = false): List<EtaLocalCodexEvent> {
        val turn = params.optJSONObject("turn")
        if (method == "turn/started") {
            val started = turn ?: return fail("compact_unconfirmed")
            val id = identifier(started, "id") ?: return fail("compact_unconfirmed")
            if (started.opt("status") != "inProgress" || turnId.isNotEmpty() && turnId != id) {
                return fail("compact_unconfirmed")
            }
            if (turnId.isEmpty()) {
                turnId = id
                if (stopping) request("turn/interrupt", obj("threadId" to thread, "turnId" to id))
            }
            return emptyList()
        }
        if (turnId.isEmpty() || (if (method == "turn/completed") turn?.opt("id") else params.opt("turnId")) != turnId) {
            return emptyList()
        }
        return when (method) {
            "item/started", "item/completed" -> {
                val item = params.optJSONObject("item") ?: return emptyList()
                if (item.opt("type") != "contextCompaction") return emptyList()
                val id = identifier(item, "id") ?: return fail("compact_unconfirmed")
                if (method == "item/started" && compactionItemId == null) compactionItemId = id
                if (id != compactionItemId) return fail("compact_unconfirmed")
                if (method == "item/completed") compactionItemDone = true
                emptyList()
            }
            "error" -> if (params.opt("willRetry") == false) fail("compact_failed") else emptyList()
            "turn/completed" -> when {
                stopping || turn?.opt("status") == "interrupted" -> end(EtaLocalCodexEvent.Interrupted)
                turn?.opt("status") == "failed" || turn?.isNull("error") == false -> fail("compact_failed")
                turn?.opt("status") != "completed" || !compactionItemDone -> fail("compact_unconfirmed")
                deferSuccess -> listOf(EtaLocalCodexEvent.Compacted)
                else -> end(EtaLocalCodexEvent.Compacted)
            }
            else -> emptyList()
        }
    }

    private fun response(
        call: String, result: JSONObject?, failure: EtaCodexError?, lateWriteId: Int?,
    ): List<EtaLocalCodexEvent> = when (call) {
        "initialize" -> {
            if (result == null) fail("initialize_failed", failure) else {
                supportsClientIds = supportsMessageIds(result.optString("userAgent"))
                write(obj("method" to "initialized").toString())
                if (state == State.Preparing) state = State.Prepared else openInitialized()
                emptyList()
            }
        }
        "config/read" -> if (failure != null) fail("options_unavailable", failure) else {
            val config = result?.optJSONObject("config")
            options = EtaConsoleSettings(config?.optionId("model"), config?.optionId("model_reasoning_effort"), config?.optionId("service_tier"))
            listModels()
            emptyList()
        }
        TURNS_LIST -> readback?.finalAnswer(result)?.let { end(it) } ?: fail("reply_unconfirmed")
        "probePermissions" -> if (failure != null) fail("permission_unavailable", failure) else probePermissions(result)
        "releasePermissionProbe" -> {
            if (result?.opt("status") !in setOf("unsubscribed", "notLoaded", "notSubscribed")) fail("permission_unavailable", failure)
            else {
                openTarget()
                emptyList()
            }
        }
        "thread/start", "thread/resume" -> {
            val info = result?.optJSONObject("thread")
            val id = info?.opt("id") as? String
            if (result == null && expectedPermissions != null) {
                fail("permission_unavailable", failure)
            } else if (id == null || !etaLocalCodexThreadIdValid(id) || (resume != null && id != resume)) {
                fail(if (resume == null) "thread_failed" else "resume_failed", failure)
            } else if (expectedPermissions?.matches(result) == false ||
                access == EtaAccessMode.ReadOnly && (info.opt("ephemeral") != true || info.optJSONArray("environments")?.length() != 0) ||
                access == EtaAccessMode.Auto && result.opt("approvalsReviewer") != "user" ||
                workshopOnly && (result.optJSONObject("sandbox")?.optString("type") != "readOnly" || result.opt("approvalPolicy") != "never")) {
                fail("permission_unavailable")
            } else if (info.optJSONObject("status")?.optString("type") == "active") {
                fail("thread_busy")
            } else {
                thread = id
                options = EtaConsoleSettings(result.optionId("model"), result.optionId("reasoningEffort"), result.optionId("serviceTier"))
                state = State.Ready
                listOf(EtaLocalCodexEvent.Ready(id, options.model))
            }
        }
        "turn/start" -> {
            val turn = result?.optJSONObject("turn")
            val id = turn?.let { identifier(it, "id") }
            if (id == null) {
                fail("turn_failed", failure ?: EtaCodexError(EtaDiagnosticsIssue.Protocol))
            } else {
                turnId = id
                stream = clientMessage?.let { client ->
                    EtaCodexStreamProof(EtaCodexReadback(thread, id, client), lateWriteId).also { it.checkStart(turn) }
                }
                state = State.Running
                progressed()
                if (stopping) request("turn/interrupt", obj("threadId" to thread, "turnId" to id))
                val saved = early.toList()
                early.clear()
                earlyReasoningTurns.clear()
                listOf(EtaLocalCodexEvent.TurnAccepted) +
                    saved.flatMap { event(it.getString("method"), it.getJSONObject("params"), it.opt("id")) }
            }
        }
        "model/list" -> if (failure != null && (optionsOnly || configured != null)) fail("options_unavailable", failure) else catalogue(result)
        else -> emptyList()
    }

    private fun openTarget() {
        val params = obj("cwd" to cwd)
        if (!compactionOnly) params.put("developerInstructions", instructions)
        expectedPermissions?.let { params.put("approvalPolicy", it.approval).put("sandbox", it.mode) }
        if (access == EtaAccessMode.Auto) params.put("approvalsReviewer", "user")
        if (access == EtaAccessMode.ReadOnly) params.put("ephemeral", true).put("environments", JSONArray())
        if (workshopOnly) params.put("approvalPolicy", "never").put("sandbox", "read-only").put("ephemeral", true)
        if (resume == null) request("thread/start", params)
        else request("thread/resume", params.put("threadId", resume).put("excludeTurns", true))
    }

    private fun probePermissions(result: JSONObject?): List<EtaLocalCodexEvent> {
        val probe = result?.optJSONObject("thread")
        val id = probe?.opt("id") as? String
        if (id == null || !etaLocalCodexThreadIdValid(id) || id == resume || probe.opt("ephemeral") != true) {
            return fail("permission_unavailable")
        }
        expectedPermissions = guestPermissions(result) ?: return fail("permission_unavailable")
        request("thread/unsubscribe", obj("threadId" to id), purpose = "releasePermissionProbe")
        return emptyList()
    }

    private fun guestPermissions(result: JSONObject): ThreadPermissions? {
        val sandbox = result.optJSONObject("sandbox") ?: return null
        val mode = when (sandbox.opt("type")) {
            "readOnly" -> "read-only"
            "workspaceWrite" -> "workspace-write"
            "dangerFullAccess" -> "danger-full-access"
            else -> return null
        }
        val approval = result.opt("approvalPolicy") ?: return null
        if (approval is JSONObject) {
            val granular = approval.optJSONObject("granular") ?: return null
            if (approval.length() != 1 || !GRANULAR_REQUIRED.all { granular.opt(it) is Boolean } ||
                !granular.keys().asSequence().all { it in GRANULAR_KEYS && granular.opt(it) is Boolean }) return null
        } else if (approval !in setOf("never", "on-request", "untrusted")) return null
        return ThreadPermissions(approval, sandbox, mode)
    }

    private class ThreadPermissions(val approval: Any, val sandbox: JSONObject, val mode: String) {
        fun matches(result: JSONObject?): Boolean = same(approval, result?.opt("approvalPolicy")) && same(sandbox, result?.opt("sandbox"))

        private fun same(expected: Any?, actual: Any?, depth: Int = 0): Boolean {
            if (depth > 12) return false
            return when (expected) {
                is JSONObject -> actual is JSONObject && actual.length() == expected.length() && expected.keys().asSequence().all {
                    actual.has(it) && same(expected.opt(it), actual.opt(it), depth + 1)
                }
                is JSONArray -> actual is JSONArray && actual.length() == expected.length() && (0 until expected.length()).all {
                    same(expected.opt(it), actual.opt(it), depth + 1)
                }
                else -> expected == actual
            }
        }
    }

    private fun notificationTurnId(method: String, params: JSONObject): String? = when (method) {
        "turn/started", "turn/completed" -> params.optJSONObject("turn")?.opt("id") as? String
        else -> params.opt("turnId") as? String
    }

    private fun event(method: String, params: JSONObject, rpc: Any?): List<EtaLocalCodexEvent> {
        val turn = params.optJSONObject("turn")
        val matches = state == State.Running && params.opt("threadId") == thread && notificationTurnId(method, params) == turnId
        if (matches) stream?.observe(method, params)
        if (rpc != null) {
            if (method !in APPROVALS || approvals.values.any { it.rpc == rpc } || rpc in seenInputIds) return emptyList()
            if (method == INPUT) {
                if (!matches || stopping || workshopOnly || access == EtaAccessMode.ReadOnly) {
                    declineInput(rpc, cancelled = true)
                    return emptyList()
                }
                return requestInput(params, rpc)
            }
            if (!matches || stopping || access == EtaAccessMode.ReadOnly) {
                decision(rpc, false)
                return emptyList()
            }
            return approval(method, params, rpc)
        }
        if (!matches) return emptyList()
        return when (method) {
            TOKEN_USAGE -> if (stopping) emptyList() else {
                val usage = params.optJSONObject("tokenUsage") ?: return emptyList()
                if (workshopOnly || access == EtaAccessMode.ReadOnly) {
                    (usage.optJSONObject("total") ?: usage.optJSONObject("last"))?.let { onWorkshopUsage?.invoke(it) }
                }
                listOfNotNull(etaCodexContextPercent(usage)?.let(EtaLocalCodexEvent::ContextUsage))
            }
            "turn/plan/updated" -> if (stopping) emptyList() else listOfNotNull(
                decodeEtaPlanSteps(params.optJSONArray("plan"), "step", "inProgress")?.let { steps ->
                    if (steps != lastPlan) progressed()
                    lastPlan = steps
                    EtaLocalCodexEvent.PlanUpdated(steps)
                },
            )
            "turn/started" -> {
                if (turnActive || stopping || turn?.opt("status") != "inProgress") return emptyList()
                turnActive = true
                progressed()
                listOf(EtaLocalCodexEvent.TurnActive)
            }
            "item/agentMessage/delta" -> {
                val item = identifier(params, "itemId") ?: return emptyList()
                val delta = params.opt("delta") as? String ?: return emptyList()
                agentText(item, delta, complete = false)
            }
            REASONING_DELTA, "item/reasoning/textDelta", "item/commandExecution/outputDelta",
            "item/fileChange/outputDelta", "item/plan/delta", "item/mcpToolCall/progress" -> {
                val field = if (method == "item/mcpToolCall/progress") "message" else "delta"
                if (identifier(params, "itemId").isNullOrBlank() || (params.opt(field) as? String).isNullOrBlank()) return emptyList()
                progressed()
                if (method == REASONING_DELTA) modelActivity() else emptyList()
            }
            "item/started", "item/completed" -> {
                val item = params.optJSONObject("item") ?: return emptyList()
                itemUpdate(item, method == "item/completed")
            }
            "error" -> {
                val failure = EtaDiagnosticsIssue.codexError(params.optJSONObject("error"))
                when (params.opt("willRetry")) {
                    true -> {
                        modelActivitySeen = false
                        listOf(EtaLocalCodexEvent.TurnRetry(failure?.issue, failure?.connection))
                    }
                    false -> fail("turn_failed", failure)
                    else -> emptyList()
                }
            }
            "turn/completed" -> complete(requireNotNull(turn))
            else -> emptyList()
        }
    }

    private fun modelActivity(): List<EtaLocalCodexEvent> {
        if (stopping || modelActivitySeen) return emptyList()
        modelActivitySeen = true
        return listOf(EtaLocalCodexEvent.ModelActivity)
    }

    private fun itemUpdate(item: JSONObject, done: Boolean): List<EtaLocalCodexEvent> {
        val id = identifier(item, "id") ?: return emptyList()
        val kind = item.optString("type")
        if (access == EtaAccessMode.ReadOnly && kind !in READ_ONLY_ITEMS) return fail("permission_unavailable")
        if (kind == "contextCompaction" && done) {
            progressed()
            return listOf(EtaLocalCodexEvent.ContextUsage(null))
        }
        if (kind == "reasoning") {
            progressed()
            return if (done) emptyList() else modelActivity()
        }
        if (kind == "agentMessage") {
            if (item.optString("phase") == "final_answer") finalItem = id
            val full = item.opt("text") as? String ?: return emptyList()
            return if (done) agentText(id, full, complete = true) else emptyList()
        }
        val classification = etaCodexToolCategory(item, cwd, commands[id])
        var paths = emptyList<String>()
        var pathsIncomplete = false
        val detail = when (kind) {
            "commandExecution" -> {
                val command = item.opt("command") as? String
                if (!done && command != null && displayable(command)) {
                    if (id !in commands && commands.size >= 256) return fail("protocol_limit")
                    commands[id] = command
                }
                classification.category.wire
            }
            "fileChange" -> {
                val metadata = fileChanges(item)
                val previous = changes[id]
                val combined = (previous?.paths.orEmpty() + metadata?.paths.orEmpty()).distinct()
                paths = combined.take(ETA_RECOVERY_FILE_LIMIT)
                pathsIncomplete = previous?.incomplete == true || metadata?.incomplete == true ||
                    combined.size > paths.size || metadata == null && (previous == null || item.has("changes"))
                if (!done && metadata != null) {
                    if (id !in changes && changes.size >= 256) return fail("protocol_limit")
                    changes[id] = metadata.copy(paths = paths, incomplete = pathsIncomplete)
                }
                metadata?.detail.orEmpty().etaTextPrefix(240)
            }
            "mcpToolCall" -> listOfNotNull(item.opt("server") as? String, item.opt("tool") as? String).joinToString(" / ").etaTextPrefix(240)
            "imageView", "viewImage" -> ""
            "webSearch" -> (item.opt("query") as? String).orEmpty().etaTextPrefix(240)
            else -> return emptyList()
        }
        val status = item.optString("status")
        val exit = (item.opt("exitCode") as? Number)?.toInt()
        val failed = status in setOf("failed", "declined", "cancelled") || exit != null && exit != 0
        progressed()
        val activity = EtaLocalCodexEvent.Activity(kind, detail, done, failed, toolId = id, paths = paths,
            classification = classification, pathsIncomplete = pathsIncomplete)
        if (!done) return listOf(activity)
        val startedCommand = commands.remove(id)
        changes.remove(id)
        if (!workshopOnly && !stopping && pendingSteer == null && approvals.isEmpty() && commands.isEmpty() &&
            changes.isEmpty() && kind == "commandExecution" && status !in setOf("declined", "cancelled") &&
            exit != null && exit != 0) {
            val command = item.opt("command") as? String ?: startedCommand
            val request = command?.takeIf(String::isNotBlank)?.let {
                etaToolFingerprint(obj("command" to it, "cwd" to (item.opt("cwd") as? String ?: cwd), "exit" to exit))
            }
            if (commandLoop.stopAfterCompletion(id, request, item.opt("aggregatedOutput") as? String)) {
                return listOf(activity) + limit(ETA_TOOL_LOOP)
            }
        } else {
            commandLoop.reset()
        }
        return listOf(activity)
    }

    private fun agentText(id: String, text: String, complete: Boolean): List<EtaLocalCodexEvent> {
        if (text.isEmpty()) return emptyList()
        val previous = texts[id]
        if (previous == null && texts.size >= 128) return limit()
        val prior = previous?.length ?: 0
        val separators = if (previous == null) texts.size else texts.size - 1
        val outside = textSize - if (complete) prior else 0
        val remaining = (ETA_CONSOLE_ANSWER_LIMIT - outside - separators * 2).coerceAtLeast(0)
        val overflow = text.length > remaining
        val accepted = if (overflow) text.etaTextPrefix(remaining) else text
        if (accepted.isEmpty()) return limit()
        val buffer = previous ?: StringBuilder().also { texts[id] = it }
        val visible = if (complete) {
            val suffix = if (accepted.startsWith(buffer)) accepted.substring(prior) else {
                rewrittenItems.add(id)
                ""
            }
            buffer.setLength(0)
            textSize -= prior
            suffix
        } else accepted
        buffer.append(accepted)
        textSize += accepted.length
        return buildList {
            if (visible.isNotEmpty()) {
                if (visible.isNotBlank()) progressed()
                val prefix = if (lastItem != null && lastItem != id) "\n\n" else ""
                lastItem = id
                add(EtaLocalCodexEvent.Text(prefix + visible))
            }
            if (overflow) addAll(limit())
        }
    }

    private fun complete(turn: JSONObject): List<EtaLocalCodexEvent> {
        return when (turn.optString("status")) {
            "interrupted" -> end(EtaLocalCodexEvent.Interrupted)
            "completed" -> {
                val events = mutableListOf<EtaLocalCodexEvent>()
                val items = turn.optJSONArray("items")
                if (items != null) for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    if (item.optString("type") != "agentMessage") continue
                    events += itemUpdate(item, true)
                    if (state != State.Running) {
                        state = State.Ended
                        return events
                    }
                }
                val result = finalItem?.let(texts::get)?.toString() ?: bufferedText()
                events + end(EtaLocalCodexEvent.Done(result, continuation(finalItem)))
            }
            else -> fail("turn_failed", EtaDiagnosticsIssue.codexError(turn.optJSONObject("error")))
        }
    }

    private fun declineInput(rpc: Any, cancelled: Boolean) {
        val error = if (cancelled) obj("code" to -32800, "message" to "Request cancelled")
            else obj("code" to -32602, "message" to "Unsupported input request")
        write(obj("id" to rpc, "error" to error).toString())
    }

    private fun requestInput(params: JSONObject, rpc: Any): List<EtaLocalCodexEvent> {
        if (seenInputIds.size >= 256) return fail("protocol_limit")
        seenInputIds.add(rpc)
        val input = EtaCodexInput.decode(params)
        if (input == null || identifier(params, "itemId") == null || approvals.size >= ETA_CODEX_PENDING_APPROVAL_LIMIT) {
            declineInput(rpc, cancelled = false)
            return emptyList()
        }
        val key = "question-${++nextApproval}"
        approvals[key] = Pending(rpc, input)
        progressed()
        return listOf(EtaLocalCodexEvent.Approval(key, "requestUserInput", "", input.questionnaire, input))
    }

    private fun approval(method: String, params: JSONObject, rpc: Any): List<EtaLocalCodexEvent> {
        val id = identifier(params, "itemId")
        val cmd = method == COMMAND_APPROVAL
        val reason = params.opt("reason") as? String
        val body = if (id == null) null else if (cmd) commandApproval(params, id) else {
            if (params.isNull("grantRoot")) changes[id]?.detail else null
        }
        if (body == null || approvals.size >= ETA_CODEX_PENDING_APPROVAL_LIMIT || (reason != null && !displayable(reason))) {
            decision(rpc, false)
            return emptyList()
        }
        val display = if (reason.isNullOrBlank()) body else "$body\n\n$reason"
        if (!displayable(display)) {
            decision(rpc, false)
            return emptyList()
        }
        if (access == EtaAccessMode.Auto && cmd && params.isNull("approvalId") && params.isNull("reason") &&
            params.isNull("proposedNetworkPolicyAmendments") && params.isNull("proposedExecpolicyAmendment") &&
            etaBasicReadCommand(params.opt("command") as? String) && (commands[id] == null || commands[id] == params.opt("command"))) {
            progressed()
            decision(rpc, true)
            return emptyList()
        }
        val key = "approval-${++nextApproval}"
        approvals[key] = Pending(rpc)
        progressed()
        return listOf(EtaLocalCodexEvent.Approval(key, if (cmd) "commandExecution" else "fileChange", display))
    }

    private fun commandApproval(params: JSONObject, id: String): String? {
        if (params.optString("kind", "command") != "command" || !params.isNull("networkApprovalContext") ||
            !params.isNull("additionalPermissions")) return null
        val offered = params.optJSONArray("availableDecisions")
        if (offered != null && (0 until offered.length()).none { offered.opt(it) == "accept" }) return null
        val command = (params.opt("command") as? String ?: commands[id])?.takeIf { it.isNotBlank() && displayable(it) } ?: return null
        val directory = params.opt("cwd") as? String ?: return command
        if (!displayable(directory) || directory.any(Char::isISOControl)) return null
        return "$directory\n$command"
    }

    private fun fileChanges(item: JSONObject): FileChange? {
        val entries = item.optJSONArray("changes") ?: return null
        if (entries.length() !in 1..64) return null
        val result = mutableListOf<String>()
        val paths = linkedSetOf<String>()
        var incomplete = false
        for (i in 0 until entries.length()) {
            val change = entries.optJSONObject(i) ?: return null
            val path = change.opt("path") as? String ?: return null
            val kind = change.optJSONObject("kind") ?: return null
            val type = kind.optString("type")
            if (type !in setOf("add", "delete", "update")) return null
            val to = (kind.opt("move_path") ?: kind.opt("movePath")) as? String
            if (path.isBlank() || !displayable(path) || path.any(Char::isISOControl) ||
                to != null && (to.isBlank() || !displayable(to) || to.any(Char::isISOControl))) return null
            result.add("$type $path" + if (to == null) "" else " → $to")
            for (file in listOfNotNull(path, to)) {
                if (etaRecoveryPathCandidate(file) == null) incomplete = true else paths.add(file)
            }
        }
        val detail = result.joinToString("\n").takeIf(::displayable) ?: return null
        return FileChange(detail, paths.take(ETA_RECOVERY_FILE_LIMIT), incomplete || paths.size > ETA_RECOVERY_FILE_LIMIT)
    }

    private fun catalogue(result: JSONObject?): List<EtaLocalCodexEvent> {
        val entries = result?.optJSONArray("data")
        if (entries == null || entries.length() > 200) {
            models.clear()
            offers.clear()
            if (optionsOnly || configured != null) return fail("options_unavailable")
            return listOf(EtaLocalCodexEvent.Models(emptyList()))
        }
        for (i in 0 until entries.length()) {
            val row = entries.optJSONObject(i) ?: continue
            val model = (row.opt("model") as? String)?.takeIf(MODEL::matches) ?: continue
            if (row.opt("hidden") == true || models.size >= 800) continue
            val options = row.optJSONArray("supportedReasoningEfforts")
            val efforts = (0 until minOf(options?.length() ?: 0, 32)).mapNotNull { pos ->
                EtaReasoningEffort.fromWire(options?.optJSONObject(pos)?.opt("reasoningEffort") as? String)
            }.distinct()
            val name = (row.opt("displayName") as? String)?.takeIf { it.length in 1..180 && displayable(it) } ?: model
            models[model] = EtaCodexModel(model, name, reasoning = efforts.takeIf { it.isNotEmpty() }?.let { EtaReasoningOptions(model, it) })
            if (row.optBoolean("isDefault")) defaultModel = model
            val reasoning = (0 until minOf(options?.length() ?: 0, 32)).mapNotNull { pos ->
                val value = options?.optJSONObject(pos) ?: return@mapNotNull null
                val id = value.optionId("reasoningEffort") ?: return@mapNotNull null
                EtaConsoleChoice(id, id, value.optionLabel("description", 256))
            }.distinctBy(EtaConsoleChoice::id)
            val tiers = row.optJSONArray("serviceTiers")
            val speed = (0 until minOf(tiers?.length() ?: 0, 20)).mapNotNull { pos ->
                val tier = tiers?.optJSONObject(pos) ?: return@mapNotNull null
                val id = tier.optionId("id") ?: return@mapNotNull null
                EtaConsoleChoice(id, tier.optionLabel("name") ?: id, tier.optionLabel("description", 256))
            }.distinctBy(EtaConsoleChoice::id).ifEmpty {
                val legacy = row.optJSONArray("additionalSpeedTiers")
                if ((0 until minOf(legacy?.length() ?: 0, 20)).any { legacy?.optString(it) == "fast" }) {
                    listOf(EtaConsoleChoice("priority", "Fast"))
                } else emptyList()
            }
            val speeds = if (speed.isNotEmpty() && speed.none { it.id == "default" }) {
                listOf(EtaConsoleChoice("default", "default")) + speed
            } else speed
            val imageInput = row.optJSONArray("inputModalities")?.let { values ->
                val modalities = (0 until minOf(values.length(), 12)).mapNotNull { values.opt(it) as? String }
                ("image" in modalities).takeIf { "text" in modalities || "image" in modalities }
            }
            offers[model] = EtaConsoleModelOptions(model, name, reasoning, speeds,
                row.optionId("defaultReasoningEffort"), row.optionId("defaultServiceTier"), imageInput)
        }
        val cursor = result.opt("nextCursor") as? String
        if (cursor != null && cursor.length in 1..1024 && cursors.size < 7 && cursors.add(cursor)) {
            request("model/list", obj("limit" to 100, "cursor" to cursor))
            return emptyList()
        }
        if (!optionsOnly && configured == null) return listOf(EtaLocalCodexEvent.Models(models.values.toList()))
        val active = options.model ?: defaultModel
        val offer = offers[active]
        val current = EtaConsoleSettings(active, options.reasoning ?: offer?.defaultReasoning, options.speed ?: offer?.defaultSpeed
            ?: "default".takeIf { offer?.speed?.any { mode -> mode.id == "default" } == true })
        val catalogue = EtaConsoleCatalogue(offers.values.toList(), current, defaultModel = defaultModel)
        if (optionsOnly) return listOf(EtaLocalCodexEvent.Options(catalogue))
        val next = checkNotNull(configured)
        configured = null
        if (!catalogue.contains(next.settings)) return fail("options_unavailable")
        val selected = catalogue.model(next.settings.model)
        val switchingModel = next.settings.model != null && next.settings.model != active
        sendConfiguredTurn(next.prompt, next.attachments, next.settings, selected, switchingModel, next.launcherContext)
        return if (workshopOnly) emptyList() else listOf(EtaLocalCodexEvent.Options(catalogue))
    }

    private fun decision(id: Any, allow: Boolean) =
        write(obj("id" to id, "result" to obj("decision" to if (allow) "accept" else "decline")).toString())

    private fun request(method: String, params: JSONObject, purpose: String = method): Int {
        val id = ++nextRequest
        pending[id] = purpose
        val line = obj("id" to id, "method" to method, "params" to params).toString()
        if (method == "turn/start" && writeTurn != null) writeTurn.invoke(id, line) else write(line)
        return id
    }

    private fun fail(reason: String, failure: EtaCodexError? = null) =
        end(EtaLocalCodexEvent.Failed(reason, failure?.issue, failure?.connection))

    private fun bufferedText(): String = texts.values.joinToString("\n\n")

    private fun continuation(finalId: String? = null): String? {
        if (textBeforeClarification.isEmpty()) return null
        fun remaining(id: String): String = texts[id]?.toString().orEmpty().removePrefix(textBeforeClarification[id].orEmpty())
        return finalId?.let(::remaining)?.takeIf(String::isNotBlank)
            ?: texts.keys.map(::remaining).filter(String::isNotBlank).joinToString("\n\n")
    }

    private fun limit(reason: String = ETA_CONSOLE_OUTPUT_LIMIT): List<EtaLocalCodexEvent> {
        state = State.Limited
        return withSteerResult(EtaLocalCodexEvent.Limited(reason, bufferedText(), continuation()))
    }

    private fun rememberTurn() {
        if (completedTurnIds.size >= 64) completedTurnIds.remove(completedTurnIds.first())
        completedTurnIds.add(turnId)
    }

    private fun end(event: EtaLocalCodexEvent): List<EtaLocalCodexEvent> {
        if (state == State.Ended) return emptyList()
        reusable = event is EtaLocalCodexEvent.Done && readback == null && !stopping && !workshopOnly &&
            (!inheritedApprovalOnResume || fullAccess)
        if (reusable) {
            rememberTurn()
            options = EtaConsoleSettings(
                submittedSettings.model ?: options.model,
                submittedSettings.reasoning ?: options.reasoning,
                submittedSettings.speed ?: options.speed,
            )
        }
        state = State.Ended
        pending.clear()
        early.clear()
        earlyReasoningTurns.clear()
        approvals.clear()
        lastPlan = emptyList()
        commands.clear()
        changes.clear()
        texts.clear()
        rewrittenItems.clear()
        textBeforeClarification = emptyMap()
        return withSteerResult(event)
    }

    private fun withSteerResult(event: EtaLocalCodexEvent): List<EtaLocalCodexEvent> {
        val receipt = pendingSteer
        pendingSteer = null
        return if (receipt == null) listOf(event) else listOf(EtaLocalCodexEvent.SteerResult(receipt, null), event)
    }

    private fun obj(vararg fields: Pair<String, Any>): JSONObject = JSONObject(fields.toMap())
    private fun identifier(obj: JSONObject, key: String) = (obj.opt(key) as? String)?.takeIf { it.length in 1..256 && !it.any(Char::isISOControl) }
    private fun displayable(text: String): Boolean = text.length <= 8192 &&
        text.none { it.isISOControl() && it !in "\n\t" || Character.getType(it) == Character.FORMAT.toInt() }

    private companion object {
        val CLIENT_VERSION = Regex("""^[^/\s]+/(\d{1,8})\.(\d{1,8})\.(\d{1,8})(-[^\s]+|\+[^\s]+)?(?:\s|$)""")
        fun supportsMessageIds(userAgent: String): Boolean {
            val (major, minor, patch, suffix) = CLIENT_VERSION.find(userAgent.take(256))?.destructured ?: return false
            return major.toInt() > 0 || minor.toInt() > 136 ||
                minor.toInt() == 136 && (patch.toInt() > 0 || !suffix.startsWith('-'))
        }

        val READ_ONLY_ITEMS = setOf("userMessage", "agentMessage", "contextCompaction", "reasoning", "plan")
        val GRANULAR_REQUIRED = setOf("sandbox_approval", "rules", "mcp_elicitations")
        val GRANULAR_KEYS = GRANULAR_REQUIRED + setOf("skill_approval", "request_permissions")
        const val COMMAND_APPROVAL = "item/commandExecution/requestApproval"
        const val REASONING_DELTA = "item/reasoning/summaryTextDelta"
        const val TURNS_LIST = "thread/turns/list"
        const val TOKEN_USAGE = "thread/tokenUsage/updated"
        const val COMPACT_START = "thread/compact/start"
        val COMPACTION_EVENTS = setOf("turn/started", "item/started", "item/completed", "turn/completed", "error")
        const val INPUT = "item/tool/requestUserInput"
        val APPROVALS = setOf(COMMAND_APPROVAL, "item/fileChange/requestApproval", INPUT)
        val TURN_EVENTS = APPROVALS + setOf(TOKEN_USAGE, "turn/started", "turn/plan/updated", "item/agentMessage/delta",
            REASONING_DELTA, "item/started", "item/completed", "turn/completed", "error")
        val MODEL = Regex("[a-zA-Z0-9._:/-]{1,200}")
    }
}
