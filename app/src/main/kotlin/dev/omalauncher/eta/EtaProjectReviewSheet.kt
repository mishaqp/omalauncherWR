package dev.omalauncher.eta

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.home.OwlAppWindow
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.render.WidgetContent
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class ProjectSection { Overview, Folder, Notes, History, Artifacts, Workspace }

@Composable
internal fun EtaProjectReviewSheet(model: EtaChatModel, onClose: () -> Unit) =
    key(model, model.sessionId, etaPersonalOwner(model), model.projectWorkspace) {
        var section by remember { mutableStateOf(ProjectSection.Overview) }
        val back = { section = ProjectSection.Overview }
        when (section) {
            ProjectSection.Folder -> EtaWorkspaceSheet(model, stringResource(R.string.eta_workspace_title), back)
            ProjectSection.Notes -> EtaProjectNotesPanel(model, onClose, back)
            ProjectSection.History -> EtaUndoSheet(model, onClose, back)
            ProjectSection.Artifacts -> EtaArtifactShelf(
                model.artifactLibrary, onClose = onClose, onBack = back, onAttach = model::attachArtifact, backfill = model::backfillArtifacts,
            )
            ProjectSection.Workspace -> EtaWorkspaceSheet(model, onClose)
            ProjectSection.Overview -> ProjectOverview(model, onClose) { section = it }
        }
    }

@Composable
private fun ProjectOverview(model: EtaChatModel, onClose: () -> Unit, open: (ProjectSection) -> Unit) {
    var reload by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<EtaProjectResult>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val directory = model.runtime.widgets.dir
    val available = !model.running && model.hasChatContext && !model.loading
    var preview by remember(available) { mutableStateOf<EtaProjectResult?>(null) }
    LaunchedEffect(available, reload) {
        results = null
        failed = false
        busy = false
        if (!available || reload == 0) return@LaunchedEffect
        busy = true
        try {
            val request = etaLastRequestKey(model.messages)
            val checks = model.inspectRecovery()
            val changes = model.undoEntries()
            results = withContext(Dispatchers.IO) { etaProjectResults(checks, changes, request, directory) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            busy = false
        }
    }
    val chosen = preview
    if (chosen != null && available) {
        val name = requireNotNull(chosen.owlName)
        EtaProjectPreview(name, onClose, onBack = { preview = null }) {
            val file = EtaOwlFiles(directory, name).read(name)
            require(file.sha == chosen.check.file.expectedSha256)
            file.text
        }
        return
    }
    EtaMobileSheet(stringResource(R.string.eta_review_project), onClose, secure = true) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("eta_project_review"),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                EtaActionRow(stringResource(R.string.eta_workspace_title), EtaIcon.Terminal, model.projectWorkspace,
                    enabled = model.canChangeWorkspace, prominent = true) { open(ProjectSection.Folder) }
            }
            item {
                EtaActionRow(stringResource(R.string.eta_project_memory), EtaIcon.Star) { open(ProjectSection.Notes) }
            }
            item {
                EtaActionRow(stringResource(R.string.eta_project_history_title), EtaIcon.Clock,
                    enabled = model.canChooseOptions) { open(ProjectSection.History) }
            }
            item {
                EtaActionRow(stringResource(R.string.eta_artifacts_title), EtaIcon.File) { open(ProjectSection.Artifacts) }
            }
            item {
                EtaActionRow(stringResource(R.string.eta_ws_title), EtaIcon.Workspace) { open(ProjectSection.Workspace) }
            }
            item {
                val label = when {
                    busy -> R.string.settings_checking
                    results != null -> R.string.eta_recovery_recheck
                    else -> R.string.eta_review_check
                }
                EtaActionRow(stringResource(label), EtaIcon.Check, enabled = available && !busy,
                    modifier = Modifier.testTag("eta_project_check")) { reload++ }
                if (failed) EtaText(stringResource(R.string.eta_recovery_read_failed), size = 13, color = etaUi.danger)
                if (results?.isEmpty() == true) EtaText(stringResource(R.string.eta_review_no_files), size = 13, color = etaUi.secondary)
            }
            items(results.orEmpty(), key = { it.check.file.path }) { result ->
                EtaRecoveryFileRow(result.check)
                if (result.owlName != null && result.check.state == EtaRecoveryFileState.Matches) {
                    OwlStatus(model, result) { preview = result }
                }
            }
        }
    }
}

@Composable
private fun OwlStatus(model: EtaChatModel, result: EtaProjectResult, show: () -> Unit) {
    val engine = model.runtime.widgets
    val build = when {
        result.compiled -> R.string.eta_review_compiled
        result.observation?.launcher == "error" -> R.string.eta_review_invalid
        else -> R.string.eta_recovery_unverified
    }
    val pages = result.pages(engine.specs, engine.pages, engine::itemsOn)
    val status = mutableListOf(stringResource(R.string.eta_review_written), stringResource(build))
    for (id in pages.orEmpty()) status += stringResource(R.string.eta_ws_page, id)
    if (pages?.isEmpty() == true) status += stringResource(R.string.eta_review_no_page)
    EtaText(status.joinToString(" · "), Modifier.padding(6.dp), size = 13, color = etaUi.secondary)
    result.observation?.reason?.takeIf { result.observation.launcher == "error" }?.let {
        EtaText(it, size = 13, color = etaUi.danger, maxLines = 4)
    }
    EtaPill(stringResource(R.string.eta_workshop_preview), icon = EtaIcon.Frame, onClick = show)
}

@Composable
internal fun EtaProjectPreview(name: String, onClose: () -> Unit, onBack: () -> Unit, source: () -> String) {
    var program by remember { mutableStateOf<Program?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            program = withContext(Dispatchers.IO) { etaCompileProjectPreview(source()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    EtaMobileSheet(name, onClose, onBack, secure = true) {
        val checked = program
        if (checked == null || failed) {
            EtaText(stringResource(if (failed) R.string.eta_review_preview_blocked else R.string.settings_checking),
                Modifier.padding(16.dp), size = 14)
        } else {
            val scope = rememberCoroutineScope()
            val close by rememberUpdatedState(onBack)
            val instance = remember(checked) { etaDraftInstance(checked, { failed = true }, { close() }) }
            DisposableEffect(instance) {
                instance.start(scope) { true }
                onDispose { instance.stop().invoke() }
            }
            EtaText(stringResource(R.string.eta_review_preview_note), Modifier.padding(12.dp), size = 13, color = etaUi.secondary)
            Box(Modifier.fillMaxWidth().weight(1f)) {
                LauncherDirection {
                    if (checked.kind == OwlKind.App) {
                        val spec = remember(checked) { WidgetSpec(File(name), checked.name, 1, 0, checked, kind = OwlKind.App) }
                        OwlAppWindow(spec, instance)
                    } else {
                        WidgetContent(instance, Modifier.fillMaxSize(), checked.size)
                    }
                }
            }
        }
    }
}
