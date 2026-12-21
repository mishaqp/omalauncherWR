package dev.omalauncher.eta

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException

internal enum class EtaWorkPanel { Actions, Materials, Handoff, LimitHandoff, Compact, Memory, Recovery, Gallery, Undo, Diagnostics, Personal, Access, Workspace, Tasks, Request, SaveSkill }

internal fun etaHandoffSelection(key: String?, consoles: List<EtaConsoleAgent>, profiles: List<EtaConfig>): String? =
    key ?: consoles.firstOrNull()?.bin ?: profiles.firstOrNull()?.conversationKey

internal fun etaHandoffTarget(key: String?, consoles: List<EtaConsoleAgent>, profiles: List<EtaConfig>): EtaHandoffChoice? {
    val target = etaHandoffSelection(key, consoles, profiles) ?: return null
    return consoles.firstOrNull { it.bin == target }?.let { EtaHandoffChoice(console = it) }
        ?: profiles.firstOrNull { it.conversationKey == target }?.let { EtaHandoffChoice(profileKey = it.conversationKey) }
}

internal fun etaRecoveryBlock(
    console: EtaConsoleAgent?, configured: Boolean, archAvailable: Boolean,
    checks: List<EtaRecoveryCheck>?, lastStep: EtaSavedStep? = null,
    access: EtaAccessSelection = EtaAccessSelection(), mode: EtaAccessMode = EtaAccessMode.Default,
): Int? = when {
    console != null && !archAvailable -> R.string.eta_console_linux_stopped
    !configured -> R.string.eta_chat_profile_missing
    console == null -> null
    checks == null -> R.string.eta_recovery_read_failed
    checks.isEmpty() && lastStep?.completed == false -> R.string.eta_recovery_uncertain
    checks.any { it.step.blocksLocalReplay() } -> R.string.eta_recovery_uncertain
    !access.allowsSending -> R.string.eta_access_review
    mode == EtaAccessMode.ReadOnly -> R.string.eta_access_blocked
    else -> null
}

internal fun etaContextActionTitle(canCompact: Boolean, hasBrief: Boolean, hasCodexStatus: Boolean): Int? = when {
    canCompact || hasCodexStatus -> R.string.eta_context_compact
    hasBrief -> R.string.eta_context_brief
    else -> null
}

@Composable
internal fun EtaPrivacySheet(model: EtaChatModel, close: () -> Unit) {
    EtaMobileSheet(stringResource(R.string.eta_ws_privacy), close, secure = true) {
        Column(Modifier.fillMaxWidth().weight(1f, false).verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            EtaPrivacySettings(model.runtime, model)
        }
    }
}

@Composable
internal fun EtaChatWorkPanels(
    model: EtaChatModel,
    panel: EtaWorkPanel,
    onPanel: (EtaWorkPanel?) -> Unit,
    onNewConversation: (EtaChatSeed) -> Unit,
) {
    fun leave(next: EtaWorkPanel?) {
        if (panel == EtaWorkPanel.Handoff || panel == EtaWorkPanel.LimitHandoff) model.handoffFiles.value = emptyList()
        onPanel(next)
    }
    val close = { leave(null) }
    val back = { leave(EtaWorkPanel.Actions) }
    val result = if (model.canChooseOptions && !model.hasInterruptedRun) etaSkillAnswer(model.messages) else null
    when (panel) {
        EtaWorkPanel.SaveSkill -> EtaSkillsSheet(model, close, back, result)
        EtaWorkPanel.Actions -> EtaMobileSheet(stringResource(R.string.eta_chat_actions), onClose = close) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false).testTag("eta_action_list"),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 12.dp),
            ) {
                item { EtaOptionHeading(R.string.eta_opt_task, first = true) }
                if (model.hasInterruptedRun && !model.running) item {
                    EtaActionRow(stringResource(R.string.eta_recovery_review), EtaIcon.Search, prominent = true) { onPanel(EtaWorkPanel.Recovery) }
                }
                item {
                    EtaActionRow(stringResource(R.string.eta_ws_tasks), EtaIcon.Clock) { onPanel(EtaWorkPanel.Tasks) }
                }
                item {
                    EtaActionRow(stringResource(R.string.eta_handoff_title), EtaIcon.Chat, enabled = model.hasChatContext) {
                        onPanel(EtaWorkPanel.Handoff)
                    }
                }
                item { EtaOptionHeading(R.string.eta_opt_files) }
                item {
                    EtaActionRow(stringResource(R.string.eta_artifacts_title), EtaIcon.File) { onPanel(EtaWorkPanel.Materials) }
                }
                item {
                    EtaActionRow(stringResource(R.string.eta_screen_gallery), EtaIcon.Frame, enabled = model.canChooseOptions && model.activeConversationId != null) {
                        onPanel(EtaWorkPanel.Gallery)
                    }
                }
                if (model.activeConversationId != null) item {
                    EtaActionRow(stringResource(R.string.eta_project_history_title), EtaIcon.Clock, enabled = model.canChooseOptions) {
                        onPanel(EtaWorkPanel.Undo)
                    }
                }
                item { EtaOptionHeading(R.string.eta_opt_tools) }
                item {
                    EtaActionRow(stringResource(R.string.eta_ws_title), EtaIcon.Workspace) { onPanel(EtaWorkPanel.Workspace) }
                }
                item {
                    EtaActionRow(stringResource(R.string.eta_ws_privacy), EtaIcon.Check) { onPanel(EtaWorkPanel.Access) }
                }
                item { EtaOptionHeading(R.string.eta_opt_context) }
                if (result != null) item {
                    EtaActionRow(stringResource(R.string.eta_skills_save_result), EtaIcon.Star) { onPanel(EtaWorkPanel.SaveSkill) }
                }
                item {
                    EtaActionRow(stringResource(R.string.eta_personal_title), EtaIcon.Star) { onPanel(EtaWorkPanel.Personal) }
                }
                item {
                    EtaActionRow(stringResource(R.string.eta_project_memory), EtaIcon.Terminal, detail = model.projectWorkspace) {
                        onPanel(EtaWorkPanel.Memory)
                    }
                }
                item {
                    val title = etaContextActionTitle(model.canCompactContext, model.contextBrief != null,
                        model.compactingInCodex || model.codexCompactionResult != null)
                    EtaActionRow(stringResource(title ?: R.string.eta_context_compact), EtaIcon.Collapse, enabled = title != null) {
                        onPanel(EtaWorkPanel.Compact)
                    }
                }
                item { EtaOptionHeading(R.string.eta_opt_diagnostics) }
                item {
                    EtaActionRow(stringResource(R.string.eta_request_preview), EtaIcon.Search, enabled = !model.loading) { onPanel(EtaWorkPanel.Request) }
                }
                item {
                    EtaActionRow(stringResource(R.string.eta_diagnostics_title), EtaIcon.Info) { onPanel(EtaWorkPanel.Diagnostics) }
                }
            }
        }
        EtaWorkPanel.Tasks -> EtaTaskManager(model.runtime, close)
        EtaWorkPanel.Workspace -> EtaWorkspaceSheet(model, close)
        EtaWorkPanel.Request -> EtaRequestPreview(model, back)
        EtaWorkPanel.Personal -> EtaPersonalSheet(model.runtime, model, close, { text ->
            close()
            model.tools.desk.local(text)
        })
        EtaWorkPanel.Access -> EtaPrivacySheet(model, close)
        EtaWorkPanel.Materials -> EtaArtifactShelf(
            model.artifactLibrary, onClose = close, onBack = back, onAttach = model::attachArtifact, backfill = model::backfillArtifacts,
        )
        EtaWorkPanel.Gallery -> EtaScreenGallerySheet(model, close, back)
        EtaWorkPanel.Undo -> EtaUndoSheet(model, close, back)
        EtaWorkPanel.Handoff, EtaWorkPanel.LimitHandoff -> EtaHandoffFlow(
            model, fromCodexLimit = panel == EtaWorkPanel.LimitHandoff, onClose = close, onBack = back,
        ) { seed ->
            close()
            onNewConversation(seed)
        }
        EtaWorkPanel.Compact -> EtaCompactContextPanel(model, close, back)
        EtaWorkPanel.Memory -> key(model, etaPersonalOwner(model)) { EtaProjectNotesPanel(model, close, back) }
        EtaWorkPanel.Diagnostics -> EtaDiagnosticsSheet(onBack = back, onClose = close)
        EtaWorkPanel.Recovery -> key(model, model.loading, model.branchRevision) {
            var recheck by remember { mutableIntStateOf(0) }
            var inspection by remember(recheck) { mutableStateOf<Result<List<EtaRecoveryCheck>>?>(null) }
            LaunchedEffect(recheck) {
                if (model.loading) return@LaunchedEffect
                inspection = try {
                    Result.success(model.inspectRecovery())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
            val checks = inspection?.getOrNull()
            val blocked = if (inspection == null) null else
                etaRecoveryBlock(model.consoleAgent, model.configured, model.archAvailable, checks, model.lastStep,
                    model.accessSelection, model.accessMode)
            val problem = blocked ?: R.string.eta_recovery_read_failed.takeIf { inspection?.isFailure == true }
            EtaRecoverySheet(checks.orEmpty(), loading = inspection == null, onClose = close, onContinue = {
                close()
                model.resumeInterrupted()
            }, onRecheck = { recheck++ }, problem = problem,
                canContinue = model.hasInterruptedRun && model.canChooseOptions && blocked == null && !model.resumeWaitingForNetwork,
                waitingForNetwork = model.resumeWaitingForNetwork)
        }
    }
}

@Composable
private fun EtaCompactContextPanel(model: EtaChatModel, onClose: () -> Unit, onBack: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(model.contextProposal(forHandoff = false)) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val editable = model.canCompactContext
    EtaMobileSheet(stringResource(R.string.eta_context_compact), onClose = onClose, onBack = onBack, secure = true) {
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (model.hasCodexContext) item {
                model.codexContext.percent?.let { percent ->
                    EtaText(stringResource(R.string.eta_codex_context_used, percent), size = 13,
                        color = if (model.codexContext.high) etaUi.danger else etaUi.secondary)
                }
                EtaActionRow(stringResource(R.string.eta_context_codex_compact), EtaIcon.Collapse,
                    detail = stringResource(R.string.eta_context_codex_compact_explain), enabled = model.canCompactInCodex) {
                    problem = null
                    model.compactInCodex()
                }
            }
            if (model.compactingInCodex) item {
                EtaWorkHint(R.string.eta_context_codex_compact_running)
                EtaPill(stringResource(R.string.files_cancel), onClick = model::cancelCodexCompaction)
            }
            model.codexCompactionResult?.let { result -> item {
                if (result == R.string.eta_context_codex_compact_done) EtaWorkHint(result) else EtaWorkProblem(result)
            } }
            if (problem != null) item { EtaWorkProblem(problem) }
            item { EtaWorkHint(R.string.eta_context_explain) }
            item {
                EtaField(text, { changed ->
                    if (changed.etaPromptFits()) {
                        text = changed
                        problem = null
                    } else problem = R.string.eta_chat_input_limit
                }, stringResource(R.string.eta_context_brief), modifier = Modifier.heightIn(min = 124.dp),
                    enabled = editable, multiline = true)
            }
        }
        EtaPill(stringResource(R.string.eta_context_apply), editable && etaContextBriefValid(text), primary = true,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            model.compactContext(text) { error ->
                if (error == null) onClose() else problem = error
            }
        }
    }
}

@Composable
internal fun EtaProjectNotesPanel(model: EtaChatModel, onClose: () -> Unit, onBack: () -> Unit) {
    val path = model.projectWorkspace
    val owner = etaPersonalOwner(model)
    var initial by remember(path) { mutableStateOf<String?>(null) }
    var error by remember(path) { mutableStateOf<Int?>(null) }
    var saving by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path) {
        try {
            initial = model.loadProjectNotes(path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = R.string.eta_project_memory_storage
        }
    }
    val loaded = initial
    if (loaded == null) {
        EtaMobileSheet(stringResource(R.string.eta_project_memory), onClose = onClose, onBack = onBack, secure = true) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (error == null) EtaWorkHint(R.string.settings_checking) else EtaWorkProblem(error)
            }
        }
    } else EtaProjectMemorySheet(path, loaded, saving, error, onSave = { value ->
        saving = true
        model.saveProjectNotes(path, value, owner, loaded) { problem ->
            saving = false
            error = problem
            if (problem == null) onClose()
        }
    }, onClose = onClose, onBack = onBack)
}

private enum class EtaHandoffPanel { Review, Agent, ChatFiles, Shelf }

@Composable
private fun EtaHandoffFlow(
    model: EtaChatModel,
    fromCodexLimit: Boolean,
    onClose: () -> Unit,
    onBack: () -> Unit,
    onConfirm: (EtaChatSeed) -> Unit,
) {
    var panel by rememberSaveable { mutableStateOf(EtaHandoffPanel.Review) }
    val binding = model.handoffBinding()
    val labels = EtaBriefLabels(stringResource(R.string.eta_context_goal), "", stringResource(R.string.eta_context_recent), "")
    var text by remember(model, binding, fromCodexLimit) {
        mutableStateOf(if (fromCodexLimit) model.limitHandoffDraft() else
            etaVisibleHandoff(model.messages, labels, model.credentials, model.streamed))
    }
    var selected by rememberSaveable(model.sessionId, fromCodexLimit) {
        mutableStateOf(EtaConsoleAgent.Qwen.bin.takeIf { fromCodexLimit })
    }
    var files by model.handoffFiles
    var error by remember { mutableStateOf<Int?>(null) }
    val consoles = EtaConsoleAgent.entries.filter { model.archAvailable && it != model.consoleAgent }
    val profiles = model.profiles.filter { model.consoleAgent != null || it.conversationKey != model.config?.conversationKey }
    val target = etaHandoffSelection(selected, consoles, profiles)
    if (target != selected) SideEffect { selected = target }
    val choice = etaHandoffTarget(target, consoles, profiles)
    val noTargets = consoles.isEmpty() && profiles.isEmpty()
    val currentFiles = (model.codexLimitFiles.orEmpty() + model.attachments + model.referenceImages).distinctBy(EtaAttachment::name)
    val goReview = { panel = EtaHandoffPanel.Review }
    val add = { file: EtaAttachment ->
        val next = files + file
        val valid = choice != null && files.none { it.name == file.name } &&
            model.handoffSeed(choice, text.ifBlank { file.name }, next) != null
        if (valid) {
            files = next
            error = null
        } else error = R.string.eta_handoff_unavailable
        valid
    }
    when (panel) {
        EtaHandoffPanel.Agent -> EtaMobileSheet(stringResource(R.string.eta_chat_select_model), onClose = onClose, onBack = goReview) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(consoles, key = EtaConsoleAgent::bin) { console ->
                    EtaActionRow(stringResource(console.title), EtaIcon.Terminal, prominent = console == choice?.console) {
                        selected = console.bin
                        error = null
                        goReview()
                    }
                }
                items(profiles, key = EtaConfig::conversationKey) { profile ->
                    EtaActionRow(etaHandoffRecipient(profile, model.profiles), EtaIcon.Chat,
                        detail = profile.provider.label, prominent = profile.conversationKey == choice?.profileKey) {
                        selected = profile.conversationKey
                        error = null
                        goReview()
                    }
                }
                if (noTargets) item { EtaWorkHint(R.string.eta_handoff_no_target) }
            }
        }
        EtaHandoffPanel.ChatFiles -> EtaMobileSheet(stringResource(R.string.eta_handoff_chat_files), onClose = onClose, onBack = goReview) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (error != null) item { EtaWorkProblem(error) }
                items(currentFiles) { file ->
                    EtaActionRow(file.name, if (file is EtaAttachment.Image) EtaIcon.Frame else EtaIcon.File,
                        enabled = files.none { it.name == file.name }) {
                        if (add(file)) goReview()
                    }
                }
            }
        }
        EtaHandoffPanel.Shelf -> EtaArtifactShelf(
            model.artifactLibrary, onClose = goReview, onBack = goReview, backfill = model::backfillArtifacts,
            onAttach = add,
        )
        EtaHandoffPanel.Review -> EtaMobileSheet(stringResource(R.string.eta_handoff_title), onClose = onClose, onBack = onBack, secure = true) {
            val label = choice?.console?.let { stringResource(it.title) }
                ?: profiles.firstOrNull { it.conversationKey == choice?.profileKey }?.let {
                    etaHandoffRecipient(it, model.profiles)
                }
                ?: stringResource(R.string.eta_chat_select_model)
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item { EtaWorkHint(R.string.eta_handoff_explain) }
                if (model.running) item { EtaWorkHint(R.string.eta_handoff_source_running) }
                if (noTargets) item { EtaWorkHint(R.string.eta_handoff_no_target) }
                else if (choice == null) item { EtaWorkProblem(R.string.eta_handoff_unavailable) }
                item {
                    EtaActionRow(label, if (choice?.console != null) EtaIcon.Terminal else EtaIcon.Chat,
                        detail = listOfNotNull(model.focusName, model.projectWorkspace).joinToString(" · ")) { panel = EtaHandoffPanel.Agent }
                }
                item {
                    EtaField(text, { value ->
                        if (value.etaPromptFits()) {
                            text = value
                            error = null
                        } else error = R.string.eta_chat_input_limit
                    }, stringResource(R.string.eta_handoff_capsule), modifier = Modifier.heightIn(min = 103.dp), multiline = true)
                }
                if (files.isNotEmpty()) item {
                    EtaAttachmentTray(files, true, { file ->
                        files = files.filterNot { it === file }
                        error = null
                    })
                }
                if (currentFiles.isNotEmpty()) item {
                    EtaActionRow(stringResource(R.string.eta_handoff_chat_files), EtaIcon.File, enabled = choice != null) {
                        panel = EtaHandoffPanel.ChatFiles
                    }
                }
                item {
                    EtaActionRow(stringResource(R.string.eta_artifacts_title), EtaIcon.File, enabled = choice != null) {
                        panel = EtaHandoffPanel.Shelf
                    }
                }
                if (error != null) item { EtaWorkProblem(error) }
            }
            EtaPill(stringResource(R.string.eta_handoff_open_draft), choice != null && etaContextBriefValid(text), primary = true,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                val seed = choice?.let { model.handoffSeed(it, text, files) }
                if (seed != null && binding == model.handoffBinding()) {
                    val destination = binding.copy(console = seed.localChat?.agent, account = seed.profileKey, workspace = seed.workspace)
                    onConfirm(seed.copy(handoffOrigin = EtaHandoffOrigin(model.sessionId, binding, destination)))
                } else error = R.string.eta_handoff_unavailable
            }
        }
    }
}

@Composable
private fun EtaWorkProblem(problem: Int?) {
    if (problem == null) return
    val text = if (problem == R.string.eta_chat_input_limit) stringResource(problem, ETA_CONTEXT_BRIEF_LIMIT) else stringResource(problem)
    EtaText(text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, size = 13, color = etaUi.danger)
}

@Composable
private fun EtaWorkHint(label: Int) = EtaText(stringResource(label), size = 13, color = etaUi.secondary)
