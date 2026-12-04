package dev.omalauncher.eta

import org.json.JSONArray
import org.json.JSONObject

internal sealed interface EtaLocalCodexEvent {
    data class Ready(val threadId: String) : EtaLocalCodexEvent
    data class Text(val delta: String) : EtaLocalCodexEvent
    data class Activity(val kind: String, val detail: String, val completed: Boolean, val failed: Boolean = false) : EtaLocalCodexEvent
    data class Approval(val id: String, val kind: String, val detail: String) : EtaLocalCodexEvent
    data class Models(val models: List<EtaCodexModel>) : EtaLocalCodexEvent
    data class Done(val text: String) : EtaLocalCodexEvent
    data class Failed(val reason: String) : EtaLocalCodexEvent
    data object Interrupted : EtaLocalCodexEvent
}

private val threadIdPattern = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
internal fun etaLocalCodexThreadIdValid(id: String): Boolean = threadIdPattern.matches(id)

internal class EtaLocalCodexProtocol(private val write: (String) -> Unit) : EtaConsoleProtocol {
    private enum class State { Idle, Initializing, Opening, Ready, Starting, Running, Ended }

    private var state = State.Idle
    private var resume: String? = null
    private var cwd = ""
    private var instructions = ""
    private var thread = ""
    private var turnId = ""
    private var stopping = false
    private var nextRequest = 0
    private val pending = mutableMapOf<Int, String>()
    private val early = mutableListOf<JSONObject>()
    private var earlyBytes = 0
    private val models = linkedMapOf<String, EtaCodexModel>()
    private val cursors = mutableSetOf<String>()
    private val approvals = mutableMapOf<String, Any>()
    private var nextApproval = 0
    private val commands = mutableMapOf<String, String>()
    private val changes = mutableMapOf<String, String>()
    private val texts = linkedMapOf<String, StringBuilder>()
    private var finalItem: String? = null
    private var lastItem: String? = null
    private var textSize = 0

    @Synchronized
    override fun open(resume: String?, cwd: String, instructions: String) {
        check(state == State.Idle)
        require(resume == null || etaLocalCodexThreadIdValid(resume))
        require(cwd.startsWith('/') && cwd.length <= 4096 && cwd.none(Char::isISOControl))
        require(instructions.length <= 32 * 1024)
        this.resume = resume
        this.cwd = cwd
        this.instructions = instructions
        state = State.Initializing
        val client = obj("name" to "omalauncher_eta", "title" to "Omalauncher Eta", "version" to "1")
        request("initialize", obj("clientInfo" to client))
    }

    @Synchronized
    override fun listModels() {
        check(state == State.Ready && "model/list" !in pending.values)
        models.clear()
        cursors.clear()
        request("model/list", obj("limit" to 100))
    }

    @Synchronized
    override fun turn(prompt: String, attachments: List<EtaAttachment>, model: String?, effort: EtaReasoningEffort?) {
        check(state == State.Ready && !stopping)
        require((prompt.isNotBlank() || attachments.isNotEmpty()) && prompt.length <= 64 * 1024)
        require(model == null || model in models)
        require(effort == null || effort in models[model]?.reasoning?.levels.orEmpty())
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
        val params = obj("threadId" to thread, "input" to input)
        model?.let { params.put("model", it) }
        effort?.let { params.put("effort", it.wire) }
        state = State.Starting
        request("turn/start", params)
    }

    @Synchronized
    override fun interrupt() {
        if (state == State.Ended || stopping) return
        stopping = true
        for (rpcId in approvals.values) decision(rpcId, false)
        approvals.clear()
        when (state) {
            State.Running -> request("turn/interrupt", obj("threadId" to thread, "turnId" to turnId))
            State.Starting -> Unit
            else -> state = State.Ended
        }
    }

    @Synchronized
    override fun answer(id: String, allow: Boolean): Boolean {
        if (stopping || state != State.Running) return false
        val rpc = approvals.remove(id) ?: return false
        decision(rpc, allow)
        return true
    }

    @Synchronized
    override fun read(line: String): List<EtaLocalCodexEvent> {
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
            return response(call, result)
        }
        val params = message.optJSONObject("params") ?: JSONObject()
        val rpc = message.opt("id")?.takeIf { it is Int || it is Long || it is String && it.length <= 256 }
        if (method == "serverRequest/resolved") {
            val resolved = params.opt("requestId")
            if (params.opt("threadId") == thread) approvals.entries.removeAll { it.value == resolved }
            return emptyList()
        }
        if (rpc != null && method !in APPROVALS) {
            write(obj("id" to rpc, "error" to obj("code" to -32601, "message" to "This client does not support this request")).toString())
            return emptyList()
        }
        if (state == State.Starting && params.opt("threadId") == thread && method in TURN_EVENTS && !(stopping && rpc != null)) {
            if (early.size >= 256 || earlyBytes + line.length > 512 * 1024) return fail("protocol_limit")
            early.add(message)
            earlyBytes += line.length
            return emptyList()
        }
        return event(method, params, rpc)
    }

    private fun response(call: String, result: JSONObject?): List<EtaLocalCodexEvent> = when (call) {
        "initialize" -> {
            if (result == null) fail("initialize_failed") else {
                write(obj("method" to "initialized").toString())
                val params = obj("cwd" to cwd, "approvalPolicy" to "untrusted", "developerInstructions" to instructions)
                state = State.Opening
                if (resume == null) request("thread/start", params)
                else request("thread/resume", params.put("threadId", resume).put("excludeTurns", true))
                emptyList()
            }
        }
        "thread/start", "thread/resume" -> {
            val info = result?.optJSONObject("thread")
            val id = info?.opt("id") as? String
            if (id == null || !etaLocalCodexThreadIdValid(id) || (resume != null && id != resume)) {
                fail(if (resume == null) "thread_failed" else "resume_failed")
            } else if (info.optJSONObject("status")?.optString("type") == "active") {
                fail("thread_busy")
            } else {
                thread = id
                state = State.Ready
                listOf(EtaLocalCodexEvent.Ready(id))
            }
        }
        "turn/start" -> {
            val id = result?.optJSONObject("turn")?.let { identifier(it, "id") }
            if (id == null) fail("turn_failed") else {
                turnId = id
                state = State.Running
                if (stopping) request("turn/interrupt", obj("threadId" to thread, "turnId" to id))
                val saved = early.toList()
                early.clear()
                saved.flatMap { event(it.getString("method"), it.getJSONObject("params"), it.opt("id")) }
            }
        }
        "model/list" -> catalogue(result)
        else -> emptyList()
    }

    private fun event(method: String, params: JSONObject, rpc: Any?): List<EtaLocalCodexEvent> {
        val turn = params.optJSONObject("turn")
        val matches = state == State.Running && params.opt("threadId") == thread &&
            (if (method == "turn/completed") turn?.opt("id") else params.opt("turnId")) == turnId
        if (rpc != null) {
            if (method !in APPROVALS) return emptyList()
            if (!matches || stopping) {
                decision(rpc, false)
                return emptyList()
            }
            return approval(method, params, rpc)
        }
        if (!matches) return emptyList()
        return when (method) {
            "item/agentMessage/delta" -> {
                val item = identifier(params, "itemId") ?: return emptyList()
                val delta = params.opt("delta") as? String ?: return emptyList()
                agentText(item, delta, complete = false)
            }
            "item/started", "item/completed" -> {
                val item = params.optJSONObject("item") ?: return emptyList()
                itemUpdate(item, method == "item/completed")
            }
            "error" -> when (params.opt("willRetry")) {
                true -> listOf(EtaLocalCodexEvent.Activity("retry", "", completed = false))
                false -> fail("turn_failed")
                else -> emptyList()
            }
            "turn/completed" -> complete(requireNotNull(turn))
            else -> emptyList()
        }
    }

    private fun itemUpdate(item: JSONObject, done: Boolean): List<EtaLocalCodexEvent> {
        val id = identifier(item, "id") ?: return emptyList()
        val kind = item.optString("type")
        if (kind == "agentMessage") {
            if (item.optString("phase") == "final_answer") finalItem = id
            val full = item.opt("text") as? String ?: return emptyList()
            return if (done) agentText(id, full, complete = true) else emptyList()
        }
        val detail = when (kind) {
            "commandExecution" -> {
                val command = item.opt("command") as? String
                if (!done && command != null && displayable(command)) {
                    if (commands.size >= 256) return fail("protocol_limit")
                    commands[id] = command
                }
                (item.optJSONArray("commandActions")?.optJSONObject(0)?.opt("type") as? String).orEmpty().take(80)
            }
            "fileChange" -> {
                val paths = fileChanges(item)
                if (!done && paths != null) {
                    if (changes.size >= 256) return fail("protocol_limit")
                    changes[id] = paths
                }
                paths.orEmpty().etaTextPrefix(240)
            }
            "mcpToolCall" -> listOfNotNull(item.opt("server") as? String, item.opt("tool") as? String).joinToString(" / ").etaTextPrefix(240)
            "webSearch" -> (item.opt("query") as? String).orEmpty().etaTextPrefix(240)
            else -> return emptyList()
        }
        if (done) {
            commands.remove(id)
            changes.remove(id)
        }
        val failed = item.optString("status") in setOf("failed", "declined", "cancelled") ||
            (item.opt("exitCode") as? Number)?.toInt()?.let { it != 0 } == true
        return listOf(EtaLocalCodexEvent.Activity(kind, detail, done, failed))
    }

    private fun agentText(id: String, text: String, complete: Boolean): List<EtaLocalCodexEvent> {
        if (text.isEmpty()) return emptyList()
        if (id !in texts && texts.size >= 128) return fail("protocol_limit")
        val buffer = texts.getOrPut(id) { StringBuilder() }
        val prior = buffer.length
        if (textSize - (if (complete) prior else 0) + text.length > 128 * 1024) return fail("protocol_limit")
        val visible = if (complete) {
            val suffix = if (text.startsWith(buffer)) text.substring(prior) else ""
            buffer.setLength(0)
            textSize -= prior
            suffix
        } else text
        buffer.append(text)
        textSize += text.length
        if (visible.isEmpty()) return emptyList()
        val prefix = if (lastItem != null && lastItem != id) "\n\n" else ""
        lastItem = id
        return listOf(EtaLocalCodexEvent.Text(prefix + visible))
    }

    private fun complete(turn: JSONObject): List<EtaLocalCodexEvent> {
        return when (turn.optString("status")) {
            "interrupted" -> end(EtaLocalCodexEvent.Interrupted)
            "completed" -> {
                val items = turn.optJSONArray("items")
                if (items != null) for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    if (item.optString("type") != "agentMessage") continue
                    val progress = itemUpdate(item, true)
                    if (state == State.Ended) return progress
                }
                val result = finalItem?.let(texts::get)?.toString() ?: texts.values.joinToString("\n\n")
                end(EtaLocalCodexEvent.Done(result))
            }
            else -> fail("turn_failed")
        }
    }

    private fun approval(method: String, params: JSONObject, rpc: Any): List<EtaLocalCodexEvent> {
        if (rpc in approvals.values) return emptyList()
        val id = identifier(params, "itemId")
        val cmd = method == COMMAND_APPROVAL
        val reason = params.opt("reason") as? String
        val body = if (id == null) null else if (cmd) commandApproval(params, id) else {
            if (params.isNull("grantRoot")) changes[id] else null
        }
        if (body == null || approvals.size >= 16 || (reason != null && !displayable(reason))) {
            decision(rpc, false)
            return emptyList()
        }
        val display = if (reason.isNullOrBlank()) body else "$body\n\n$reason"
        if (!displayable(display)) {
            decision(rpc, false)
            return emptyList()
        }
        val key = "approval-${++nextApproval}"
        approvals[key] = rpc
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

    private fun fileChanges(item: JSONObject): String? {
        val entries = item.optJSONArray("changes") ?: return null
        if (entries.length() !in 1..64) return null
        val result = mutableListOf<String>()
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
        }
        return result.joinToString("\n").takeIf(::displayable)
    }

    private fun catalogue(result: JSONObject?): List<EtaLocalCodexEvent> {
        val entries = result?.optJSONArray("data")
        if (entries == null || entries.length() > 200) {
            models.clear()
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
        }
        val cursor = result.opt("nextCursor") as? String
        if (cursor != null && cursor.length in 1..1024 && cursors.size < 7 && cursors.add(cursor)) {
            request("model/list", obj("limit" to 100, "cursor" to cursor))
            return emptyList()
        }
        return listOf(EtaLocalCodexEvent.Models(models.values.toList()))
    }

    private fun decision(id: Any, allow: Boolean) =
        write(obj("id" to id, "result" to obj("decision" to if (allow) "accept" else "decline")).toString())

    private fun request(method: String, params: JSONObject) {
        val id = ++nextRequest
        pending[id] = method
        write(obj("id" to id, "method" to method, "params" to params).toString())
    }

    private fun fail(reason: String) = end(EtaLocalCodexEvent.Failed(reason))

    private fun end(event: EtaLocalCodexEvent): List<EtaLocalCodexEvent> {
        if (state == State.Ended) return emptyList()
        state = State.Ended
        pending.clear()
        early.clear()
        approvals.clear()
        commands.clear()
        changes.clear()
        texts.clear()
        return listOf(event)
    }

    private fun obj(vararg fields: Pair<String, Any>): JSONObject = JSONObject(fields.toMap())
    private fun identifier(obj: JSONObject, key: String) = (obj.opt(key) as? String)?.takeIf { it.length in 1..256 && !it.any(Char::isISOControl) }
    private fun displayable(text: String): Boolean = text.length <= 8192 &&
        text.none { it.isISOControl() && it !in "\n\t" || Character.getType(it) == Character.FORMAT.toInt() }

    private companion object {
        const val COMMAND_APPROVAL = "item/commandExecution/requestApproval"
        val APPROVALS = setOf(COMMAND_APPROVAL, "item/fileChange/requestApproval")
        val TURN_EVENTS = APPROVALS + setOf("item/agentMessage/delta", "item/started", "item/completed", "turn/completed", "error")
        val MODEL = Regex("[a-zA-Z0-9._:/-]{1,200}")
    }
}
