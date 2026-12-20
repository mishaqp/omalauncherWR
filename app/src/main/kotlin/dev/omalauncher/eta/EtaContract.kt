package dev.omalauncher.eta

import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONObject

internal enum class EtaProviderId(val label: String, val completionsUrl: String?) {
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1/chat/completions"),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/chat/completions"),
    OPENAI("OpenAI API", "https://api.openai.com/v1/chat/completions"),
    CODEX("Codex (ChatGPT)", null),
    CUSTOM("OpenAI-compatible", null),
}

internal data class EtaCodexSession(val accountId: String, val subject: String, val accessToken: String, val refreshToken: String, val expiresAt: Long) {
    override fun toString() = "EtaCodexSession(expiresAt=$expiresAt)"
}

internal enum class EtaReasoningEffort(val wire: String) {
    NONE("none"), MINIMAL("minimal"), LOW("low"), MEDIUM("medium"), HIGH("high"), XHIGH("xhigh"), MAX("max");

    companion object {
        fun fromWire(value: String?): EtaReasoningEffort? = entries.firstOrNull { it.wire == value }
    }
}

internal data class EtaReasoningOptions(val model: String, val levels: List<EtaReasoningEffort>)

internal data class EtaConfig(
    val apiKey: String,
    val model: String,
    val provider: EtaProviderId = EtaProviderId.OPENROUTER,
    val codex: EtaCodexSession? = null,
    val codexSummaries: Boolean = false,
    val codexReasoning: EtaReasoningOptions? = null,
    val reasoningEffort: EtaReasoningEffort? = null,
    val displayName: String? = null,
    val baseUrl: String? = null,
) {
    val modelLabel: String = if (provider == EtaProviderId.CUSTOM && baseUrl != null) {
        val server = baseUrl.substringAfter("://").substringBefore('/').take(60)
        "$model · $server #${sha256Hex(baseUrl.toByteArray()).take(8)}"
    } else displayName?.takeIf(String::isNotBlank) ?: model
    val availableReasoning: List<EtaReasoningEffort> get() =
        codexReasoning?.takeIf { provider == EtaProviderId.CODEX && it.model == model }?.levels.orEmpty().distinct()
    val effectiveReasoning: EtaReasoningEffort? get() = reasoningEffort?.takeIf { it in availableReasoning }
    val conversationKey = run {
        val scope = if (provider == EtaProviderId.CODEX) {
            val account = codex?.accountId.orEmpty()
            "${account.length}:$account${codex?.subject.orEmpty()}"
        } else "${baseUrl.orEmpty()}\u0000$apiKey"
        "${provider.name}#${sha256Hex(scope.toByteArray())}:${sha256Hex(model.toByteArray())}"
    }
    val profileKey = when (provider) {
        EtaProviderId.CODEX -> conversationKey
        EtaProviderId.CUSTOM -> "${provider.name}:${sha256Hex("$baseUrl\u0000$model".toByteArray())}"
        else -> "${provider.name}:$model"
    }
    fun redact(text: String, precedingText: String = ""): String = sequenceOf(apiKey, codex?.accessToken, codex?.refreshToken)
        .filterNotNull().filter(String::isNotEmpty).fold(text) { result, secret ->
            val overlap = secret.length - 1
            val before = precedingText.takeLast(overlap)
            val match = if (before.isEmpty() || result.isEmpty()) -1 else
                (before + result.take(overlap)).lastIndexOf(secret)
            val remaining = if (match < 0) result else "[redacted]" + result.drop(match + secret.length - before.length)
            remaining.replace(secret, "[redacted]")
        }
    fun hasSecretIn(text: String): Boolean = sequenceOf(apiKey, codex?.accessToken, codex?.refreshToken)
        .filterNotNull().any { it.isNotEmpty() && it in text }
    override fun toString() = "EtaConfig(provider=$provider, model=$model)"
}

internal data class EtaMessage(
    val role: String,
    val text: String,
    val providerMessage: String? = null,
    val providerOrigin: EtaProviderId? = null,
    val attachmentNames: List<String> = emptyList(),
    val imageAttachmentNames: List<String> = emptyList(),
    val recoveryContinuation: Boolean = false,
    val liveClarification: Boolean = false,
    val imageSetId: String? = null,
    val journal: List<EtaToolCard> = emptyList(),
    val requestId: String? = null,
    val turnPlan: EtaTurnPlan? = null,
    val quote: EtaQuote? = null,
    val artifactTurnId: String? = null,
    val providerProfileKey: String? = null,
    val planRevision: Boolean = false,
)

private val etaScopedKey = Regex("[A-Z]+#[0-9a-f]{64}:[0-9a-f]{64}")

internal fun String?.etaRecipient(): String? = this?.takeIf(etaScopedKey::matches)?.substringBefore(':')

internal fun EtaMessage.matchesProvider(provider: EtaProviderId, profileKey: String?) =
    providerOrigin == provider && when {
        provider == EtaProviderId.CODEX || profileKey.etaRecipient() != null || providerProfileKey.etaRecipient() != null ->
            profileKey.etaRecipient() != null && providerProfileKey == profileKey
        provider == EtaProviderId.CUSTOM -> profileKey != null && providerProfileKey == profileKey
        else -> true
    }

internal fun List<EtaMessage>.maySendHistoryTo(profileKey: String?): Boolean {
    val recipient = profileKey.etaRecipient()
    return none { row -> row.providerProfileKey.etaRecipient()?.let { it != recipient } == true }
}

internal fun etaInterruptedRequest(history: List<EtaMessage>): EtaMessage? = history.asReversed()
    .firstOrNull { it.role == "user" && !it.recoveryContinuation && !it.liveClarification }

internal fun EtaMessage.savedRequestText(): String {
    val request = text.etaPromptPrefix()
    return quote?.promptWith(request) ?: request
}

internal fun etaInterruptedClarifications(history: List<EtaMessage>): List<String> = history.asReversed().asSequence()
    .takeWhile { it.role != "user" || it.recoveryContinuation || it.liveClarification }
    .filter { it.role == "user" && it.liveClarification }.take(3).map(EtaMessage::savedRequestText).toList().asReversed()

internal fun etaCheckpointReference(history: List<EtaMessage>, images: List<EtaAttachment.Image>): Boolean {
    val names = history.lastOrNull { it.role == "user" && !it.liveClarification }?.imageAttachmentNames.orEmpty()
    return names.isNotEmpty() && names == images.map(EtaAttachment.Image::name)
}

internal sealed interface EtaAttachment {
    val name: String

    data class Image(
        override val name: String,
        val jpeg: ByteArray,
        val editSource: EtaImageEditSource? = null,
    ) : EtaAttachment {
        override fun toString() = "EtaAttachment.Image(${jpeg.size} bytes)"
    }

    data class Text(override val name: String, val content: String) : EtaAttachment {
        override fun toString() = "EtaAttachment.Text(${content.length} characters)"
    }
}

internal fun String.etaPromptFits(): Boolean =
    length <= ETA_PROMPT_LIMIT || length <= ETA_PROMPT_UTF16_LIMIT && codePointCount(0, length) <= ETA_PROMPT_LIMIT

internal fun String.etaPromptPrefix(): String =
    etaTextPrefix(if (etaPromptFits()) length else offsetByCodePoints(0, ETA_PROMPT_LIMIT))

internal fun String.etaTextPrefix(limit: Int): String {
    val end = length.coerceAtMost(limit)
    return substring(0, if (end > 0 && this[end - 1].isHighSurrogate()) end - 1 else end)
}

internal data class EtaToolSpec(val name: String, val description: String, val parameters: JSONObject)

internal data class EtaToolResult(
    val text: String,
    val isError: Boolean = false,
    val image: EtaAttachment.Image? = null,
    val outcomeUnknown: Boolean = false,
    val projectReads: List<EtaRecoveryFile> = emptyList(),
)

internal interface EtaTools {
    val executionWorkspace: String? get() = null
    val specs: List<EtaToolSpec>

    suspend fun execute(name: String, arguments: JSONObject): EtaToolResult
}

internal enum class EtaPhase { Requesting, FirstText, Tools, Finished }

internal sealed interface EtaEvent {
    data class Progress(
        val round: Int, val phase: EtaPhase, val toolCount: Int = 0, val retry: EtaDiagnosticsIssue? = null,
        val retryDelayMs: Long? = null,
    ) : EtaEvent
    data class Summary(val text: String) : EtaEvent
    data class Text(val delta: String) : EtaEvent
    data class ToolStarted(
        val name: String, val expectedWrite: EtaExpectedWrite? = null,
        val classification: EtaToolClassification = etaApiToolCategory(name),
        val archCheck: EtaArchCheck? = null,
    ) : EtaEvent
    data class ToolFinished(
        val name: String, val result: EtaToolResult, val commandLabel: String? = null, val archCheckId: String? = null,
    ) : EtaEvent
}
