package dev.omalauncher.eta

import dev.omalauncher.eta.vendor.AgentConversationCodec
import java.util.Locale
import org.json.JSONObject

private val whitespace = Regex("[\\s,!.?;:…]+")
private val bareContinuation = Regex(
    "^(?:продолж(?:ай|и)(?: (?:работу|задачу|делать|пожалуйста|дальше|и (?:закончи|доделай)))?|" +
        "продолжаем|доделай(?: (?:это|работу|экран|задачу|уже))?|законч(?:и|и работу|и задачу)|" +
        "не останавливайся(?: и (?:сделай|закончи|доделай)(?: уже)?)?|пока не закончишь не останавливайся|" +
        "(?:и )?(?:kwgt|owl) тоже (?:используй|добавь)|(?:и )?(?:используй|добавь) (?:еще |также )?(?:kwgt|owl)(?: тоже)?|" +
        "continue(?: (?:please|working|the task))?|please continue|keep going|go on|finish (?:it|the task|the page)|" +
        "(?:and )?(?:use|add) (?:kwgt|owl) (?:too|as well))$",
)
private val imageInstruction = Regex(
    "^(?:(?:используй|возьми) (?:снова )?(?:ту же |эту |предыдущую )?(?:картинку|изображение|фото|референс)|" +
        "(?:сделай|повтори|собери|продолжи|доделай) (?:.{0,45} )?(?:как на|по) (?:этой |той же |прошлой |предыдущей )?" +
        "(?:картинке|изображению|фото|референсу)|(?:use|reuse) (?:the |that )?(?:same |previous |saved )?(?:reference|image|photo))" +
        "(?: .{1,100})?$",
)
private val missingImageRequest = Regex(
    "(?iu)(?:пришлите|пришли|прикрепите|прикрепи|загрузите|загрузи|отправьте|please resend|re-upload)" +
        "[\\s\\S]{0,80}(?:картинку|изображение|фото|референс|image|reference|photo)",
)
private val homeReadTools = setOf("launcher_state", "owl_list", "owl_read", "kwgt_inspect", "kwgt_apps")

private fun normalizedCue(input: String): String = input.trim().lowercase(Locale.ROOT).replace('ё', 'е').replace(whitespace, " ").trim()

internal fun etaReferenceContinuation(input: String): Boolean = bareContinuation.matches(normalizedCue(input))

internal fun etaRequestsSavedImage(input: String): Boolean = imageInstruction.matches(normalizedCue(input))

internal fun etaShouldReuseImage(
    prompt: String,
    previousUser: EtaMessage?,
    reference: List<EtaAttachment.Image>,
    explicit: Boolean?,
): Boolean {
    if (reference.isEmpty()) return false
    explicit?.let { return it }
    val cue = normalizedCue(prompt)
    if (imageInstruction.matches(cue)) return true
    return bareContinuation.matches(cue) && reference.all { it.name in previousUser?.attachmentNames.orEmpty() }
}

internal fun etaConfirmHomeContinuation(history: List<EtaMessage>, prompt: String, hasImage: Boolean): Boolean {
    if (!hasImage) return false
    val recent = history.takeLast(112)
    val resuppliedImage = prompt.isBlank() && recent.lastOrNull { it.role == "assistant" && it.text.isNotBlank() }
        ?.let { missingImageRequest.containsMatchIn(it.text) } == true
    if (!resuppliedImage && !etaReferenceContinuation(prompt) && !etaRequestsSavedImage(prompt)) return false
    val original = recent.indexOfLast { it.role == "user" && etaRequestsNewHomePage(it.text) }
    if (original < 0) return false
    val following = recent.subList(original + 1, recent.size)
    val questions = following.filter { it.role == "user" }
    if (questions.size > 8 || questions.any { turn ->
            !etaReferenceContinuation(turn.text) && !etaRequestsSavedImage(turn.text) &&
                !(turn.text.isBlank() && turn.attachmentNames.isNotEmpty())
        }) return false
    return recordedOnlyHomeReads(following)
}

private fun recordedOnlyHomeReads(rows: List<EtaMessage>): Boolean = runCatching {
    val pending = mutableSetOf<String>()
    for (row in rows) when (row.role) {
        "user" -> if (pending.isNotEmpty()) return false
        "assistant" -> {
            val raw = row.providerMessage?.let(::JSONObject) ?: return false
            if (raw.optString("role") != "assistant" || pending.isNotEmpty()) return false
            for (call in AgentConversationCodec.parseToolCalls(raw)) {
                if (call.name !in homeReadTools || !pending.add(call.id)) return false
            }
        }
        "tool" -> {
            val raw = row.providerMessage?.let(::JSONObject) ?: return false
            if (raw.optString("role") != "tool" || !pending.remove(raw.optString("tool_call_id"))) return false
            if (JSONObject(row.text).opt("ok") != true) return false
        }
        else -> return false
    }
    pending.isEmpty()
}.getOrDefault(false)
