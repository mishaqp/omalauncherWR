package dev.omalauncher.eta

import android.content.ActivityNotFoundException
import android.graphics.Rect
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.home.OwlAppWindow
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.render.WidgetContent
import dev.omalauncher.widgets.runtime.WidgetInstance
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun EtaWorkshopScreen(
    runtime: Runtime, chat: EtaChatModel, projectRoute: String, onRoute: (String) -> Unit, onClose: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val colors = etaUi
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val session = remember(runtime) { EtaWorkshopSessions.open(context, runtime) }
    val runner = remember(runtime, chat) { EtaWorkshopRunner(context, runtime, chat) }
    var loaded by remember { mutableStateOf(false) }
    var choosing by remember(projectRoute) { mutableStateOf(false) }
    var pendingSend by remember(projectRoute) { mutableStateOf(false) }
    var preview by remember(projectRoute) { mutableStateOf(false) }
    var focusEditDraft by remember(projectRoute) { mutableStateOf(false) }
    val editRequester = remember(projectRoute) { FocusRequester() }
    var validation by remember(projectRoute) { mutableStateOf<Int?>(null) }
    var mediaPicker by remember(projectRoute) { mutableStateOf(false) }
    var restoring by remember(projectRoute) { mutableStateOf(false) }
    var importing by remember(projectRoute) { mutableStateOf(false) }
    val state = session.state(projectRoute)
    val project = state?.project
    val checked by key(project?.id, project?.source, project?.assets) {
        produceState(state?.checked, state?.checked) {
            value = state?.checked ?: project?.takeIf { it.source.isNotBlank() }?.let { row ->
                withContext(Dispatchers.IO) { runCatching { session.check(row) }.getOrNull() }
            }
        }
    }
    fun importImage(uri: Uri?, resource: Boolean) {
        val id = project?.id ?: return
        if (uri == null) return
        importing = true
        validation = null
        scope.launch {
            try {
                val accepted = if (resource) session.attachAsset(id, loadEtaWorkshopAsset(context, uri))
                else {
                    val image = loadEtaAttachment(context, uri) as? EtaAttachment.Image
                    if (image == null) { validation = R.string.eta_chat_attach_unsupported; return@launch }
                    session.attachScreenshot(id, image)
                }
                if (!accepted) validation = R.string.eta_chat_attach_limit
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                validation = R.string.eta_chat_attach_unreadable
            } finally { importing = false }
        }
    }
    val screenshot = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { importImage(it, false) }
    val asset = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { importImage(it, true) }
    LaunchedEffect(projectRoute) {
        if (!loaded || projectRoute.isEmpty()) session.load()
        loaded = true
        if (projectRoute.isEmpty()) {
            val recent = session.projects.values
            onRoute((recent.firstOrNull { it.stage != null } ?: recent.firstOrNull())?.project?.id ?: PROJECT_LIST)
        }
    }
    fun closeKeyboard() {
        focus.clearFocus(force = true)
        keyboard?.hide()
    }
    fun send(current: EtaWorkshopState) {
        if (current.draft.isBlank()) return
        val model = current.project.model
        if (model == null || model is EtaWorkshopModel.Api && chat.profiles.none { it.conversationKey == model.key }) {
            closeKeyboard()
            pendingSend = model == null
            choosing = true
            return
        }
        if (chat.credentials.any { it.hasSecretIn(current.draft) }) {
            validation = R.string.eta_chat_key_in_message
            return
        }
        if (current.screenshots.isNotEmpty() && (model is EtaWorkshopModel.Console && model.imageInput == false ||
                model is EtaWorkshopModel.Api && chat.profiles.firstOrNull { it.conversationKey == model.key }?.provider == EtaProviderId.DEEPSEEK)) {
            validation = R.string.eta_chat_image_rejected
            return
        }
        validation = null
        closeKeyboard()
        val id = current.project.id
        val credentials = chat.credentials
        session.send(id, model, current.draft, start = { stop ->
            EtaRunService.start(context, EtaLaunchContext.Settings, id, workshop = true, onStop = stop)
        }, redact = { a -> credentials.fold(a) { value, profile -> profile.redact(value) } }) { snapshot, diagnostic, stage ->
            runner.generate(model, snapshot, diagnostic, session, stage)
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val editorKeyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(focusEditDraft, preview, project?.id) {
            if (focusEditDraft && !preview && project != null) {
                withFrameNanos { }
                editRequester.requestFocus()
                editorKeyboard?.show()
                focusEditDraft = false
            }
        }
        Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (project != null) EtaIconButton(EtaIcon.Menu, stringResource(R.string.eta_workshop_projects), onClick = {
                    closeKeyboard()
                    choosing = false
                    onRoute(PROJECT_LIST)
                })
                EtaText(project?.displayTitle()?.takeIf(String::isNotBlank) ?: stringResource(R.string.eta_workshop_title),
                    Modifier.weight(1f).padding(start = if (project != null) 4.dp else 12.dp), size = 17, strong = true, maxLines = 1)
                if (project?.revisions?.isNotEmpty() == true) {
                    EtaIconButton(EtaIcon.Clock, stringResource(R.string.eta_workshop_restore), enabled = state.stage == null && !state.publishing) {
                        closeKeyboard()
                        restoring = true
                    }
                }
                EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_back), onClick = {
                    closeKeyboard()
                    onClose()
                })
            }
            if (state == null || project == null) {
                if (loaded) EtaWorkshopProjects(session.projects.values.toList(), onOpen = onRoute) { kind ->
                    onRoute(session.newProject(kind).id)
                }
            } else {
                val busy = state.stage != null || state.publishing || importing
                val historyFull = project.messages.size > ETA_WORKSHOP_MESSAGE_LIMIT - 2
                val model = project.model
                val banner = model?.label ?: stringResource(R.string.eta_chat_select_model)
                val effort = when (model) {
                    is EtaWorkshopModel.Api -> model.effort?.let { stringResource(it.label()) }
                    is EtaWorkshopModel.Console -> model.settings.reasoning?.let { etaWorkshopReasoningLabel(it, it) }
                    null -> null
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = !busy) { closeKeyboard(); choosing = true }
                    .heightIn(min = 45.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    EtaMark(EtaIcon.Chat, colors.secondary, Modifier.size(16.dp))
                    EtaText(banner, Modifier.weight(1f, fill = false), size = 14, maxLines = 1)
                    if (effort != null) EtaText(effort, color = colors.secondary, size = 12, maxLines = 1)
                    EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(11.dp))
                }
                EtaWorkshopTimeline(state, checked, session, Modifier.weight(1f), onPreview = { closeKeyboard(); preview = true })
                validation?.let {
                    EtaText(stringResource(it), Modifier.padding(horizontal = 14.dp), size = 13, color = colors.danger)
                }
                if (historyFull) EtaText(stringResource(R.string.eta_chat_history_full), Modifier.padding(horizontal = 14.dp), size = 13,
                    color = colors.secondary)
                if (importing) EtaText(stringResource(R.string.eta_chat_attach_importing), Modifier.padding(horizontal = 14.dp), size = 13,
                    color = colors.secondary)
                if (state.screenshots.isNotEmpty()) {
                    fun edit(image: EtaAttachment.Image, cancellationError: Int, editImage: suspend () -> EtaAttachment.Image): Int? {
                        if (busy) return cancellationError
                        importing = true
                        scope.launch {
                            try { session.attachScreenshot(project.id, editImage(), replace = image) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { validation = cancellationError }
                            finally { importing = false }
                        }
                        return null
                    }
                    EtaAttachmentTray(state.screenshots, !busy, onRemove = { item ->
                        (item as? EtaAttachment.Image)?.let { session.removeScreenshot(project.id, it) }
                    }, onCrop = { image, region -> edit(image, R.string.eta_crop_failed) { cropEtaImage(image, region) } },
                        onMark = { image, strokes -> edit(image, R.string.eta_crop_failed) { annotateEtaImage(image, strokes) } })
                }
                if (state.resources.isNotEmpty()) {
                    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(state.resources) { image ->
                            Row(Modifier.clip(RoundedCornerShape(10.dp)).background(colors.raised).padding(start = 9.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                EtaMark(EtaIcon.Frame, colors.secondary, Modifier.size(16.dp))
                                EtaText(image.ref.name, Modifier.widthIn(max = 145.dp).padding(start = 4.dp), size = 12, maxLines = 1)
                                EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_attach_remove, image.ref.name), enabled = !busy) {
                                    session.removeAsset(project.id, image)
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(start = 3.dp, end = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    EtaIconButton(EtaIcon.Plus, stringResource(R.string.eta_chat_attach), enabled = !busy && !historyFull) {
                        closeKeyboard()
                        mediaPicker = true
                    }
                    EtaField(state.draft, { validation = null; session.draft(project.id, it) }, stringResource(R.string.eta_workshop_prompt),
                        Modifier.weight(1f).focusRequester(editRequester), enabled = !busy && !historyFull, multiline = true)
                    if (state.stage != null) {
                        EtaIconButton(EtaIcon.Stop, stringResource(R.string.eta_run_stop), primary = true) { session.stop(project.id) }
                    } else {
                        EtaIconButton(EtaIcon.Send, stringResource(R.string.voice_send), enabled = !busy && !historyFull && state.draft.isNotBlank(),
                            primary = true) { send(state) }
                    }
                }
            }
        }
        if (mediaPicker && state != null && project != null) {
            fun pick(resource: Boolean) {
                mediaPicker = false
                try { (if (resource) asset else screenshot).launch(arrayOf("image/*")) }
                catch (_: ActivityNotFoundException) { validation = R.string.eta_chat_attach_picker_unavailable }
            }
            EtaMobileSheet(stringResource(R.string.eta_chat_attach), onClose = { mediaPicker = false }) {
                Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EtaActionRow(stringResource(R.string.eta_workshop_attach_screenshot), EtaIcon.Chat,
                        enabled = state.screenshots.size < ETA_ATTACHMENT_IMAGE_COUNT) { pick(false) }
                    EtaActionRow(stringResource(R.string.eta_workshop_attach_asset), EtaIcon.Frame,
                        enabled = state.resources.size + project.assets.size < ETA_WORKSHOP_ASSET_LIMIT) { pick(true) }
                }
            }
        }
        if (restoring && project != null) {
            EtaMobileSheet(stringResource(R.string.eta_workshop_restore), onClose = { restoring = false }) {
                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    EtaText(stringResource(R.string.eta_workshop_restore_note), color = colors.secondary, size = 14)
                    EtaPill(stringResource(R.string.eta_workshop_restore), primary = true, modifier = Modifier.fillMaxWidth()) {
                        restoring = false
                        session.restorePrevious(project.id)
                    }
                }
            }
        }
        if (choosing && project != null) EtaWorkshopModelPicker(chat, runner, project.model, { choosing = false; pendingSend = false }) {
            session.model(project.id, it)
            choosing = false
            if (pendingSend) {
                pendingSend = false
                session.state(project.id)?.let(::send)
            }
        }
        if (preview && project != null && checked != null) {
            val candidate = checkNotNull(checked)
            EtaWorkshopPreview(runtime, project, candidate, state.publishing, state.previewError, { preview = false },
                { session.previewError(project.id, it) }, onEdit = { image ->
                    when {
                        session.state(project.id)?.project?.source?.trim() != candidate.source -> R.string.eta_chat_capture_unavailable
                        !session.attachPreviewEdit(project.id, candidate.source, image) -> R.string.eta_chat_attach_limit
                        else -> {
                            validation = null
                            focusEditDraft = true
                            preview = false
                            null
                        }
                    }
                }, onPublish = { hash ->
                    session.publish(project.id, hash)
                    preview = false
                })
        }
    }
}

private const val PROJECT_LIST = "projects"

private fun EtaWorkshopProject.displayTitle() = title.ifBlank {
    messages.firstOrNull { it.kind == EtaWorkshopMessageKind.User }?.text?.take(90).orEmpty()
}

@Composable
private fun EtaWorkshopProjects(states: List<EtaWorkshopState>, onOpen: (String) -> Unit, onNew: (EtaWorkshopKind) -> Unit) {
    val colors = etaUi
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            EtaText(stringResource(R.string.eta_workshop_new), size = 14, strong = true)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (kind in EtaWorkshopKind.entries) {
                    EtaPill(stringResource(kind.label()), modifier = Modifier.weight(1f)) { onNew(kind) }
                }
            }
        }
        if (states.isNotEmpty()) item {
            EtaText(stringResource(R.string.eta_workshop_projects), Modifier.padding(top = 10.dp), color = colors.secondary, size = 13)
        }
        items(states, key = { it.project.id }) { state ->
            val stage = state.stage
            val note = when {
                stage != null -> stringResource(stage.label())
                state.project.messages.lastOrNull()?.kind == EtaWorkshopMessageKind.Question -> stringResource(R.string.eta_chat_status_wait)
                else -> stringResource(state.project.kind.label())
            }
            EtaActionRow(state.project.displayTitle().ifBlank { stringResource(state.project.kind.label()) }, EtaIcon.Chat, detail = note) {
                onOpen(state.project.id)
            }
        }
    }
}

@Composable
private fun EtaWorkshopTimeline(
    state: EtaWorkshopState, checked: EtaWorkshopChecked?, session: EtaWorkshopSession, modifier: Modifier, onPreview: () -> Unit,
) {
    val colors = etaUi
    val rows = state.project.messages
    val scrolling = rememberLazyListState()
    LaunchedEffect(state.project.id, rows.size, state.stage, checked?.sha) {
        val count = scrolling.layoutInfo.totalItemsCount
        if (count > 0) scrolling.scrollToItem(count - 1)
    }
    LazyColumn(modifier.fillMaxWidth(), state = scrolling, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (rows.isEmpty() && checked == null) item {
            EtaText(stringResource(state.project.kind.label()), color = colors.secondary, size = 13)
        }
        items(rows) { row ->
            when (row.kind) {
                EtaWorkshopMessageKind.User -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    Column(Modifier.fillMaxWidth(.88f).clip(RoundedCornerShape(14.dp)).background(colors.raised)
                        .padding(horizontal = 11.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        EtaText(row.text, size = 15)
                        if (row.images.isNotEmpty()) {
                            val images by produceState(emptyList<EtaAttachment.Image>(), state.project.id, row.images) {
                                value = session.sentImages(state.project.id, row.images)
                            }
                            EtaSentAttachments(row.images.map { it.name }, images, row.images.map { it.name },
                                onReattach = if (state.stage == null) ({ image -> session.attachScreenshot(state.project.id, image) }) else null)
                        }
                        if (row.projectImages.isNotEmpty()) {
                            EtaText(stringResource(R.string.eta_workshop_attach_asset), size = 12, color = colors.secondary)
                            EtaSentAttachments(row.projectImages.map { it.name }, imageNames = row.projectImages.map { it.name })
                        }
                    }
                }
                EtaWorkshopMessageKind.Failed -> {
                    EtaText(stringResource(R.string.eta_run_failed), size = 13, color = colors.danger)
                    if (row.text.isNotBlank()) EtaText(row.text, size = 13, color = colors.secondary)
                }
                EtaWorkshopMessageKind.Stopped -> EtaText(stringResource(R.string.eta_chat_cancelled), size = 13, color = colors.secondary)
                EtaWorkshopMessageKind.Interrupted -> EtaText(stringResource(R.string.eta_run_interrupted), size = 13, color = colors.secondary)
                EtaWorkshopMessageKind.Restored -> EtaText(stringResource(R.string.eta_workshop_restored), size = 13, color = colors.secondary)
                else -> {
                    if (row.kind == EtaWorkshopMessageKind.Question) {
                        EtaText(stringResource(R.string.eta_chat_status_wait), size = 13, color = colors.secondary)
                    }
                    if (row.text.isNotBlank()) EtaMarkdown(row.text)
                    else if (row.kind == EtaWorkshopMessageKind.Build) EtaText(stringResource(R.string.eta_chat_status_ready), size = 14)
                }
            }
        }
        state.stage?.let { stage -> item {
            EtaText(stringResource(stage.label()), size = 13, color = colors.secondary)
        } }
        if (checked != null && state.stage == null) item {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                EtaText(stringResource(R.string.eta_workshop_checked, checked.program.level), size = 12, color = colors.secondary)
                for (warning in checked.program.warnings.take(3)) EtaText(warning, size = 12, color = colors.secondary, maxLines = 2)
                if (state.project.publishedSha == checked.sha) {
                    EtaText(stringResource(R.string.eta_workshop_added), size = 13, color = colors.success)
                }
                EtaPill(stringResource(R.string.eta_workshop_preview), enabled = !state.publishing, icon = EtaIcon.Frame,
                    onClick = onPreview)
            }
        }
    }
}

private fun EtaWorkshopKind.label() = if (this == EtaWorkshopKind.Program) R.string.eta_workshop_program else R.string.eta_workshop_game

private fun EtaWorkshopStage.label() = when (this) {
    EtaWorkshopStage.Starting, EtaWorkshopStage.Generating -> R.string.eta_run_active
    EtaWorkshopStage.Checking -> R.string.settings_checking
    EtaWorkshopStage.Repairing -> R.string.eta_workshop_repair
}

@Composable
private fun EtaWorkshopPreview(
    runtime: Runtime, project: EtaWorkshopProject, candidate: EtaWorkshopChecked,
    saving: Boolean, knownError: String?, onClose: () -> Unit, onDiagnostic: (String) -> Unit,
    onEdit: (EtaAttachment.Image) -> Int?, onPublish: (String) -> Unit,
) {
    val colors = etaUi
    val scope = rememberCoroutineScope()
    var error by remember(candidate.sha) { mutableStateOf(knownError) }
    var ready by remember(candidate.sha) { mutableStateOf(false) }
    var previewBounds by remember(candidate.sha) { mutableStateOf<Rect?>(null) }
    var capturing by remember(candidate.sha) { mutableStateOf(false) }
    var captureError by remember(candidate.sha) { mutableStateOf<Int?>(null) }
    var editFrame by remember(candidate.sha) { mutableStateOf<ImageBitmap?>(null) }
    val dismiss by rememberUpdatedState { if (!saving) onClose() }
    val report by rememberUpdatedState(onDiagnostic)
    val instance = remember(runtime, project.id, candidate.sha) {
        runtime.widgets.workshopPreview(candidate.program, { error = it; report(it.take(2400)) }, { dismiss() })
    }
    DisposableEffect(instance) {
        instance.start(scope) { true }
        onDispose { instance.stop().invoke() }
    }
    LaunchedEffect(instance) {
        snapshotFlow { previewBounds != null }.first { it }
        withTimeoutOrNull(1200) { snapshotFlow { instance.loaded() }.first { it } }
        withFrameNanos { }
        ready = true
    }
    Dialog(onDismissRequest = { if (!saving) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                EtaText(stringResource(R.string.eta_workshop_preview), Modifier.weight(1f), size = 16, strong = true)
                EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_back), enabled = !saving, onClick = onClose)
            }
            Box(Modifier.fillMaxWidth().weight(1f).onGloballyPositioned { coordinates ->
                val bounds = coordinates.boundsInWindow()
                previewBounds = Rect(ceil(bounds.left).toInt(), ceil(bounds.top).toInt(), floor(bounds.right).toInt(),
                    floor(bounds.bottom).toInt()).takeUnless { it.isEmpty }
            }) {
                EtaOwlPreview(project.fileName, candidate.program, instance)
            }
            Column(Modifier.fillMaxWidth().background(colors.surface).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                EtaText(stringResource(R.string.eta_workshop_preview_note), size = 12, color = colors.secondary)
                error?.let { EtaText(it, size = 13, color = colors.danger, maxLines = 5) }
                captureError?.let { EtaText(stringResource(it), size = 13, color = colors.danger) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EtaPill(stringResource(R.string.eta_workshop_edit_preview), enabled = ready && !saving && !capturing,
                        modifier = Modifier.weight(1f)) {
                        val area = previewBounds
                        if (area == null || window == null) {
                            captureError = R.string.eta_chat_capture_unavailable
                            return@EtaPill
                        }
                        capturing = true
                        captureError = null
                        scope.launch {
                            try {
                                editFrame = etaCaptureWorkshopPreview(window, area)
                                if (editFrame == null) captureError = R.string.eta_chat_capture_unavailable
                            }
                            catch (e: CancellationException) { throw e }
                            catch (_: OutOfMemoryError) { captureError = R.string.eta_chat_attach_too_large }
                            catch (_: Exception) { captureError = R.string.eta_chat_capture_unavailable }
                            finally { capturing = false }
                        }
                    }
                    EtaPill(stringResource(if (project.publishedSha == null) R.string.eta_workshop_publish else R.string.eta_workshop_update),
                        enabled = ready && error == null && !saving && !capturing, primary = true, modifier = Modifier.weight(1f)) { onPublish(candidate.sha) }
                }
            }
        }
    }
    editFrame?.let { frame -> EtaWorkshopPreviewEditDialog(frame, onClose = { editFrame = null }, onAttach = onEdit) }
}

@Composable
internal fun EtaOwlPreview(name: String, program: Program, instance: WidgetInstance) {
    LauncherDirection {
        if (program.kind == OwlKind.App) {
            val spec = remember(name, instance) { WidgetSpec(File(name), program.name, 1, 0, program, kind = OwlKind.App) }
            OwlAppWindow(spec, instance)
        } else {
            WidgetContent(instance, Modifier.fillMaxSize(), program.size)
        }
    }
}
