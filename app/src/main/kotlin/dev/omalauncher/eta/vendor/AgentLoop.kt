/*
 * Copyright © 2026 蛮吉 (Mangi-11). Modified for Omalauncher Personal on 2026-12-03.
 * Excerpted and adapted from Eta v4.0.0 agent/model/AgentLoop.kt:
 * run, appendMessage, publishTranscript, executeToolBatch, executeTool, rejectedToolOutcome.
 * SPDX-License-Identifier: GPL-3.0-only
 */
package dev.omalauncher.eta.vendor

import dev.omalauncher.eta.ANDROID_ROOT_RUN
import dev.omalauncher.eta.EtaAttachment
import dev.omalauncher.eta.etaAttachmentMessage
import dev.omalauncher.eta.EtaDiagnosticsIssue
import dev.omalauncher.eta.EtaResponseFailure
import dev.omalauncher.eta.EtaEvent
import dev.omalauncher.eta.EtaPageNotCreated
import dev.omalauncher.eta.EtaPhase
import dev.omalauncher.eta.EtaMessage
import dev.omalauncher.eta.EtaProviderId
import dev.omalauncher.eta.EtaToolLoopGuard
import dev.omalauncher.eta.EtaToolResult
import dev.omalauncher.eta.EtaTools
import dev.omalauncher.eta.etaApiToolCategory
import dev.omalauncher.eta.etaStepCommand
import dev.omalauncher.eta.etaExpectedOwlWrite
import dev.omalauncher.eta.etaExpectedWrite
import dev.omalauncher.eta.etaRecipient
import dev.omalauncher.eta.etaCallKey
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal class EtaRunLimitException(val toolLoop: Boolean) : IOException("The tools stopped making progress")

internal class AgentLoop(
    private var messages: JSONArray,
    private val tools: EtaTools,
    private val providerId: EtaProviderId,
    private val provider: suspend (Int, JSONArray, JSONArray) -> JSONObject,
    private val onTranscript: suspend (List<EtaMessage>) -> Unit,
    private val onEvent: suspend (EtaEvent) -> Unit,
    newPageRequested: Boolean = false,
    private val resumeHistory: List<EtaMessage> = emptyList(),
) {
    private val pendingImages = mutableListOf<EtaAttachment.Image>()
    private var observingHome = newPageRequested
    private var creationFile: String? = null
    private var correctionFile: String? = null
    private var finalOnly = false
    private val transcript = EtaApiTranscript()
    private val seenIds = mutableSetOf<String>()
    private val loopGuard = EtaToolLoopGuard()
    private val pages = EtaResultPages()
    private val availableToolNames = tools.specs.mapTo(mutableSetOf()) { it.name }
    private val definitions = toolDefinitions(false)
    private val withReader by lazy { toolDefinitions(true) }

    private fun toolDefinitions(reader: Boolean) = JSONArray().also { array ->
        val specs = if (reader) tools.specs + EtaResultPages.spec else tools.specs
        specs.forEach { spec ->
            array.put(JSONObject().put("type", "function").put("function",
                JSONObject().put("name", spec.name).put("description", spec.description).put("parameters", spec.parameters)))
        }
    }

    private suspend fun appendMessages(batch: List<JSONObject>) {
        for (message in batch) {
            messages.put(message)
            transcript.add(AgentConversationCodec.transcriptMessage(message, providerId))
        }
        onTranscript(loopGuard.checkpoint(transcript.snapshot()))
    }

    private fun restoreReceipts() {
        val pending = mutableMapOf<String, Pair<String, String>>()
        for (row in resumeHistory) {
            val raw = row.providerMessage?.let { jsonValue(it) as? JSONObject } ?: continue
            if (row.role == "assistant") {
                loopGuard.restoreCheckpoint(raw)
                for (call in AgentConversationCodec.parseToolCalls(raw)) {
                    seenIds += call.id
                    val args = jsonValue(call.argumentsJson) as? JSONObject ?: continue
                    pending[call.id] = call.name to etaCallKey(call.name, args)
                }
            } else if (row.role == "tool") {
                val id = raw.optString("tool_call_id")
                val (name, key) = pending.remove(id) ?: continue
                val text = raw.opt("content") as? String ?: row.text
                if (row.providerProfileKey.etaRecipient() != null && text.length > 1024) pages.remember(id, text)
                loopGuard.receipt(key, name, jsonValue(text) as? JSONObject)
            }
        }
        for ((name, key) in pending.values) loopGuard.receipt(key, name, null)
    }

    suspend fun run(): String {
        if (resumeHistory.isNotEmpty()) withContext(Dispatchers.Default) { restoreReceipts() }
        for (i in 0 until messages.length()) {
            AgentConversationCodec.parseToolCalls(messages.getJSONObject(i)).forEach { seenIds += it.id }
        }
        var round = 1
        while (true) {
            currentCoroutineContext().ensureActive()
            onEvent(EtaEvent.Progress(round, EtaPhase.Requesting))
            messages = withContext(Dispatchers.Default) { etaProviderWindow(messages, pages) }
            val offered = when {
                finalOnly -> JSONArray()
                correctionFile != null -> JSONArray().put((0 until definitions.length()).map(definitions::getJSONObject)
                    .single { it.getJSONObject("function").getString("name") == "owl_write" })
                pages.available -> withReader
                else -> definitions
            }
            val input = if (correctionFile == null && pendingImages.isEmpty()) messages else JSONArray().apply {
                for (i in 0 until messages.length()) put(messages.get(i))
                if (correctionFile != null) put(JSONObject().put("role", "system").put("content", PAGE_FOLLOW_THROUGH))
                if (pendingImages.isNotEmpty()) {
                    put(etaAttachmentMessage("", pendingImages, providerId))
                    pendingImages.clear()
                }
            }
            val assistantMessage = provider(round, input, offered)
            currentCoroutineContext().ensureActive()
            val stopReason = assistantMessage.optString("finish_reason")
            if (stopReason in setOf("content_filter", "error", "refusal")) throw IOException("The provider stopped this response")
            if (!assistantMessage.isNull("refusal")) {
                observingHome = false
                if (correctionFile != null) finalOnly = true
            }
            val toolCalls = AgentConversationCodec.parseToolCalls(assistantMessage)
            if (toolCalls.isNotEmpty()) {
                if (!assistantMessage.isNull("refusal")) throw IOException("The provider declined the action")
                if (finalOnly) throw IOException("The follow-up did not return a final explanation")
                toolCalls.forEach { check(seenIds.add(it.id)) { "Provider repeated a tool call ID" } }
                val request = AgentConversationCodec.assistantHistoryMessage(assistantMessage, toolCalls)
                appendMessages(listOf(request))
                onEvent(EtaEvent.Progress(round, EtaPhase.Tools, toolCalls.size))
                executeToolBatch(toolCalls, stopReason)
                round += 1
                continue
            }
            val content = (assistantMessage.opt("content") as? String).orEmpty()
            if (stopReason in setOf("length", "max_tokens", "max_output_tokens")) {
                throw EtaResponseFailure(EtaDiagnosticsIssue.OutputLimit, "Provider truncated the answer")
            }
            require(stopReason in setOf("stop", "end_turn", "completed") && content.isNotBlank()) { "Provider returned an incomplete answer" }
            if (correctionFile != null && !finalOnly && promisesNewPage(content)) throw EtaPageNotCreated()
            val final = AgentConversationCodec.assistantHistoryMessage(assistantMessage, emptyList())
            if (observingHome && creationFile != null && "owl_write" in availableToolNames &&
                promisesNewPage(content)) {
                observingHome = false
                correctionFile = creationFile
                messages.put(final)
                round += 1
                continue
            }
            appendMessages(listOf(final))
            onEvent(EtaEvent.Progress(round, EtaPhase.Finished))
            return content
        }
    }

    private suspend fun executeToolBatch(calls: List<ToolCall>, stopReason: String) {
        val file = correctionFile
        var skipped = 0
        val results = mutableSetOf<String>()
        for (call in calls) {
            currentCoroutineContext().ensureActive()
            val outcome = when {
                file != null && !(calls.size == 1 && isNewPageWrite(call, file)) -> rejectedToolOutcome(
                    "NEW_PAGE_ONLY", "No call in this batch was executed. Only one new face in the exact creationFile was authorized.")
                stopReason in setOf("length", "max_tokens", "max_output_tokens") -> rejectedToolOutcome(
                    "TRUNCATED_TOOL_CALL", "Tool arguments were truncated. Submit a complete call to continue.")
                stopReason !in setOf("tool_calls", "tool_use") -> rejectedToolOutcome(
                    "UNEXPECTED_TOOL_CALL", "The provider did not finish in a tool-use state.")
                (call.name == "home_capture" || call.name == dev.omalauncher.eta.ANDROID_IMAGE) && pendingImages.size >= 2 ->
                    rejectedToolOutcome("IMAGE_LIMIT", "Request the remaining images in the next round.")
                call.name == RESULT_READER && pages.available -> null
                call.name !in availableToolNames -> rejectedToolOutcome("TOOL_NOT_AVAILABLE", "Unknown tool")
                else -> null
            }
            val arguments = if (outcome == null) jsonValue(call.argumentsJson) as? JSONObject else null
            val key = arguments?.let { etaCallKey(call.name, it) }
            val replay = key?.let { loopGuard.replayCode(it, call.name) }
            if (replay != null) {
                val message = if (replay == "ALREADY_EXECUTED") {
                    "This action already succeeded during this task. It was not repeated. Verify the current state read-only."
                } else {
                    "A previous operation may have taken effect. No further changes are allowed during recovery. Inspect read-only and ask the user."
                }
                val body = JSONObject().put("ok", false).put("code", replay).put("result", message)
                appendMessages(listOf(AgentConversationCodec.toolResultMessage(call.id, body.toString())))
                skipped++
                continue
            }
            if (key != null && loopGuard.blocked(key)) {
                val body = JSONObject().put("ok", false).put("code", "TOOL_LOOP")
                    .put("result", "This identical failed call was skipped. $LOOP_REDIRECT")
                appendMessages(listOf(AgentConversationCodec.toolResultMessage(call.id, body.toString())))
                skipped++
                continue
            }
            val expectedWrite = when (call.name) {
                "arch_write_file" -> arguments?.let(::etaExpectedWrite)
                "owl_write" -> arguments?.let(::etaExpectedOwlWrite)
                else -> null
            }
            onEvent(EtaEvent.ToolStarted(call.name, expectedWrite, etaApiToolCategory(call.name, arguments)))
            val (result, code) = outcome ?: executeTool(call.name, arguments)
            currentCoroutineContext().ensureActive()
            if (key != null && !result.isError) results += loopGuard.observation(key, result.text)
            if (!result.isError && providerId != EtaProviderId.DEEPSEEK) result.image?.let { pendingImages.add(it) }
            val payload = jsonValue(result.text)
            if (observingHome) observeHomeRead(call.name, result, payload as? JSONObject)
            if (file != null) {
                val published = payload as? JSONObject
                finalOnly = result.isError || published?.optString("status") != "compiled_and_saved" ||
                    published.optString("file") != file
                correctionFile = null
            }
            val body = JSONObject().put("ok", !result.isError).put("result", payload ?: result.text)
            if (code != null) body.put("code", code)
            if (key != null) loopGuard.receipt(key, call.name, body)
            if (key != null && loopGuard.record(key, call.name, result)) body.put("hint", LOOP_REDIRECT)
            appendMessages(listOf(AgentConversationCodec.toolResultMessage(call.id, body.toString())))
            val commandLabel = if ((call.name == "arch_run" || call.name == ANDROID_ROOT_RUN) && outcome == null) etaStepCommand(arguments?.opt("command") as? String) else null
            onEvent(EtaEvent.ToolFinished(call.name, result.copy(image = null), commandLabel))
        }
        if (loopGuard.stopAfterBatch(skipped == calls.size)) throw EtaRunLimitException(toolLoop = true)
        if (loopGuard.stalled(results)) throw EtaRunLimitException(toolLoop = false)
    }

    private fun observeHomeRead(name: String, result: EtaToolResult, data: JSONObject?) {
        when {
            result.isError || data == null -> observingHome = false
            name == "launcher_state" -> if (!data.has("home") || data.has("homeUnavailable")) observingHome = false
            name == "owl_list" -> {
                val file = data.opt("creationFile") as? String
                if (file == null || !PAGE_FILE.matches(file) || data.opt("layoutReady") != true ||
                    !data.has("selected") || !data.isNull("selected") || (creationFile != null && file != creationFile)) {
                    observingHome = false
                } else creationFile = file
            }
            else -> observingHome = false
        }
    }

    private fun isNewPageWrite(call: ToolCall, file: String): Boolean {
        if (call.name != "owl_write") return false
        val args = jsonValue(call.argumentsJson) as? JSONObject ?: return false
        return args.length() == 2 && args.opt("file") == file && !(args.opt("source") as? String).isNullOrBlank()
    }

    private suspend fun executeTool(name: String, arguments: JSONObject?): Pair<EtaToolResult, String?> {
        if (arguments == null) return rejectedToolOutcome("INVALID_ARGUMENTS", "Tool arguments must be a JSON object")
        val result = try {
            currentCoroutineContext().ensureActive()
            if (name == RESULT_READER) pages.read(arguments) else tools.execute(name, arguments)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return rejectedToolOutcome("TOOL_ERROR", "The tool could not complete the request")
        }
        val bounded = if (result.text.length <= 64 * 1024) result else result.copy(text = result.text.take(64 * 1024) + "\n[output truncated]")
        val unknown = result.outcomeUnknown || (bounded !== result && result.isError && (name == "arch_run" || name == ANDROID_ROOT_RUN) &&
            (jsonValue(result.text) as? JSONObject)?.optBoolean("timedOut") == true)
        return bounded to if (unknown) "OUTCOME_UNKNOWN" else null
    }

    private fun rejectedToolOutcome(code: String, message: String): Pair<EtaToolResult, String> =
        EtaToolResult(message, isError = true) to code

    private fun jsonValue(text: String): Any? {
        if (text.trimStart().firstOrNull() !in listOf('{', '[')) return null
        return try {
            val parser = JSONTokener(text)
            parser.nextValue().takeIf { parser.nextClean() == '\u0000' }
        } catch (_: JSONException) {
            null
        }
    }
}

private const val LOOP_REDIRECT =
    "Do not repeat this call unchanged. Inspect the current state with a read-only tool, correct the inputs, " +
    "or explain the specific blocker. Verify any effects before retrying a change."

private const val PAGE_FOLLOW_THROUGH =
    "The current user asked to create a new Home page. Only successful inspection was performed. " +
    "Complete that same request now with one owl_write for the exact creationFile returned by owl_list, " +
    "using only file and source, or explain the specific blocker. Use the user's original design and attachments. " +
    "Do not replace an existing widget. Ground progress in actual tool results and distinguish saved source from placement."

private val PAGE_FILE = Regex("""eta-[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\.owl""")
private val PROMISE_INTRO = Regex(
    """^(?:вижу (?:картинку|изображение|скриншот)|понял[а]?|хорошо|i (?:see|can see) the (?:image|picture|screenshot)|okay)[.,!]\s*""",
    RegexOption.IGNORE_CASE,
)
private val PRESERVE_EXISTING = Regex(
    """[.!]\s*(?:существующие страницы не трогаю|остальные страницы не трогаю|existing pages will stay unchanged)[.!]?$""",
    RegexOption.IGNORE_CASE,
)
private val PAGE_PROMISE = Regex(
    """^(?:(?:я\s+)?(?:сделаю|создам|добавлю)\s+(?:(?:отдельн\p{L}*|нов\p{L}*|т[её]мн\p{L}*|светл\p{L}*|домашн\p{L}*)\s+){0,3}(?:рабочий стол|экран|страницу)|i(?:['’]ll| will)\s+(?:create|add|make|build)\s+(?:a |an )?(?:(?:new|separate|dark|light|home|launcher)\s+){0,3}(?:screen|page|desktop))(?!\p{L})""",
    RegexOption.IGNORE_CASE,
)
private val PROMISE_BLOCKER = Regex(
    """[?？.!\n]|(?<![\p{L}\p{N}])(?:но|когда|если|после|пока|прежде|жду|нуж\p{L}*|требу\p{L}*|уточн\p{L}*|подтвер\p{L}*|не|нет|невозмож\p{L}*|нельзя|при условии|if|when|once|after|before|but|unless|until|need|wait|confirm|cannot|can't|not)(?![\p{L}\p{N}])""",
    RegexOption.IGNORE_CASE,
)

private fun promisesNewPage(content: String): Boolean {
    if (content.length > 512) return false
    val plan = content.trim().replaceFirst(PROMISE_INTRO, "").replace(PRESERVE_EXISTING, "").trimEnd('.', '!', '…')
    return PAGE_PROMISE.containsMatchIn(plan) && !PROMISE_BLOCKER.containsMatchIn(plan)
}
