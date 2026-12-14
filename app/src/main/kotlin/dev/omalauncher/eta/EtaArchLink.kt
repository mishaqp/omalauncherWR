package dev.omalauncher.eta

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal object EtaArchLink {
    const val VERSION = 1
    const val PERMISSION = "dev.omalauncher.oml.permission.ARCH_CHAT"
    const val CLIENT = "dev.omalauncher.mika"
    const val HELLO = 1
    const val SEND = 2
    const val STOP = 3
    const val OPTIONS = 4
    const val READY = 10
    const val STARTED = 11
    const val TEXT = 12
    const val DONE = 13
    const val FAILED = 14
    const val STOPPED = 15
    const val OPTIONS_RESULT = 16
    const val VERSION_KEY = "version"
    const val ID = "id"
    const val AGENT = "agent"
    const val CONTENT = "content"
    const val ARCH = "arch"
    const val ATTACHMENTS = "attachments"
    const val IMAGE_NAME = "image_name"
    const val IMAGE_JPEG = "image_jpeg"
    const val TEXT_NAME = "text_name"
    const val TEXT_FILE = "text_file"
    const val REASONING_OPTIONS = "reasoning_options"
    const val REASONING_LEVELS = "reasoning_levels"
    const val REASONING = "reasoning"
    const val MAX_PROMPT = 4096
    const val MAX_REPLY = 65_536
    const val MAX_IMAGE_BYTES = 256 * 1024
    const val MAX_TEXT_FILE_BYTES = 16 * 1024
    const val MAX_REASONING_LEVELS = 32
}

internal data class EtaArchRequest(
    val id: String, val agent: EtaConsoleAgent, val prompt: String,
    val attachments: List<EtaAttachment>, val settings: EtaConsoleSettings,
)

internal fun etaArchAgent(agent: String?) = EtaConsoleAgent.entries.firstOrNull { it.supportsNoTools && it.bin == agent }

internal fun EtaConsoleCatalogue.etaArchReasoningLevels(): List<String> =
    (sessionReasoning ?: model(null)?.reasoning.orEmpty()).asSequence().map(EtaConsoleChoice::id)
        .filter(::etaConsoleOptionIdValid).distinct().take(EtaArchLink.MAX_REASONING_LEVELS).toList()

internal fun etaArchRequest(
    id: String?, agent: String?, prompt: String?,
    imageName: String? = null, jpeg: ByteArray? = null, textName: String? = null, textFile: String? = null,
    reasoning: String? = null,
): EtaArchRequest? {
    if (id == null || !etaLocalCodexThreadIdValid(id)) return null
    val cli = etaArchAgent(agent) ?: return null
    if (prompt == null || prompt.length > EtaArchLink.MAX_PROMPT || '\u0000' in prompt || prompt.isBlank()) return null
    if (reasoning != null && !etaConsoleOptionIdValid(reasoning)) return null
    val files = mutableListOf<EtaAttachment>()
    if (imageName != null || jpeg != null) {
        if (!etaArchAttachmentName(imageName) || jpeg == null || jpeg.size !in 4..EtaArchLink.MAX_IMAGE_BYTES ||
            jpeg.first() != 0xff.toByte() || jpeg[1] != 0xd8.toByte() ||
            jpeg[jpeg.lastIndex - 1] != 0xff.toByte() || jpeg.last() != 0xd9.toByte()
        ) return null
        files += EtaAttachment.Image(checkNotNull(imageName), jpeg)
    }
    if (textName != null || textFile != null) {
        if (!etaArchAttachmentName(textName) || textFile.isNullOrBlank() || textFile.length > EtaArchLink.MAX_TEXT_FILE_BYTES ||
            textFile.any { it.isISOControl() && it !in "\t\n\r" } ||
            textFile.toByteArray(Charsets.UTF_8).size > EtaArchLink.MAX_TEXT_FILE_BYTES
        ) return null
        files += EtaAttachment.Text(checkNotNull(textName), textFile)
    }
    return EtaArchRequest(id, cli, prompt.trim(), files, EtaConsoleSettings(reasoning = reasoning))
}

private fun etaArchAttachmentName(name: String?) = !name.isNullOrBlank() && name.length <= 96 && name != "." && name != ".." &&
    name.none { it == '/' || it == '\\' || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }

internal sealed interface EtaArchEvent {
    data object Started : EtaArchEvent
    data class Text(val delta: String) : EtaArchEvent
    data class Done(val answer: String) : EtaArchEvent
    data class Failed(val reason: String) : EtaArchEvent
    data object Stopped : EtaArchEvent
}

internal class EtaArchRuns(
    private val scope: CoroutineScope,
    private val archReady: () -> Boolean,
    private val runAgent: suspend (EtaArchRequest, suspend (String) -> Unit) -> String,
) {
    private data class Active(val owner: Any, val requestId: String, val job: Job)

    private var active: Active? = null

    fun start(owner: Any, request: EtaArchRequest, send: (EtaArchEvent) -> Unit) {
        if (active != null) {
            send(EtaArchEvent.Failed("busy"))
            return
        }
        if (!archReady()) {
            send(EtaArchEvent.Failed("arch_stopped"))
            return
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val current = active ?: return@launch
            var emitted = 0
            var end: EtaArchEvent = EtaArchEvent.Stopped
            try {
                send(EtaArchEvent.Started)
                val response = runAgent(request) { delta ->
                    ensureActive()
                    val portion = delta.etaTextPrefix((EtaArchLink.MAX_REPLY - emitted).coerceAtLeast(0))
                    if (portion.isNotEmpty()) {
                        emitted += portion.length
                        send(EtaArchEvent.Text(portion))
                    }
                }
                ensureActive()
                end = EtaArchEvent.Done(response.etaTextPrefix(EtaArchLink.MAX_REPLY))
            } catch (_: CancellationException) {
                end = EtaArchEvent.Stopped
            } catch (failure: EtaLocalCodexFailure) {
                end = EtaArchEvent.Failed(failure.reason)
            } catch (_: Exception) {
                end = EtaArchEvent.Failed("run_failed")
            } finally {
                if (active === current) {
                    active = null
                    send(end)
                }
            }
        }
        val running = Active(owner, request.id, job)
        active = running
        job.invokeOnCompletion { cause ->
            if (cause is CancellationException) scope.launch {
                if (active === running) {
                    active = null
                    send(EtaArchEvent.Stopped)
                }
            }
        }
        job.start()
    }

    fun stop(owner: Any, requestId: String): Boolean {
        val current = active?.takeIf { it.owner == owner && it.requestId == requestId } ?: return false
        current.job.cancel()
        return true
    }

    fun close() {
        val current = active
        active = null
        current?.job?.cancel()
    }
}
