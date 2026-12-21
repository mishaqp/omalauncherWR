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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun EtaWorkshopScreen(
    runtime: Runtime, chat: EtaChatModel, projectRoute: String, onRoute: (String) -> Unit, onClose: () -> Unit,
    externalExit: (() -> Unit)?, onExitHandled: () -> Unit, onCodexLogin: () -> Unit,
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
    var tab by rememberSaveable(projectRoute) { mutableStateOf(StudioTab.Eta) }
    var previewOnOpen by rememberSaveable { mutableStateOf<String?>(null) }
    var create by remember { mutableStateOf<EtaWorkshopKind?>(null) }
    var referenceKind by rememberSaveable { mutableStateOf<EtaWorkshopKind?>(null) }
    var copying by remember(projectRoute) { mutableStateOf(false) }
    var dirty by remember(projectRoute) { mutableStateOf(false) }
    var leaveEditor by remember(projectRoute) { mutableStateOf<(() -> Unit)?>(null) }
    var focusEditDraft by remember(projectRoute) { mutableStateOf(false) }
    val editRequester = remember(projectRoute) { FocusRequester() }
    var validation by remember(projectRoute) { mutableStateOf<Int?>(null) }
    var pickerOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var mediaPicker by remember(projectRoute) { mutableStateOf(false) }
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
        val id = pickerOwner
        pickerOwner = null
        if (uri == null || id == null || id != project?.id) return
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
            onRoute(recent.firstOrNull { it.stage != null }?.project?.id ?: PROJECT_LIST)
        }
    }
    LaunchedEffect(projectRoute) {
        if (projectRoute == previewOnOpen) {
            tab = StudioTab.Preview
            previewOnOpen = null
        }
    }
    fun openNew(build: suspend () -> EtaWorkshopProject) {
        if (importing) return
        importing = true
        scope.launch {
            try {
                val new = build()
                if (project == null || session.state(project.id)?.project == project) {
                    previewOnOpen = new.id.takeIf { new.source.isNotBlank() }
                    onRoute(new.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                validation = R.string.eta_run_failed
            } finally { importing = false }
        }
    }
    val reference = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val kind = referenceKind
        referenceKind = null
        if (uri != null && kind != null && project == null) {
            openNew {
                val image = requireNotNull(loadEtaAttachment(context, uri) as? EtaAttachment.Image)
                require(image.jpeg.size in 1..ETA_WORKSHOP_IMAGE_BYTES)
                session.newProject(kind).also { new ->
                    check(session.attachScreenshot(new.id, image))
                    session.draft(new.id, context.getString(R.string.eta_studio_reference_request))
                }
            }
        }
    }
    fun closeKeyboard() {
        focus.clearFocus(force = true)
        keyboard?.hide()
    }
    fun navigate(action: () -> Unit) {
        closeKeyboard()
        if (tab == StudioTab.Code && dirty) leaveEditor = action else action()
    }
    LaunchedEffect(externalExit) {
        if (externalExit != null) {
            onExitHandled()
            navigate(externalExit)
        }
    }
    fun send(current: EtaWorkshopState) {
        if (current.draft.isBlank()) return
        val model = current.project.model
        if (model == null || model is EtaWorkshopModel.Api && chat.profiles.none { it.conversationKey == model.key }) {
            closeKeyboard()
            pendingSend = model == null && current.project.messages.isEmpty()
            choosing = true
            return
        }
        if (chat.credentials.any { profile ->
                profile.hasSecretIn(current.draft) || profile.hasSecretIn(current.project.source) ||
                    current.screenshots.any { profile.hasSecretIn(it.name) } || current.resources.any { profile.hasSecretIn(it.ref.name) }
            }) {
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
    Dialog(onDismissRequest = {
        navigate {
            when {
                tab != StudioTab.Eta -> tab = StudioTab.Eta
                project != null -> onRoute(PROJECT_LIST)
                else -> onClose()
            }
        }
    }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val editorKeyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(focusEditDraft, tab, project?.id) {
            if (focusEditDraft && tab == StudioTab.Eta && project != null) {
                withFrameNanos { }
                editRequester.requestFocus()
                editorKeyboard?.show()
                focusEditDraft = false
            }
        }
        Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (project != null) EtaIconButton(EtaIcon.Workspace, stringResource(R.string.eta_workshop_projects), onClick = {
                    navigate {
                        choosing = false
                        onRoute(PROJECT_LIST)
                    }
                })
                EtaText(project?.displayTitle()?.takeIf(String::isNotBlank) ?: stringResource(R.string.eta_workshop_title),
                    Modifier.weight(1f).padding(start = if (project != null) 4.dp else 12.dp), size = 17, strong = true, maxLines = 1)
                if (project != null && checked != null) {
                    EtaIconButton(EtaIcon.Copy, stringResource(R.string.eta_studio_remix),
                        enabled = state.stage == null && !state.publishing && !importing && !dirty) {
                        closeKeyboard()
                        copying = true
                    }
                }
                EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_back), onClick = {
                    navigate(onClose)
                })
            }
            if (state == null || project == null) {
                validation?.let { EtaText(stringResource(it), Modifier.padding(horizontal = 16.dp), color = colors.danger) }
                if (loaded && !importing) EtaWorkshopGallery(session.projects.values.toList(), runtime, session, onOpen = onRoute) { kind ->
                    create = kind
                } else EtaText(stringResource(R.string.settings_checking), Modifier.padding(16.dp), color = colors.secondary)
            } else {
                val busy = state.stage != null || state.publishing || importing
                StudioTabs(tab, checked != null && !busy) { next ->
                    if (next != tab) navigate { tab = next }
                }
                @Composable
                fun SaveError() {
                    state.saveError?.let {
                        EtaText(it.ifBlank { stringResource(R.string.eta_run_failed) }, Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                            size = 13, color = colors.danger, maxLines = 4)
                    }
                }
                if (tab == StudioTab.Code || tab == StudioTab.Versions) SaveError()
                when (tab) {
                    StudioTab.Code -> EtaWorkshopEditor(project, busy, session::check,
                        { session.saveCode(project.id, it) }, Modifier.fillMaxSize()) { dirty = it }
                    StudioTab.Versions -> EtaWorkshopVersions(project, busy, session::check, {
                        session.restoreRevision(project.id, it)
                        tab = StudioTab.Eta
                    }, Modifier.fillMaxSize())
                    StudioTab.Preview -> {
                        val candidate = checked
                        if (candidate == null) EtaText(stringResource(R.string.settings_checking), Modifier.padding(14.dp))
                        else key(project.id, candidate.sha) {
                            EtaWorkshopPreview(runtime, project, candidate, session, busy, state.previewError, { tab = StudioTab.Eta },
                                { session.previewError(project.id, it) }, onEdit = { image ->
                                    when {
                                        session.state(project.id)?.project?.source?.trim() != candidate.source -> R.string.eta_chat_capture_unavailable
                                        !session.attachPreviewEdit(project.id, candidate.source, image) -> R.string.eta_chat_attach_limit
                                        else -> {
                                            validation = null
                                            focusEditDraft = true
                                            tab = StudioTab.Eta
                                            null
                                        }
                                    }
                                }, onSuggest = { hint ->
                                    val current = session.state(project.id)
                                    if (current != null && current.project.source.trim() == candidate.source &&
                                        current.stage == null && !current.publishing) {
                                        val suggested = etaWorkshopSuggestedDraft(current.draft, hint)
                                        if (suggested != null) session.draft(project.id, suggested)
                                        validation = if (suggested == null) R.string.eta_studio_full else null
                                        focusEditDraft = true
                                        tab = StudioTab.Eta
                                    }
                                }, onPublish = { hash, placement ->
                                    session.publish(project.id, hash, placement)
                                    tab = StudioTab.Eta
                                })
                        }
                    }
                    StudioTab.Eta -> BoxWithConstraints(Modifier.fillMaxSize()) {
                        val pane = EtaWorkshopPaneHeights(maxHeight)
                        val model = project.model
                        val banner = model?.label ?: stringResource(R.string.eta_chat_select_model)
                        val effort = when (model) {
                            is EtaWorkshopModel.Api -> model.effort?.let { stringResource(it.label()) }
                            is EtaWorkshopModel.Console -> model.settings.reasoning?.let { etaWorkshopReasoningLabel(it, it) }
                            null -> null
                        }
                        Column(Modifier.fillMaxSize()) {
                            Column(Modifier.fillMaxWidth().heightIn(max = pane.chatPanel).verticalScroll(rememberScrollState())) {
                                SaveError()
                                if (state.draftError) EtaText(stringResource(R.string.eta_studio_draft_error),
                                    Modifier.padding(horizontal = 14.dp), size = 13, color = colors.danger)
                                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = !busy) { closeKeyboard(); choosing = true }
                                    .heightIn(min = 45.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                    EtaMark(EtaIcon.Chat, colors.secondary, Modifier.size(16.dp))
                                    EtaText(banner, Modifier.weight(1f, fill = false), size = 14, maxLines = 1)
                                    if (effort != null) EtaText(effort, color = colors.secondary, size = 12, maxLines = 1)
                                    EtaMark(EtaIcon.Chevron, colors.secondary, Modifier.size(11.dp))
                                }
                                EtaWorkshopUsageSummary(project.usage)
                            }
                            EtaWorkshopTimeline(state, checked, session, Modifier.weight(1f), onPreview = { closeKeyboard(); tab = StudioTab.Preview },
                                recover = {
                                    if (!busy) scope.launch {
                                        importing = true
                                        try {
                                            if (session.recoverDraft(project.id)) validation = null
                                            else validation = R.string.eta_chat_attach_unreadable
                                        } finally { importing = false }
                                    }
                                })
                            Column(Modifier.fillMaxWidth().heightIn(max = pane.chatPanel).verticalScroll(rememberScrollState())) {
                                validation?.let {
                                    EtaText(stringResource(it), Modifier.padding(horizontal = 14.dp), size = 13, color = colors.danger)
                                }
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
                            }
                            Row(Modifier.fillMaxWidth().padding(start = 3.dp, end = 5.dp, bottom = 5.dp),
                                verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                EtaIconButton(EtaIcon.Plus, stringResource(R.string.eta_chat_attach), enabled = !busy) {
                                    closeKeyboard()
                                    mediaPicker = true
                                }
                                EtaField(state.draft, { validation = null; session.draft(project.id, it) }, stringResource(R.string.eta_workshop_prompt),
                                    Modifier.weight(1f).heightIn(max = pane.draft).focusRequester(editRequester), enabled = !busy, multiline = true)
                                if (state.stage != null) {
                                    EtaIconButton(EtaIcon.Stop, stringResource(R.string.eta_run_stop), primary = true) { session.stop(project.id) }
                                } else {
                                    EtaIconButton(EtaIcon.Send, stringResource(R.string.voice_send), enabled = !busy && state.draft.isNotBlank(),
                                        primary = true) { send(state) }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (mediaPicker && state != null && project != null) {
            fun pick(resource: Boolean) {
                mediaPicker = false
                pickerOwner = project.id
                try { (if (resource) asset else screenshot).launch(arrayOf("image/*")) }
                catch (_: ActivityNotFoundException) { pickerOwner = null; validation = R.string.eta_chat_attach_picker_unavailable }
            }
            EtaMobileSheet(stringResource(R.string.eta_chat_attach), onClose = { mediaPicker = false }) {
                Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EtaActionRow(stringResource(R.string.eta_workshop_attach_screenshot), EtaIcon.Chat,
                        enabled = state.screenshots.size < ETA_ATTACHMENT_IMAGE_COUNT) { pick(false) }
                    EtaActionRow(stringResource(R.string.eta_workshop_attach_asset), EtaIcon.Frame,
                        enabled = state.resources.size < ETA_WORKSHOP_ASSET_LIMIT) { pick(true) }
                }
            }
        }
        leaveEditor?.let { leave ->
            EtaMobileSheet(stringResource(R.string.editor_save_confirm_message), onClose = { leaveEditor = null }) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EtaPill(stringResource(R.string.editor_discard), modifier = Modifier.weight(1f)) {
                        dirty = false
                        leaveEditor = null
                        leave()
                    }
                    EtaPill(stringResource(R.string.eta_chat_back), primary = true, modifier = Modifier.weight(1f)) {
                        leaveEditor = null
                    }
                }
            }
        }
        create?.let { kind ->
            EtaMobileSheet(stringResource(kind.label()), onClose = { create = null }) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EtaActionRow(stringResource(R.string.eta_studio_blank), EtaIcon.NewChat, detail = stringResource(R.string.eta_workshop_prompt)) {
                        create = null
                        openNew { session.newProject(kind) }
                    }
                    EtaActionRow(stringResource(R.string.eta_studio_reference), EtaIcon.Frame,
                        detail = stringResource(R.string.eta_studio_reference_request)) {
                        create = null
                        referenceKind = kind
                        try { reference.launch(arrayOf("image/*")) }
                        catch (_: ActivityNotFoundException) {
                            referenceKind = null
                            validation = R.string.eta_chat_attach_picker_unavailable
                        }
                    }
                    EtaActionRow(stringResource(R.string.eta_studio_example), EtaIcon.Frame,
                        detail = when (kind) {
                            EtaWorkshopKind.Program -> "Round timer"
                            EtaWorkshopKind.Game -> "Target tap"
                            EtaWorkshopKind.Widget -> "Eta · Battery"
                        }) {
                        create = null
                        openNew { session.sample(kind, context.assets::open) }
                    }
                }
            }
        }
        if (copying && project != null) EtaMobileSheet(stringResource(R.string.eta_studio_remix), onClose = { copying = false }) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                EtaText(project.displayTitle(), maxLines = 2, strong = true)
                EtaText(stringResource(R.string.eta_studio_copy_note), color = colors.secondary, size = 14)
                EtaPill(stringResource(R.string.eta_studio_remix), primary = true, icon = EtaIcon.Copy,
                    modifier = Modifier.fillMaxWidth()) {
                    copying = false
                    openNew { session.remix(project) }
                }
            }
        }
        if (choosing && project != null) EtaWorkshopModelPicker(chat, runner, project.model, onCodexLogin,
            images = state.screenshots.isNotEmpty(), onClose = { choosing = false; pendingSend = false }) { selected ->
            choosing = false
            val shouldSend = pendingSend
            pendingSend = false
            val saving = session.model(project.id, selected)
            if (shouldSend && saving != null) scope.launch {
                saving.join()
                val updated = session.state(project.id)
                if (updated != null && updated.project.model == selected && updated.saveError == null) send(updated)
            }
        }

    }
}

private const val PROJECT_LIST = "projects"

internal fun EtaWorkshopProject.displayTitle() = title.ifBlank {
    messages.firstOrNull { it.kind == EtaWorkshopMessageKind.User }?.text?.take(90).orEmpty()
}

internal class EtaWorkshopPaneHeights(height: Dp) {
    val previewFooter = height * .48f
    val previewControls = (height - previewFooter) * .5f
    val draft = maxOf(48.dp, height / 3)
    val chatPanel = (height - draft - 5.dp).coerceAtLeast(0.dp) * .4f
}

private enum class StudioTab { Eta, Preview, Code, Versions }

@Composable
private fun StudioTabs(selected: StudioTab, previewEnabled: Boolean, change: (StudioTab) -> Unit) {
    val colors = etaUi
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)
        .clip(RoundedCornerShape(16.dp)).background(colors.surface).padding(3.dp).selectableGroup()) {
        for (tab in StudioTab.entries) {
            val active = tab == selected
            val enabled = tab != StudioTab.Preview || previewEnabled
            val label = when (tab) {
                StudioTab.Eta -> "Eta"
                StudioTab.Preview -> stringResource(R.string.eta_studio_preview)
                StudioTab.Code -> stringResource(R.string.eta_studio_code)
                StudioTab.Versions -> stringResource(R.string.eta_studio_versions)
            }
            Box(Modifier.weight(if (tab == StudioTab.Eta) .75f else 1f).clip(RoundedCornerShape(13.dp))
                .background(if (active) colors.raised else colors.surface)
                .selectable(active, enabled, Role.Tab) { change(tab) }.heightIn(min = 42.dp).padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center) {
                EtaText(label, size = 13, strong = active, maxLines = 1,
                    color = if (active) colors.text else if (enabled) colors.secondary else colors.secondary.copy(alpha = .55f))
            }
        }
    }
}

@Composable
private fun EtaWorkshopTimeline(
    state: EtaWorkshopState, checked: EtaWorkshopChecked?, session: EtaWorkshopSession, modifier: Modifier, onPreview: () -> Unit, recover: () -> Unit,
) {
    val colors = etaUi
    val rows = state.project.messages
    val scrolling = rememberLazyListState()
    LaunchedEffect(state.project.id, rows.size, rows.lastOrNull(), state.stage, checked?.sha) {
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
                EtaWorkshopMessageKind.Saved -> EtaText(stringResource(R.string.eta_chat_status_ready), size = 13, color = colors.secondary)
                EtaWorkshopMessageKind.Restored -> EtaText(stringResource(R.string.eta_workshop_restored), size = 13, color = colors.secondary)
                else -> {
                    if (row.kind == EtaWorkshopMessageKind.Question) {
                        EtaText(stringResource(R.string.eta_chat_status_wait), size = 13, color = colors.secondary)
                    }
                    if (row.text.isNotBlank()) EtaMarkdown(row.text)
                    else if (row.kind == EtaWorkshopMessageKind.Build) EtaText(stringResource(R.string.eta_workshop_title), size = 14)
                }
            }
        }
        state.stage?.let { stage -> item {
            EtaText(stringResource(stage.label()), size = 13, color = colors.secondary)
        } }
        if (checked != null && state.stage == null) item {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                if (rows.lastOrNull()?.kind in setOf(EtaWorkshopMessageKind.Failed, EtaWorkshopMessageKind.Interrupted, EtaWorkshopMessageKind.Stopped)) {
                    EtaText(stringResource(R.string.eta_studio_old), size = 13, strong = true)
                } else EtaText(stringResource(R.string.eta_workshop_checked, checked.program.level), size = 12, color = colors.secondary)
                checked.checks?.let { checks ->
                    EtaWorkshopChecks(checks, null, null, enabled = false, onRepair = null, generated = true)
                }
                for (warning in checked.program.warnings.take(3)) EtaText(warning, size = 12, color = colors.secondary, maxLines = 2)
                EtaWorkshopInstalledBanner(state.project)
                if (state.project.publishedSha == checked.sha) {
                    EtaText(stringResource(if (state.project.kind == EtaWorkshopKind.Widget) R.string.eta_studio_placed else R.string.eta_workshop_added), size = 13, color = colors.success)
                }
                EtaPill(stringResource(R.string.eta_workshop_preview), enabled = !state.publishing, icon = EtaIcon.Frame,
                    onClick = onPreview)
            }
        }
        if (state.recoverableRequest() != null) item {
            EtaPill(stringResource(R.string.eta_studio_recover), icon = EtaIcon.Retry, onClick = recover)
        }
    }
}

internal fun EtaWorkshopKind.label() = when (this) {
    EtaWorkshopKind.Program -> R.string.eta_workshop_program
    EtaWorkshopKind.Game -> R.string.eta_workshop_game
    EtaWorkshopKind.Widget -> R.string.eta_studio_widget
}

internal fun EtaWorkshopStage.label() = when (this) {
    EtaWorkshopStage.Starting, EtaWorkshopStage.Generating -> R.string.eta_run_active
    EtaWorkshopStage.Checking -> R.string.settings_checking
    EtaWorkshopStage.Repairing -> R.string.eta_workshop_repair
}

@Composable
private fun EtaWorkshopPreview(
    runtime: Runtime, project: EtaWorkshopProject, candidate: EtaWorkshopChecked,
    session: EtaWorkshopSession, saving: Boolean, knownError: String?, onClose: () -> Unit, onDiagnostic: (String) -> Unit,
    onEdit: (EtaAttachment.Image) -> Int?, onSuggest: (String) -> Unit, onPublish: (String, EtaWorkshopPlacement?) -> Unit,
) {
    val colors = etaUi
    val scope = rememberCoroutineScope()
    var error by remember(candidate.sha) { mutableStateOf(knownError) }
    var ready by remember(candidate.sha) { mutableStateOf(false) }
    var previewBounds by remember(candidate.sha) { mutableStateOf<Rect?>(null) }
    var capturing by remember(candidate.sha) { mutableStateOf(false) }
    var captureError by remember(candidate.sha) { mutableStateOf<Int?>(null) }
    var visual by remember(candidate.sha) { mutableStateOf<EtaWorkshopVisualReport?>(null) }
    var selectedLayout by remember(candidate.sha) { mutableStateOf<EtaWorkshopVisualReport?>(null) }
    val probe by produceState(candidate.checks, candidate.sha) {
        if (candidate.checks == null) value = withContext(Dispatchers.Default) { etaWorkshopProbe(candidate) }
    }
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
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    var checking by remember { mutableStateOf(true) }
    var blocked by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(project.publishedSha, candidate.sha) {
        checking = true
        blocked = withContext(Dispatchers.IO) {
            runCatching { session.preflight(project, candidate) }.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
        }
        checking = false
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val pane = EtaWorkshopPaneHeights(maxHeight)
        Column(Modifier.fillMaxSize()) {
            EtaWorkshopLab(project.fileName, candidate.program, instance, Modifier.fillMaxWidth().weight(1f),
                source = candidate.source, controlsHeight = pane.previewControls, onVisual = { visual = it }) { previewBounds = it }
            if (ready && error == null) {
                EtaWorkshopGallerySnapshot(project, candidate, window, previewBounds)
            }
            Column(Modifier.fillMaxWidth().heightIn(max = pane.previewFooter).background(colors.surface)
                .verticalScroll(rememberScrollState()).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                EtaWorkshopInstalledBanner(project)
                EtaWorkshopChecks(probe, error, visual, !saving && !capturing, onSuggest, generated = candidate.checks != null)
                val widget = project.kind == EtaWorkshopKind.Widget
                val placement = if (widget && blocked == null) EtaWorkshopPlacementPicker(runtime, project, candidate, enabled = !saving && !capturing) else null
                EtaText(stringResource(R.string.eta_studio_warning), size = 12, color = colors.secondary)
                blocked?.let {
                    EtaText(it, size = 13, color = colors.danger, maxLines = 4)
                    EtaText(stringResource(R.string.eta_studio_conflict), size = 13, color = colors.secondary)
                }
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
                                val layout = visual
                                val captured = etaCaptureWorkshopPreview(window, area)
                                if (area == previewBounds) {
                                    editFrame = captured
                                    selectedLayout = layout.takeIf { it == visual }
                                }
                                if (editFrame == null) captureError = R.string.eta_chat_capture_unavailable
                            }
                            catch (e: CancellationException) { throw e }
                            catch (_: OutOfMemoryError) { captureError = R.string.eta_chat_attach_too_large }
                            catch (_: Exception) { captureError = R.string.eta_chat_capture_unavailable }
                            finally { capturing = false }
                        }
                    }
                    val install = when {
                        widget && project.publishedSha == null -> R.string.eta_studio_place
                        widget -> R.string.eta_studio_tile
                        project.publishedSha == null -> R.string.eta_workshop_publish
                        else -> R.string.eta_workshop_update
                    }
                    EtaPill(stringResource(install), primary = true, modifier = Modifier.weight(1f),
                        enabled = ready && !checking && blocked == null && error == null && !saving && !capturing &&
                            probe != null && (probe?.diagnostic == null || project.installed?.original == candidate.installSource) &&
                            (!widget || placement != null)) {
                        onPublish(candidate.sha, placement)
                    }
                }
            }
        }
    }
    editFrame?.let { frame ->
        EtaWorkshopPreviewEditDialog(frame, selectedLayout, onClose = { editFrame = null }, onAttach = onEdit, onSelect = onSuggest)
    }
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
