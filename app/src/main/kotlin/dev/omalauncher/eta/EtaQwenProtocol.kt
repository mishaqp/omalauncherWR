package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal enum class EtaQwenSessionOpen(val method: String) {
    New("session/new"), Load("session/load"), Resume("session/resume"), Reused("session/reuse"),
}

internal class EtaQwenProtocol(
    private val writePrompt: ((Int, String) -> Unit)? = null,
    private val write: (String) -> Unit,
) : EtaConsoleProtocol {
    constructor(write: (String) -> Unit) : this(null, write)

    private enum class Phase { Idle, Preparing, Prepared, Opening, Ready, Running, Limited, Ended }
    private enum class Request { Initialize, Open, Resume, Mode, Model, Reasoning, Speed, Prompt }
    private enum class ToolStatus {
        Pending, Running, Completed, Failed;

        val finished get() = this == Completed || this == Failed
    }

    private data class Permission(val rpc: Any, val allow: String?, val reject: String?, val question: EtaQuestionnaire?)
    private data class ConfiguredTurn(val prompt: String, val attachments: List<EtaAttachment>, val settings: EtaConsoleSettings)
    private data class Setting(val id: String, val current: String?, val choices: List<EtaConsoleChoice>, val boolean: Boolean = false)
    private data class ToolNote(
        val kind: String?, val title: String?, val status: ToolStatus, val paths: List<String>, val commandFingerprint: String?,
        val outputHash: Int?, val classification: EtaToolClassification,
    ) {
        fun activity(id: String) = EtaLocalCodexEvent.Activity(kind ?: "mcpToolCall", title ?: id,
            status.finished, failed = status == ToolStatus.Failed, toolId = id, paths = paths, classification = classification)
    }

    private var phase = Phase.Idle
    private var access = EtaAccessMode.Default
    private var openCode = false
    private var nextId = 0
    private val pending = mutableMapOf<Int, Request>()
    private val permissions = mutableMapOf<String, Permission>()
    private val tools = linkedMapOf<String, ToolNote>()
    private val commandLoop = EtaCommandLoopGuard()
    private val received = StringBuilder()
    private var answeredAt: Int? = null
    private var resume: String? = null
    private var session: String? = null
    private var openedBy: EtaQwenSessionOpen? = null
    private var cwd = ""
    private var instructions = ""
    private var full = false
    private var resetFull = false
    private var images = false
    private var canLoadSession = false
    private var canResumeSession = false
    private var reusable = false
    private var settingsChanged = false
    private var lastPlan = emptyList<EtaPlanStep>()
    @Volatile override var promptSent = false
        private set
    @Volatile override var progressSequence = 0L
        private set
    private var optionsOnly = false
    private var previewModel: String? = null
    private var configured: ConfiguredTurn? = null
    private var pendingValue: String? = null
    private var modelSetting: Setting? = null
    private var reasoningSetting: Setting? = null
    private var speedSetting: Setting? = null
    private var modelChoices = emptyList<EtaConsoleChoice>()
    private var currentModel: String? = null
    var onWorkshopUsage: ((JSONObject) -> Unit)? = null

    fun configureOpenCode() {
        check(phase == Phase.Idle)
        openCode = true
    }

    fun configureAccess(mode: EtaAccessMode) {
        check(phase == Phase.Idle)
        access = mode
    }

    @Synchronized
    fun prepare() {
        check(phase == Phase.Idle)
        phase = Phase.Preparing
        initialize()
    }

    @get:Synchronized
    override val prepared get() = phase == Phase.Prepared

    @Synchronized
    fun canReuse(threadId: String, cwd: String, fullAccess: Boolean): Boolean =
        reusable && phase == Phase.Ended && threadId == session && this.cwd == cwd && full == fullAccess

    @Synchronized
    fun reuse(instructions: String): EtaLocalCodexEvent.Ready {
        check(reusable && phase == Phase.Ended)
        reusable = false
        promptSent = false
        this.instructions = instructions
        openedBy = EtaQwenSessionOpen.Reused
        tools.clear()
        commandLoop.reset()
        received.setLength(0)
        answeredAt = null
        return readyEvent()
    }

    @Synchronized
    override fun open(resume: String?, cwd: String, instructions: String, inheritApprovalOnResume: Boolean, fullAccess: Boolean) {
        val state = phase
        check(state == Phase.Idle || state == Phase.Preparing || state == Phase.Prepared)
        if (access != EtaAccessMode.Default && fullAccess != access.full ||
            access == EtaAccessMode.ReadOnly && (resume != null || openCode)) throw EtaLocalCodexFailure("permission_unavailable")
        this.resume = resume
        this.cwd = cwd
        this.instructions = instructions
        full = fullAccess
        resetFull = inheritApprovalOnResume && resume != null
        phase = Phase.Opening
        if (state == Phase.Idle) initialize()
        if (state == Phase.Prepared && !openInitialized()) {
            phase = Phase.Ended
            throw EtaLocalCodexFailure("resume_failed")
        }
    }

    private fun openInitialized(): Boolean {
        openSession(when {
            resume == null -> EtaQwenSessionOpen.New
            canResumeSession -> EtaQwenSessionOpen.Resume
            canLoadSession -> EtaQwenSessionOpen.Load
            else -> return false
        })
        return true
    }

    private fun initialize() {
        request(Request.Initialize, "initialize", obj(
            "protocolVersion" to 1,
            "clientCapabilities" to obj("fs" to obj("readTextFile" to false, "writeTextFile" to false), "terminal" to false),
            "clientInfo" to obj("name" to "omalauncher", "version" to "1"),
        ))
    }

    @Synchronized
    override fun openOptions(cwd: String, model: String?) {
        check(phase == Phase.Idle)
        optionsOnly = true
        previewModel = model
        open(null, cwd, "")
    }

    override fun turn(prompt: String, attachments: List<EtaAttachment>, model: String?, effort: EtaReasoningEffort?) {
        configuredTurn(prompt, attachments, EtaConsoleSettings(model, effort?.wire))
    }

    @Synchronized
    override fun configuredTurn(prompt: String, attachments: List<EtaAttachment>, settings: EtaConsoleSettings) {
        check(phase == Phase.Ready && configured == null)
        if (!images && attachments.any { it is EtaAttachment.Image }) throw EtaLocalCodexFailure("images_not_supported")
        if (settings.isEmpty) return sendPrompt(prompt, attachments)
        configured = ConfiguredTurn(prompt, attachments, settings)
        configureRequest()?.let { throw EtaLocalCodexFailure(it) }
    }

    private fun sendPrompt(prompt: String, attachments: List<EtaAttachment>) {
        check(phase == Phase.Ready)
        val content = etaAttachmentMessage(
            if (instructions.isBlank()) prompt else "$instructions\n\nUser request:\n$prompt",
            attachments,
            EtaProviderId.OPENAI,
        ).get("content")
        val blocks = JSONArray()
        if (content is JSONArray) for (i in 0 until content.length()) {
            val part = content.getJSONObject(i)
            if (part.optString("type") == "image_url") {
                blocks.put(obj("type" to "image", "mimeType" to "image/jpeg",
                    "data" to part.getJSONObject("image_url").getString("url").substringAfter(',')))
            } else blocks.put(part)
        } else blocks.put(obj("type" to "text", "text" to content))
        request(Request.Prompt, "session/prompt", obj("sessionId" to checkNotNull(session), "prompt" to blocks))
        phase = Phase.Running
        promptSent = true
    }

    @Synchronized
    override fun read(line: String): List<EtaLocalCodexEvent> {
        if (phase == Phase.Ended || phase == Phase.Limited || line.firstOrNull { !it.isWhitespace() } != '{') return emptyList()
        val message = runCatching { JSONObject(line) }.getOrNull() ?: return emptyList()
        if (message.optString("jsonrpc") != "2.0") return emptyList()
        val id = message.opt("id")
        val method = message.opt("method") as? String
        if (method != null) {
            val args = message.optJSONObject("params") ?: JSONObject()
            return when {
                method == "session/update" && id == null && phase == Phase.Running && args.opt("sessionId") == session -> {
                    update(args.optJSONObject("update") ?: return emptyList())
                }
                method == "session/request_permission" && (id is Number || id is String) ->
                    permission(id, args).also { if (it.isNotEmpty()) progressSequence++ }
                id is Number || id is String -> {
                    write(obj("jsonrpc" to "2.0", "id" to id, "error" to obj("code" to ACP_METHOD_NOT_FOUND, "message" to "Method not supported")).toString())
                    emptyList()
                }
                else -> emptyList()
            }
        }
        val call = pending.remove(id as? Int ?: return emptyList()) ?: return emptyList()
        if (message.has("error")) {
            val error = message.optJSONObject("error")
            val code = error?.opt("code")
            if ((code == ACP_AUTH_REQUIRED || code == ACP_AUTH_REQUIRED.toLong()) &&
                error.optJSONObject("data")?.optJSONArray("authMethods") != null) {
                return fail("authentication_required")
            }
            if (call == Request.Resume && canLoadSession &&
                (code == ACP_METHOD_NOT_FOUND || code == ACP_METHOD_NOT_FOUND.toLong())) {
                openSession(EtaQwenSessionOpen.Load)
                return emptyList()
            }
            return fail(when (call) {
                Request.Resume -> "resume_failed"
                Request.Open -> if (resume == null) "launch_failed" else "resume_failed"
                Request.Mode -> "permission_unavailable"
                Request.Model, Request.Reasoning, Request.Speed -> "options_unavailable"
                else -> "protocol_error"
            })
        }
        if (call == Request.Mode && message.has("result") && message.isNull("result")) return ready()
        val result = message.optJSONObject("result") ?: return fail("protocol_error")
        return when (call) {
            Request.Initialize -> {
                if (result.optInt("protocolVersion") != 1) return fail("protocol_error")
                val caps = result.optJSONObject("agentCapabilities")
                canLoadSession = caps?.optBoolean("loadSession") == true
                canResumeSession = caps?.optJSONObject("sessionCapabilities")?.optJSONObject("resume") != null
                images = caps?.optJSONObject("promptCapabilities")?.optBoolean("image") == true
                if (phase == Phase.Preparing) phase = Phase.Prepared
                else if (!openInitialized()) return fail("resume_failed")
                emptyList()
            }
            Request.Open, Request.Resume -> {
                val saved = resume
                if (saved != null && result.has("sessionId") && result.opt("sessionId") != saved) {
                    return fail("resume_failed")
                }
                val opened = saved ?: result.optString("sessionId")
                val agent = if (openCode) EtaConsoleAgent.OpenCode else EtaConsoleAgent.Qwen
                if (!agent.validThreadId(opened)) return fail("protocol_error")
                session = opened
                readOptions(result)
                if (optionsOnly) {
                    val wanted = previewModel
                    if (wanted != null && wanted != currentModel) {
                        if (!setOption(Request.Model, modelSetting, wanted)) return fail("options_unavailable")
                        return emptyList()
                    }
                    return options()
                }
                if (openCode) return ready()
                val modes = result.optJSONObject("modes")
                val current = modes?.optString("currentModeId")
                val desired = when {
                    full -> "yolo"
                    access == EtaAccessMode.Auto || access == EtaAccessMode.ReadOnly -> "default"
                    current == "yolo" || resetFull -> "default"
                    else -> null
                }
                if (desired != null && current != desired) {
                    if (modes?.optJSONArray("availableModes").objects().none { it.optString("id") == desired }) {
                        return fail("permission_unavailable")
                    }
                    request(Request.Mode, "session/set_mode", obj("sessionId" to opened, "modeId" to desired))
                    emptyList()
                } else ready()
            }
            Request.Mode -> ready()
            Request.Model, Request.Reasoning, Request.Speed -> {
                val wanted = pendingValue
                pendingValue = null
                val previousEffort = reasoningSetting?.current
                if (call == Request.Reasoning && result.optJSONArray("configOptions") == null) return fail("options_unavailable")
                readOptions(result)
                val applied = when (call) {
                    Request.Model -> currentModel
                    Request.Reasoning -> reasoningSetting?.current
                    Request.Speed -> speedSetting?.current
                }
                val resetReasoning = call == Request.Reasoning && wanted == "default"
                if (applied == null || (!resetReasoning && applied != wanted)) {
                    return fail("options_unavailable")
                }
                if (call == Request.Reasoning && !resetReasoning && reasoningSetting?.choices?.none { it.id == wanted } != false) {
                    return fail("options_unavailable")
                }
                if (call == Request.Speed && configured?.settings?.reasoning != null && previousEffort != reasoningSetting?.current) {
                    return fail("options_unavailable")
                }
                if (optionsOnly) options()
                else configureRequest(after = call)?.let(::fail) ?: emptyList()
            }
            Request.Prompt -> {
                phase = Phase.Ended
                lastPlan = emptyList()
                result.optJSONObject("usage")?.let { onWorkshopUsage?.invoke(it) }
                when (val reason = result.optString("stopReason")) {
                    "cancelled" -> listOf(EtaLocalCodexEvent.Interrupted)
                    "end_turn" -> {
                        if (result.optJSONObject("_meta")?.opt("qwen.promptBlocked") == true) {
                            return listOf(EtaLocalCodexEvent.Failed("turn_failed", EtaDiagnosticsIssue.TurnRejected))
                        }
                        reusable = received.isNotBlank() && !settingsChanged && pending.isEmpty() && permissions.isEmpty() &&
                            tools.values.all { it.status.finished }
                        listOf(EtaLocalCodexEvent.Done(received.toString(), continuation()))
                    }
                    "max_tokens", "max_turn_requests" -> listOf(EtaLocalCodexEvent.Limited(reason, received.toString(), continuation()))
                    else -> listOf(EtaLocalCodexEvent.Failed("turn_failed"))
                }
            }
        }
    }

    private fun configureRequest(after: Request? = null): String? {
        val next = checkNotNull(configured)
        val model = next.settings.model
        val effort = next.settings.reasoning
        val speed = next.settings.speed
        if (model != null && model != currentModel) {
            if (after != null) return "options_unavailable"
            return if (setOption(Request.Model, modelSetting, model)) null else "options_unavailable"
        }
        if (effort != null && (after == null || after == Request.Model)) {
            val setting = reasoningSetting ?: return "options_unavailable"
            if (effort != setting.current) {
                return if (setOption(Request.Reasoning, setting, effort)) null else "options_unavailable"
            }
            if (setting.choices.none { it.id == effort }) return "options_unavailable"
        }
        if (speed != null && speed != speedSetting?.current) {
            return if (setOption(Request.Speed, speedSetting, speed)) null else "options_unavailable"
        }
        configured = null
        sendPrompt(next.prompt, next.attachments)
        return null
    }

    private fun setOption(request: Request, setting: Setting?, value: String): Boolean {
        if (setting == null || setting.choices.none { it.id == value }) return false
        pendingValue = value
        request(request, "session/set_config_option", obj("sessionId" to checkNotNull(session),
            "configId" to setting.id, "value" to if (setting.boolean) (value == "true") else value))
        return true
    }

    private fun readOptions(response: JSONObject) {
        val state = response.optJSONArray("configOptions")
        if (state != null) {
            val config = state.objects()
            modelSetting = config.firstOrNull { it.optString("category") == "model" || it.optString("id") == "model" }?.toSetting()
            reasoningSetting = config.firstOrNull { it.optString("category") == "thought_level" ||
                it.optString("id") == "reasoning_effort" || openCode && it.optString("id") == "effort" }?.toSetting()
            speedSetting = config.firstOrNull { it.optString("category") in setOf("speed", "service_tier") ||
                it.optString("id") in setOf("speed", "service_tier", "fast_mode") }?.let {
                it.toSetting(allowBoolean = it.optionId("id") == "fast_mode")
            }
        }
        val legacy = response.optJSONObject("models")
        currentModel = modelSetting?.current ?: legacy?.optionId("currentModelId") ?: currentModel
        modelChoices = modelSetting?.choices?.takeIf(List<EtaConsoleChoice>::isNotEmpty)
            ?: legacy?.optJSONArray("availableModels")?.objects(ACP_CHOICE_LIMIT)?.mapNotNull { item ->
                val id = item.optionId("modelId") ?: return@mapNotNull null
                EtaConsoleChoice(id, item.optionLabel("name") ?: id, item.optionLabel("description", 256))
            }?.distinctBy(EtaConsoleChoice::id) ?: modelChoices
    }

    private fun JSONObject.toSetting(allowBoolean: Boolean = false): Setting? {
        val id = optionId("id") ?: return null
        val type = optString("type")
        if (allowBoolean && type == "boolean") {
            val current = opt("currentValue") as? Boolean
            return Setting(id, current?.toString(), listOf(EtaConsoleChoice("false", "default"), EtaConsoleChoice("true", "Fast")), boolean = true)
        }
        if (type != "select") return null
        val values = optJSONArray("options").objects(ACP_CHOICE_LIMIT).asSequence().flatMap { item ->
            if (item.has("value")) listOf(item) else item.optJSONArray("options").objects(ACP_CHOICE_LIMIT)
        }.mapNotNull { choice ->
            val value = choice.optionId("value") ?: return@mapNotNull null
            EtaConsoleChoice(value, choice.optionLabel("name") ?: value, choice.optionLabel("description", 256))
        }.distinctBy(EtaConsoleChoice::id).take(ACP_CHOICE_LIMIT).toList()
        return Setting(id, optionId("currentValue"), values)
    }

    private fun options(): List<EtaLocalCodexEvent> {
        val current = currentModel
        val models = modelChoices.ifEmpty { listOfNotNull(current?.let { EtaConsoleChoice(it, it) }) }.map { choice ->
            if (choice.id == current) EtaConsoleModelOptions(choice.id, choice.name,
                reasoningSetting?.choices.orEmpty(), speedSetting?.choices.orEmpty(), reasoningSetting?.current, speedSetting?.current)
            else EtaConsoleModelOptions(choice.id, choice.name)
        }
        phase = Phase.Ended
        return listOf(EtaLocalCodexEvent.Options(EtaConsoleCatalogue(models,
            EtaConsoleSettings(current, reasoningSetting?.current, speedSetting?.current),
            allowModelSelection = modelSetting?.choices?.isNotEmpty() == true, imageInput = images,
            sessionReasoning = reasoningSetting?.choices)))
    }

    private fun ready() = listOf(readyEvent())

    private fun readyEvent(): EtaLocalCodexEvent.Ready {
        phase = Phase.Ready
        return EtaLocalCodexEvent.Ready(checkNotNull(session), currentModel, if (openCode) null else checkNotNull(openedBy))
    }

    private fun update(update: JSONObject): List<EtaLocalCodexEvent> = when (val type = update.optString("sessionUpdate")) {
        "plan" -> listOfNotNull(
            decodeEtaPlanSteps(update.optJSONArray("entries"), "content", "in_progress")?.let { steps ->
                if (steps != lastPlan) progressSequence++
                lastPlan = steps
                EtaLocalCodexEvent.PlanUpdated(steps)
            },
        )
        "current_mode_update", "config_option_update" -> {
            settingsChanged = true
            if (!openCode && type == "current_mode_update" && (access == EtaAccessMode.Auto || access == EtaAccessMode.ReadOnly) &&
                update.opt("currentModeId") != "default") fail("permission_unavailable") else emptyList()
        }
        "agent_thought_chunk" -> {
            val part = update.optJSONObject("content")
            if (part?.opt("type") == "text" && !(part.opt("text") as? String).isNullOrBlank()) progressSequence++
            emptyList()
        }
        "agent_message_chunk" -> {
            val content = update.optJSONObject("content")?.takeIf { it.optString("type") == "text" }
            agentText((content?.opt("text") as? String).orEmpty())
        }
        "tool_call", "tool_call_update" -> if (access == EtaAccessMode.ReadOnly) fail("permission_unavailable")
            else toolUpdate(update, initial = type == "tool_call")
        else -> emptyList()
    }

    private fun continuation(): String? = answeredAt?.let { received.substring(it) }

    private fun agentText(delta: String): List<EtaLocalCodexEvent> {
        if (delta.isEmpty()) return emptyList()
        if (delta.isNotBlank()) progressSequence++
        val remaining = ETA_CONSOLE_ANSWER_LIMIT - received.length
        if (delta.length <= remaining) {
            received.append(delta)
            return listOf(EtaLocalCodexEvent.Text(delta))
        }
        val prefix = delta.etaTextPrefix(remaining)
        received.append(prefix)
        phase = Phase.Limited
        return listOfNotNull(prefix.takeIf(String::isNotEmpty)?.let { EtaLocalCodexEvent.Text(it) },
            EtaLocalCodexEvent.Limited(ETA_CONSOLE_OUTPUT_LIMIT, received.toString(), continuation()))
    }

    private fun toolUpdate(update: JSONObject, initial: Boolean): List<EtaLocalCodexEvent> {
        val id = (update.opt("toolCallId") as? String)?.takeIf {
            it.length in 1..256 && it.isNotBlank() && it.none(Char::isISOControl)
        } ?: return emptyList()
        val old = tools[id]
        val incoming = when (update.optString("status")) {
            "pending" -> ToolStatus.Pending
            "in_progress" -> ToolStatus.Running
            "completed" -> ToolStatus.Completed
            "failed" -> ToolStatus.Failed
            else -> null
        }
        val status = when {
            old?.status?.finished == true -> old.status
            old?.status == ToolStatus.Running && incoming == ToolStatus.Pending -> old.status
            else -> incoming ?: old?.status ?: ToolStatus.Pending
        }
        val keepMetadata = old != null && (old.status.finished || status == old.status && (initial || incoming == ToolStatus.Pending))
        val kind = when (update.optString("kind")) {
            "" -> null
            "execute" -> "commandExecution"
            "edit", "delete", "move" -> "fileChange"
            else -> "mcpToolCall"
        }
        val title = (update.opt("title") as? String)?.etaTextPrefix(2048)?.takeIf(String::isNotBlank)
        val nextKind = if (keepMetadata) old.kind ?: kind else kind ?: old?.kind
        val nextTitle = if (keepMetadata) old.title ?: title else title ?: old?.title
        val previousPaths = old?.paths.orEmpty()
        val paths = if (nextKind == "fileChange") {
            val incomingPaths = if ((kind == null || kind == "fileChange") && (!keepMetadata || previousPaths.isEmpty())) {
                editPaths(update)
            } else emptyList()
            (previousPaths + incomingPaths).distinct().take(ETA_RECOVERY_FILE_LIMIT)
        } else emptyList()
        val request = update.optJSONObject("rawInput")?.takeIf { (it.opt("command") as? String)?.isNotBlank() == true }
            ?.let(::etaToolFingerprint) ?: old?.commandFingerprint
        val output = if (status.finished) null else toolOutputHash(update) ?: old?.outputHash
        val incomingCategory = etaQwenToolCategory(update, cwd)
        val classification = when {
            old == null -> incomingCategory
            keepMetadata && old.kind != null -> old.classification
            incomingCategory.category == EtaToolCategory.Other && kind == null -> old.classification
            nextKind == old.kind && incomingCategory.readKeys.isEmpty() && old.classification.readKeys.isNotEmpty() -> old.classification
            nextKind == old.kind && incomingCategory.category == EtaToolCategory.Command -> old.classification
            else -> incomingCategory
        }
        val note = ToolNote(nextKind, nextTitle, status, paths, request, output, classification)
        if (old == null && tools.size >= 256) {
            tools.entries.firstOrNull { it.value.status.finished }?.let { tools.remove(it.key) }
        }
        if (old != null || tools.size < 256) tools[id] = note
        val event = note.activity(id)
        val changed = event != old?.activity(id)
        if (old == null || !old.status.finished && (changed || status != old.status || output != old.outputHash)) progressSequence++
        if (status.finished && old?.status?.finished != true) {
            if (nextKind == "commandExecution" && status == ToolStatus.Failed && permissions.isEmpty() &&
                tools.values.all { it.status.finished }) {
                if (commandLoop.stopAfterCompletion(id, request, commandFailureOutput(update))) {
                    phase = Phase.Limited
                    return listOf(event, EtaLocalCodexEvent.Limited(ETA_TOOL_LOOP, received.toString(), continuation()))
                }
            } else {
                commandLoop.reset()
            }
        }
        return if (changed) listOf(event) else emptyList()
    }

    private fun toolOutputHash(update: JSONObject): Int? {
        var hash: Int? = null
        fun include(value: Any?) {
            if (value is String && value.isNotBlank()) hash = (hash ?: 1) * 31 + value.hashCode()
        }
        when (val raw = update.opt("rawOutput")) {
            is String -> include(raw)
            is JSONObject -> {
                include(raw.opt("stdout"))
                include(raw.opt("stderr"))
                include(raw.opt("output"))
            }
        }
        val blocks = update.optJSONArray("content") ?: return hash
        for (index in (blocks.length() - 64).coerceAtLeast(0) until blocks.length()) {
            val block = blocks.optJSONObject(index) ?: continue
            when (block.opt("type")) {
                "diff" -> include(block.opt("newText"))
                "content" -> block.optJSONObject("content")?.takeIf { it.opt("type") == "text" }?.let { include(it.opt("text")) }
            }
        }
        return hash
    }

    private fun commandFailureOutput(update: JSONObject): String? {
        val raw = when (val value = update.opt("rawOutput")) {
            is String -> value.takeIf(String::isNotBlank)
            is JSONObject -> value.takeIf { it.length() > 0 }?.toString()
            is JSONArray -> value.takeIf { it.length() > 0 }?.toString()
            else -> null
        }
        return raw ?: update.optJSONArray("content")?.takeIf { it.length() > 0 }?.toString()
    }

    private fun editPaths(update: JSONObject): List<String> {
        val locations = update.optJSONArray("locations")
        val content = update.optJSONArray("content")
        return sequence {
            for (i in 0 until minOf(locations?.length() ?: 0, 64)) yield(locations?.optJSONObject(i))
            for (i in 0 until minOf(content?.length() ?: 0, 64)) {
                val item = content?.optJSONObject(i)
                if (item?.opt("type") == "diff") yield(item)
            }
        }.mapNotNull { (it?.opt("path") as? String)?.let(::etaRecoveryPathCandidate) }
            .distinct().take(ETA_RECOVERY_FILE_LIMIT).toList()
    }

    private fun permission(rpc: Any, args: JSONObject): List<EtaLocalCodexEvent> {
        val id = (if (openCode) "opencode:" else "qwen:") + rpc
        if (phase != Phase.Running || args.opt("sessionId") != session || id.length > 260 || permissions.size >= 4 || id in permissions) {
            decision(rpc, null)
            return emptyList()
        }
        val choices = args.optJSONArray("options")
        val options = choices.objects()
        val ids = options.mapNotNull { it.optionId("optionId") }
        if (choices == null || ids.toSet().size != choices.length()) {
            decision(rpc, null)
            return emptyList()
        }
        val allow = options.firstOrNull { it.optString("kind") == "allow_once" }?.optionId("optionId")
        val reject = options.firstOrNull { it.optString("kind") == "reject_once" }?.optionId("optionId")
        if (allow == null || access == EtaAccessMode.ReadOnly) {
            decision(rpc, reject)
            return emptyList()
        }
        val tool = args.optJSONObject("toolCall")
        val raw = tool?.optJSONObject("rawInput")
        val command = raw?.opt("command") as? String
        val detail = listOfNotNull(tool?.opt("title") as? String, command, raw?.opt("path") as? String)
            .filter(String::isNotBlank).distinct().joinToString("\n")
        if (detail.isBlank() || detail.length > 8192 || (tool?.opt("kind") == "execute" && command.isNullOrBlank()) ||
            detail.any { it.isISOControl() && it !in "\n\t" || Character.getType(it) == Character.FORMAT.toInt() }) {
            decision(rpc, reject)
            return emptyList()
        }
        val question = etaQwenQuestionnaire(tool)
        val autoRead = access == EtaAccessMode.Auto && args.isNull("_meta") && tool?.opt("kind") == "execute" &&
            raw?.only("command", "description") == true && etaBasicReadCommand(command) && basicShellRequest(tool)
        if (question == null && (openCode && full && access.full || autoRead)) {
            progressSequence++
            decision(rpc, allow)
            return emptyList()
        }
        permissions[id] = Permission(rpc, allow, reject, question)
        return listOf(EtaLocalCodexEvent.Approval(id, tool?.optString("kind").orEmpty(), detail, question))
    }

    private fun basicShellRequest(tool: JSONObject): Boolean {
        if (!tool.isNull("content") && tool.optJSONArray("content")?.length() != 0) return false
        if (tool.isNull("_meta")) return true
        val meta = tool.optJSONObject("_meta") ?: return false
        return meta.only("toolName", "titleIsMachine") && meta.opt("toolName") == if (openCode) "bash" else "run_shell_command"
    }

    @Synchronized
    override fun answer(id: String, allow: Boolean): Boolean {
        if (phase != Phase.Running || permissions[id]?.question != null) return false
        val choice = permissions.remove(id) ?: return false
        commandLoop.reset()
        decision(choice.rpc, if (allow) choice.allow else choice.reject)
        return true
    }

    @Synchronized
    override fun answerQuestion(id: String, answers: Map<Int, String>?): Boolean {
        if (phase != Phase.Running) return false
        val choice = permissions[id] ?: return false
        val question = choice.question ?: return false
        val payload = if (answers == null) null else question.answers(answers) ?: return false
        permissions.remove(id)
        commandLoop.reset()
        decision(choice.rpc, if (payload == null) choice.reject else choice.allow, payload)
        if (payload != null) answeredAt = received.length
        return true
    }

    override fun steer(receiptId: String, text: String): Boolean = false

    @Synchronized
    override fun interrupt() {
        val cancel = phase == Phase.Running || phase == Phase.Limited
        phase = Phase.Ended
        reusable = false
        if (!cancel) return
        for (request in permissions.values) decision(request.rpc, null)
        permissions.clear()
        write(obj("jsonrpc" to "2.0", "method" to "session/cancel", "params" to obj("sessionId" to checkNotNull(session))).toString())
    }

    private fun decision(id: Any, option: String?, answers: JSONObject? = null) {
        val outcome = if (option == null) obj("outcome" to "cancelled") else obj("outcome" to "selected", "optionId" to option)
        val response = obj("outcome" to outcome)
        if (answers != null) response.put("answers", answers)
        write(obj("jsonrpc" to "2.0", "id" to id, "result" to response).toString())
    }

    private fun openSession(method: EtaQwenSessionOpen) {
        openedBy = method
        val args = obj("cwd" to cwd, "mcpServers" to JSONArray())
        resume?.let { args.put("sessionId", it) }
        request(if (method == EtaQwenSessionOpen.Resume) Request.Resume else Request.Open, method.method, args)
    }

    private fun request(call: Request, method: String, params: JSONObject) {
        val id = ++nextId
        pending[id] = call
        val line = obj("jsonrpc" to "2.0", "id" to id, "method" to method, "params" to params).toString()
        if (call == Request.Prompt && writePrompt != null) writePrompt(id, line) else write(line)
    }

    private fun fail(reason: String): List<EtaLocalCodexEvent> {
        phase = Phase.Ended
        return listOf(EtaLocalCodexEvent.Failed(reason))
    }

    private fun obj(vararg values: Pair<String, Any>) = JSONObject(values.toMap())
    private fun JSONArray?.objects(limit: Int = 128): List<JSONObject> = if (this == null) emptyList() else
        (0 until minOf(length(), limit)).mapNotNull { optJSONObject(it) }
}

private const val ACP_CHOICE_LIMIT = 800
private const val ACP_AUTH_REQUIRED = -32000
private const val ACP_METHOD_NOT_FOUND = -32601
