package dev.omalauncher.eta

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.Runtime
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class EtaWorkshopMessageKind { User, Assistant, Question, Build, Failed, Stopped, Interrupted }
internal enum class EtaWorkshopStage { Starting, Generating, Checking, Repairing }

internal data class EtaWorkshopMessage(val kind: EtaWorkshopMessageKind, val text: String = "")

internal data class EtaWorkshopState(
    val project: EtaWorkshopProject,
    val checked: EtaWorkshopChecked? = null,
    val stage: EtaWorkshopStage? = null,
    val draft: String = "",
    val previewError: String? = null,
    val publishing: Boolean = false,
)

internal class EtaWorkshopSession(
    private val files: EtaWorkshopFiles,
    private val scope: CoroutineScope,
) {
    private val jobs = mutableMapOf<String, Job>()
    var projects by mutableStateOf<Map<String, EtaWorkshopState>>(emptyMap())
        private set

    fun state(id: String?) = projects[id]

    suspend fun load() {
        val disk = withContext(Dispatchers.IO) { files.projects() }
        val loaded = disk.associate { project ->
            val display = if (project.pending) project.withMessage(EtaWorkshopMessageKind.Interrupted).copy(pending = false) else project
            display.id to EtaWorkshopState(display)
        }
        projects = projects + loaded.filterKeys { it !in projects }
    }

    fun newProject(kind: EtaWorkshopKind): EtaWorkshopProject = files.fresh(kind).also { update(EtaWorkshopState(it)) }

    fun draft(id: String, text: String) {
        state(id)?.let { update(it.copy(draft = text.etaTextPrefix(4096))) }
    }

    fun model(id: String, model: EtaWorkshopModel) {
        state(id)?.takeUnless { it.stage != null || it.publishing }?.let { update(it.copy(project = it.project.copy(model = model))) }
    }

    fun previewError(id: String, diagnostic: String) {
        state(id)?.let { update(it.copy(previewError = diagnostic.etaTextPrefix(2400))) }
    }

    fun stop(id: String) { jobs[id]?.cancel() }

    fun send(
        id: String, model: EtaWorkshopModel, request: String,
        start: ((EtaRunStopCause) -> Unit) -> EtaRunLease?,
        redact: (String) -> String = { it },
        respond: suspend (EtaWorkshopProject, String?, suspend (EtaWorkshopStage) -> Unit) -> EtaWorkshopReply,
    ): Job? {
        val before = state(id)?.takeUnless { it.stage != null || it.publishing } ?: return null
        if (before.project.messages.size > ETA_WORKSHOP_MESSAGE_LIMIT - 2) return null
        val text = request.trim().etaTextPrefix(4096).takeIf { it.isNotBlank() } ?: return null
        val outgoing = before.project.withMessage(EtaWorkshopMessageKind.User, text).copy(model = model, pending = true)
        var stopCause: EtaRunStopCause? = null
        val lease = start { cause -> stopCause = cause; stop(id) }
        if (lease == null) {
            update(before.copy(project = before.project.withMessage(EtaWorkshopMessageKind.Failed), draft = text))
            return null
        }
        update(before.copy(project = outgoing, stage = EtaWorkshopStage.Starting, draft = ""))
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var settled = outgoing
            var checked = before.checked
            var outcome = EtaRunOutcome.Failed
            try {
                withContext(Dispatchers.IO) { files.save(outgoing) }
                if (withTimeoutOrNull(7_500L) { lease.awaitStarted() } != true) {
                    stopCause = EtaRunStopCause.PromotionFailed
                    throw CancellationException()
                }
                val reply = respond(outgoing, before.previewError) { stage ->
                    withContext(scope.coroutineContext.minusKey(Job)) {
                        state(id)?.let { update(it.copy(stage = stage)) }
                    }
                }
                ensureActive()
                when (reply) {
                    is EtaWorkshopReply.Question -> {
                        settled = outgoing.withMessage(EtaWorkshopMessageKind.Question, redact(reply.text))
                        outcome = EtaRunOutcome.NeedsInput
                    }
                    is EtaWorkshopReply.Answer -> {
                        settled = outgoing.withMessage(EtaWorkshopMessageKind.Assistant, redact(reply.text))
                        outcome = EtaRunOutcome.Completed
                    }
                    is EtaWorkshopReply.Build -> {
                        checked = reply.checked
                        settled = outgoing.copy(source = checked.source, title = checked.program.name)
                            .withMessage(EtaWorkshopMessageKind.Build, redact(reply.text))
                        outcome = EtaRunOutcome.Completed
                    }
                }
            } catch (_: CancellationException) {
                val (kind, result) = when (stopCause) {
                    EtaRunStopCause.PromotionFailed -> EtaWorkshopMessageKind.Failed to EtaRunOutcome.Failed
                    EtaRunStopCause.ServiceEnded -> EtaWorkshopMessageKind.Interrupted to EtaRunOutcome.Paused
                    null, EtaRunStopCause.UserStop -> EtaWorkshopMessageKind.Stopped to EtaRunOutcome.Stopped
                }
                settled = outgoing.withMessage(kind)
                outcome = result
            } catch (e: Exception) {
                val detail = if (e is IllegalArgumentException || e is IllegalStateException) redact(e.message.orEmpty()) else ""
                settled = outgoing.withMessage(EtaWorkshopMessageKind.Failed, detail)
            } finally {
                withContext(NonCancellable) {
                    val final = settled.copy(pending = false)
                    val persisted = withContext(Dispatchers.IO) { runCatching { files.save(final) }.isSuccess }
                    val current = state(id) ?: before
                    if (!persisted) {
                        outcome = EtaRunOutcome.Failed
                        checked = before.checked
                    }
                    update(current.copy(project = if (persisted) final else outgoing.copy(pending = false)
                        .withMessage(EtaWorkshopMessageKind.Failed), checked = checked, stage = null,
                        previewError = if (checked != null && checked.sha != before.checked?.sha && final.source != before.project.source &&
                            persisted) null else current.previewError))
                    jobs.remove(id)
                    lease.finish(outcome)
                }
            }
        }
        if (job.isActive) jobs[id] = job
        return job
    }

    fun publish(id: String, reviewedSha: String) {
        val before = state(id)?.takeUnless { it.stage != null || it.publishing || it.previewError != null } ?: return
        update(before.copy(publishing = true))
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stored = requireNotNull(files.open(id)) { "The workshop project was not saved." }
                    require(stored.source == before.project.source) { "The workshop project changed. Open the preview again." }
                    files.publish(stored, reviewedSha)
                }
            }
            val current = state(id) ?: before
            val published = result.getOrNull()
            update(current.copy(publishing = false, project = if (published != null)
                current.project.copy(publishedSha = published.publishedSha) else current.project.withMessage(EtaWorkshopMessageKind.Failed,
                    result.exceptionOrNull()?.message.orEmpty())))
        }
    }

    private fun update(state: EtaWorkshopState) {
        projects = mapOf(state.project.id to state) + (projects - state.project.id)
    }
}

private fun EtaWorkshopProject.withMessage(kind: EtaWorkshopMessageKind, text: String = "") =
    if (messages.size >= ETA_WORKSHOP_MESSAGE_LIMIT) this else copy(messages = messages + EtaWorkshopMessage(kind, text.etaTextPrefix(4096)))

internal object EtaWorkshopSessions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var runtime: Runtime? = null
    private var session: EtaWorkshopSession? = null

    fun open(context: Context, runtime: Runtime): EtaWorkshopSession {
        if (this.runtime !== runtime) {
            this.runtime = runtime
            session = EtaWorkshopSession(EtaWorkshopFiles(File(context.filesDir, "eta-workshop"), runtime.widgets.dir), scope)
        }
        return checkNotNull(session)
    }
}
