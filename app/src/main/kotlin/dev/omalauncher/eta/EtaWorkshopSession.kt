package dev.omalauncher.eta

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.lang.Lexer
import dev.omalauncher.widgets.lang.T
import java.io.File
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class EtaWorkshopMessageKind { User, Assistant, Question, Build, Failed, Stopped, Interrupted, Restored, Saved }
internal enum class EtaWorkshopStage { Starting, Generating, Checking, Repairing }

internal data class EtaWorkshopMessage(
    val kind: EtaWorkshopMessageKind, val text: String = "", val images: List<EtaWorkshopImageRef> = emptyList(),
    val projectImages: List<EtaWorkshopImageRef> = emptyList(),
)

internal data class EtaWorkshopState(
    val project: EtaWorkshopProject,
    val checked: EtaWorkshopChecked? = null,
    val stage: EtaWorkshopStage? = null,
    val draft: String = "",
    val draftError: Boolean = false,
    val previewError: String? = null,
    val publishing: Boolean = false,
    val saveError: String? = null,
    val screenshots: List<EtaAttachment.Image> = emptyList(),
    val resources: List<EtaWorkshopImage> = emptyList(),
)

internal class EtaWorkshopSession(
    private val files: EtaWorkshopFiles,
    private val scope: CoroutineScope,
) {
    private val jobs = mutableMapOf<String, Job>()
    private val draftWrites = mutableMapOf<String, Job>()
    private val editedDuringSend = mutableSetOf<String>()
    private val draftLock = Mutex()
    var projects by mutableStateOf<Map<String, EtaWorkshopState>>(emptyMap())
        private set

    fun state(id: String?) = projects[id]

    suspend fun load() {
        val loaded = withContext(Dispatchers.IO) {
            files.projects().associate { project ->
                val display = if (project.pending) project.withMessage(EtaWorkshopMessageKind.Interrupted).copy(pending = false) else project
                val draft = runCatching { files.readDraft(project.id) }
                val text = draft.getOrDefault("")
                val submitted = project.pending && project.messages.lastOrNull()?.let {
                    it.kind == EtaWorkshopMessageKind.User && it.text == text.trim()
                } == true
                display.id to EtaWorkshopState(display, draft = if (submitted) "" else text, draftError = draft.isFailure)
            }
        }
        projects = projects + loaded.filterKeys { it !in projects }
    }

    suspend fun newProject(kind: EtaWorkshopKind): EtaWorkshopProject {
        val project = withContext(Dispatchers.IO) { files.save(files.fresh(kind)) }
        update(EtaWorkshopState(project))
        return project
    }

    suspend fun importInstalled(widget: EtaWorkshopInstalled): EtaWorkshopProject {
        val project = withContext(Dispatchers.IO) { files.importInstalled(widget) }
        update(EtaWorkshopState(project))
        return project
    }

    suspend fun recordUsage(id: String, usage: EtaWorkshopUsage) = withContext(scope.coroutineContext.minusKey(Job) + NonCancellable) {
        val current = state(id)?.takeIf { it.project.pending } ?: return@withContext
        val next = current.project.copy(usage = current.project.usage + usage)
        update(current.copy(project = next))
        withContext(Dispatchers.IO) { runCatching { files.save(next) } }
        Unit
    }

    suspend fun recoverDraft(id: String): Boolean {
        val before = state(id) ?: return false
        val request = before.recoverableRequest() ?: return false
        val images = sentImages(id, request.images)
        if (images.size != request.images.size || images.sumOf { it.jpeg.size } > ETA_ATTACHMENT_IMAGE_BYTES) return false
        val assets = withContext(Dispatchers.IO) {
            request.projectImages.mapNotNull { ref ->
                runCatching { EtaWorkshopImage.imported(ref.name, files.readImage(id, ref)).withStoredRef(ref) }.getOrNull()
            }
        }
        if (assets.size != request.projectImages.size || state(id) !== before) return false
        update(before.copy(draft = request.text, screenshots = images, resources = assets), saveText = false)
        return true
    }

    fun draft(id: String, text: String) {
        state(id)?.let {
            if (it.stage != null) editedDuringSend += id
            update(it.copy(draft = text.etaTextPrefix(4096)))
        }
    }

    fun model(id: String, model: EtaWorkshopModel) = edit(id, sourceChanged = false) { project ->
        files.save(project.forModel(model))
    }

    fun previewError(id: String, diagnostic: String) {
        state(id)?.let { update(it.copy(previewError = diagnostic.etaTextPrefix(2400))) }
    }

    fun attachScreenshot(id: String, image: EtaAttachment.Image, replace: EtaAttachment.Image? = null): Boolean {
        val before = state(id)?.takeUnless { it.stage != null || it.publishing } ?: return false
        if (image.jpeg.size !in 1..ETA_WORKSHOP_IMAGE_BYTES) return false
        val index = if (replace == null) -1 else before.screenshots.indexOf(replace)
        if (replace != null && index < 0 || replace == null && before.screenshots.size >= ETA_ATTACHMENT_IMAGE_COUNT) return false
        val next = before.screenshots.toMutableList().apply { if (index >= 0) set(index, image) else add(image) }
        if (next.sumOf { it.jpeg.size } > ETA_ATTACHMENT_IMAGE_BYTES) return false
        update(before.copy(screenshots = next))
        return true
    }

    fun attachPreviewEdit(id: String, previewSource: String, image: EtaAttachment.Image): Boolean {
        if (previewSource.isBlank() || state(id)?.project?.source?.trim() != previewSource) return false
        return attachScreenshot(id, image)
    }

    fun attachAsset(id: String, image: EtaWorkshopImage): Boolean {
        val before = state(id)?.takeUnless { it.stage != null || it.publishing } ?: return false
        if (before.resources.any { it.ref.id == image.ref.id }) return true
        val saved = before.project.assets.firstOrNull { it.id == image.ref.id }
        if (saved == null && (before.project.assets + before.resources.map { it.ref }).distinctBy { it.id }.size >= ETA_WORKSHOP_ASSET_LIMIT) return false
        val resource = saved?.let(image::withStoredRef) ?: image
        update(before.copy(resources = before.resources + resource))
        return true
    }

    fun removeScreenshot(id: String, image: EtaAttachment.Image) {
        state(id)?.takeUnless { it.stage != null || it.publishing }?.let { update(it.copy(screenshots = it.screenshots - image)) }
    }

    fun removeAsset(id: String, image: EtaWorkshopImage) {
        state(id)?.takeUnless { it.stage != null || it.publishing }?.let { update(it.copy(resources = it.resources - image)) }
    }

    fun check(project: EtaWorkshopProject, source: String = project.source) = files.check(project, source)

    suspend fun sentImages(id: String, refs: List<EtaWorkshopImageRef>): List<EtaAttachment.Image> = withContext(Dispatchers.IO) {
        refs.mapNotNull { ref -> runCatching { EtaAttachment.Image(ref.name, files.readImage(id, ref)) }.getOrNull() }
    }

    fun readImage(id: String, ref: EtaWorkshopImageRef) = files.readImage(id, ref)

    fun restoreRevision(id: String, index: Int) = edit(id) { project ->
        files.restoreRevision(project, index)
    }

    fun saveCode(id: String, source: String) = edit(id) { project ->
        val checked = files.check(project, source)
        val current = files.open(id)
        check(current == null && project.source.isBlank() || current != null && current.source == project.source &&
            current.publishedSha == project.publishedSha && current.revisions == project.revisions) {
            "The project changed. Reopen it before editing."
        }
        files.save(project.revised(checked).copy(pending = false).withMessage(EtaWorkshopMessageKind.Saved))
    }

    private fun edit(id: String, sourceChanged: Boolean = true, apply: (EtaWorkshopProject) -> EtaWorkshopProject): Job? {
        val before = state(id)?.takeUnless { it.stage != null || it.publishing } ?: return null
        update(before.copy(publishing = true, saveError = null))
        return scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { apply(before.project) } }
            val current = state(id) ?: before
            update(result.fold(
                onSuccess = { saved ->
                    if (sourceChanged) current.copy(project = saved, checked = null, previewError = null, publishing = false)
                    else current.copy(project = saved, publishing = false)
                },
                onFailure = { current.copy(saveError = it.message.orEmpty().take(500), publishing = false) },
            ))
        }
    }

    suspend fun sample(kind: EtaWorkshopKind, open: (String) -> java.io.InputStream): EtaWorkshopProject {
        val new = withContext(Dispatchers.IO) {
            val empty = files.fresh(kind)
            files.save(empty.revised(files.check(empty, etaWorkshopSample(kind, open))))
        }
        update(EtaWorkshopState(new))
        return new
    }

    fun preflight(project: EtaWorkshopProject, candidate: EtaWorkshopChecked) {
        files.checkUpdate(project, candidate)
    }

    suspend fun remix(origin: EtaWorkshopProject): EtaWorkshopProject {
        val new = withContext(Dispatchers.IO) {
            val copy = files.fresh(origin.kind).copy(assets = origin.assets)
            val checked = files.check(origin)
            val source = etaWorkshopRemixTitle(checked.source, copy.id.take(4))
            for (ref in copy.assets) {
                val image = EtaWorkshopImage.imported(ref.name, files.readImage(origin.id, ref))
                files.writeImage(copy.id, image)
            }
            files.save(copy.revised(files.check(copy, source)))
        }
        update(EtaWorkshopState(new))
        return new
    }

    fun stop(id: String) { jobs[id]?.cancel() }

    fun send(
        id: String, model: EtaWorkshopModel, request: String,
        start: ((EtaRunStopCause) -> Unit) -> EtaRunLease?,
        redact: (String) -> String = { it },
        respond: suspend (EtaWorkshopProject, String?, suspend (EtaWorkshopStage) -> Unit) -> EtaWorkshopReply,
    ): Job? {
        val before = state(id)?.takeUnless { it.stage != null || it.publishing } ?: return null
        val text = request.trim().etaTextPrefix(4096).takeIf { it.isNotBlank() } ?: return null
        if (before.draft.isNotBlank() && before.draft.trim() != text) return null
        val screenshots = before.screenshots.map { EtaWorkshopImage.imported(it.name, it.jpeg) }
        val outgoing = before.project.forModel(model).withMessage(EtaWorkshopMessageKind.User, text, screenshots.map { it.ref }, before.resources.map { it.ref })
            .copy(pending = true, assets = (before.project.assets + before.resources.map { it.ref }).distinctBy { it.id })
        var stopCause: EtaRunStopCause? = null
        val lease = start { cause -> stopCause = cause; stop(id) }
        if (lease == null) {
            update(before.copy(project = before.project.withMessage(EtaWorkshopMessageKind.Failed), draft = text))
            return null
        }
        update(before.copy(project = outgoing, saveError = null, stage = EtaWorkshopStage.Starting, draft = "",
            screenshots = emptyList(), resources = emptyList()), saveText = false)
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var settled = outgoing
            var checked = before.checked
            var outcome = EtaRunOutcome.Failed
            var checkpoint = false
            try {
                withContext(Dispatchers.IO) {
                    (screenshots + before.resources).forEach { files.writeImage(id, it) }
                    files.save(outgoing)
                }
                checkpoint = true
                if (state(id)?.draft.isNullOrEmpty()) {
                    persistDraft(id, "")
                    draftWrites[id]?.join()
                }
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
                        settled = outgoing.revised(checked)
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
                    val final = if (checkpoint) settled.copy(pending = false, usage = (state(id) ?: before).project.usage)
                        else before.project.withMessage(settled.messages.lastOrNull()?.kind?.takeIf {
                            it in setOf(EtaWorkshopMessageKind.Failed, EtaWorkshopMessageKind.Stopped, EtaWorkshopMessageKind.Interrupted)
                        } ?: EtaWorkshopMessageKind.Failed)
                    val persisted = withContext(Dispatchers.IO) { runCatching { files.save(final) }.isSuccess }
                    val current = state(id) ?: before
                    if (!persisted) {
                        outcome = EtaRunOutcome.Failed
                        checked = before.checked
                    }
                    val restore = !editedDuringSend.remove(id) && (!checkpoint || !persisted || outcome == EtaRunOutcome.Failed)
                    update(current.copy(project = if (persisted) final else before.project.copy(usage = current.project.usage)
                        .withMessage(EtaWorkshopMessageKind.Failed),
                        checked = checked, stage = null, draft = if (restore) text else current.draft,
                        resources = if (restore) before.resources else current.resources,
                        screenshots = if (restore) before.screenshots else current.screenshots,
                        previewError = if (checked != null && checked.sha != before.checked?.sha && final.source != before.project.source &&
                            persisted) null else current.previewError), saveText = !checkpoint || !persisted)
                    jobs.remove(id)
                    lease.finish(outcome)
                    draftWrites[id]?.join()
                }
            }
        }
        if (job.isActive) jobs[id] = job
        return job
    }

    fun publish(id: String, reviewedSha: String, placement: EtaWorkshopPlacement? = null) {
        val before = state(id)?.takeUnless { it.stage != null || it.publishing || it.previewError != null } ?: return
        update(before.copy(publishing = true, saveError = null))
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stored = requireNotNull(files.open(id)) { "The workshop project was not saved." }
                    require(stored.source == before.project.source && stored.fileName == before.project.fileName &&
                        stored.publishedSha == before.project.publishedSha && stored.assets == before.project.assets) {
                        "The workshop project changed. Open the preview again."
                    }
                    val checked = files.check(stored)
                    require(checked.sha == reviewedSha) { "The code changed. Open the new preview first." }
                    if (stored.installed?.original != checked.installSource) etaWorkshopProbe(checked).requirePassed()
                    if (stored.kind == EtaWorkshopKind.Widget) requireNotNull(placement).publish(files, stored, reviewedSha)
                    else files.publish(stored, reviewedSha)
                }
            }
            val current = state(id) ?: before
            val published = result.getOrNull()
            update(current.copy(publishing = false, saveError = result.exceptionOrNull()?.message?.take(500),
                project = if (published != null) current.project.copy(publishedSha = published.publishedSha) else current.project))
        }
    }

    private fun update(state: EtaWorkshopState, saveText: Boolean = true) {
        val id = state.project.id
        val previous = projects[id]
        projects = mapOf(id to state) + (projects - id)
        if (saveText && previous != null && previous.draft != state.draft) persistDraft(id, state.draft)
    }

    private fun persistDraft(id: String, text: String) {
        draftWrites.remove(id)?.cancel()
        draftWrites[id] = scope.launch {
            val failed = try {
                withContext(Dispatchers.IO) {
                    draftLock.withLock {
                        ensureActive()
                        files.writeDraft(id, text)
                    }
                }
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                true
            }
            draftWrites.remove(id)
            val latest = state(id) ?: return@launch
            if (latest.draftError != failed && latest.draft == text) update(latest.copy(draftError = failed))
        }
    }
}

internal fun EtaWorkshopState.recoverableRequest(): EtaWorkshopMessage? {
    if (draft.isNotBlank() || stage != null || publishing || screenshots.isNotEmpty() || resources.isNotEmpty() ||
        project.model == null || project.pending) return null
    val messages = project.messages
    if (messages.lastOrNull()?.kind !in setOf(EtaWorkshopMessageKind.Interrupted, EtaWorkshopMessageKind.Stopped,
            EtaWorkshopMessageKind.Failed)) return null
    val index = messages.lastIndex - 1
    return messages.getOrNull(index)?.takeIf {
        index >= project.contextStart && it.kind == EtaWorkshopMessageKind.User && it.text.isNotBlank() &&
            project.assets.containsAll(it.projectImages)
    }
}

internal fun EtaWorkshopProject.withMessage(
    kind: EtaWorkshopMessageKind, text: String = "", images: List<EtaWorkshopImageRef> = emptyList(),
    projectImages: List<EtaWorkshopImageRef> = emptyList(),
): EtaWorkshopProject {
    val capacity = if (kind == EtaWorkshopMessageKind.User) ETA_WORKSHOP_MESSAGE_LIMIT - 1 else ETA_WORKSHOP_MESSAGE_LIMIT
    val retained = messages.takeLast(capacity - 1)
    return copy(messages = retained + EtaWorkshopMessage(kind, text.etaTextPrefix(4096), images, projectImages),
        contextStart = (contextStart - (messages.size - retained.size)).coerceAtLeast(0))
}

private fun etaWorkshopRemixTitle(source: String, suffix: String): String {
    val title = Lexer(source).run().getOrNull(1)?.takeIf { it.type == T.Str && it.text.endsWith('"') } ?: return source
    val renamed = source.replaceRange(title.pos, title.pos + title.text.length, title.text.dropLast(1) + " · $suffix\"")
    return renamed.takeIf { it.toByteArray().size <= ETA_WORKSHOP_SOURCE_LIMIT } ?: source
}

internal object EtaWorkshopSessions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var runtime: WeakReference<Runtime>? = null
    private var session: EtaWorkshopSession? = null

    fun open(context: Context, runtime: Runtime): EtaWorkshopSession {
        if (this.runtime?.get() !== runtime) {
            val media = EtaChatStore(context.applicationContext, null).privateFiles(ETA_WORKSHOP_MEDIA)
            session = EtaWorkshopSession(EtaWorkshopFiles(File(context.filesDir, ETA_WORKSHOP_DIR), runtime.widgets.dir, media), scope)
            this.runtime = WeakReference(runtime)
        }
        return checkNotNull(session)
    }
}
