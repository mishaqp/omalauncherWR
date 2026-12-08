package dev.omalauncher.eta

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LauncherDirection
import dev.omalauncher.ui.home.OwlAppWindow
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.OwlKind
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun EtaWorkshopScreen(runtime: Runtime, chat: EtaChatModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val colors = etaUi
    val scope = rememberCoroutineScope()
    val runner = remember(runtime, chat) { EtaWorkshopRunner(context, runtime, chat) }
    val files = remember(runtime) { EtaWorkshopFiles(File(context.filesDir, "eta-workshop"), runtime.widgets.dir) }
    var work by remember { mutableStateOf<Job?>(null) }
    var choice by remember { mutableStateOf<EtaWorkshopModel?>(null) }
    var agent by remember { mutableStateOf<EtaConsoleAgent?>(null) }
    var catalogue by remember { mutableStateOf<EtaConsoleCatalogue?>(null) }
    var kind by remember { mutableStateOf<EtaWorkshopKind?>(null) }
    var project by remember { mutableStateOf<EtaWorkshopProject?>(null) }
    var recent by remember { mutableStateOf<List<EtaWorkshopProject>>(emptyList()) }
    var checked by remember { mutableStateOf<EtaWorkshopChecked?>(null) }
    var preview by remember { mutableStateOf(false) }
    var previewBusy by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf("") }
    var repairing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var added by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    val genericFailure = stringResource(R.string.eta_chat_run_error)
    fun showFailure(e: Exception) {
        error = when (e) {
            is EtaLocalCodexFailure -> "$genericFailure (${e.reason})"
            is IllegalArgumentException, is IllegalStateException -> chat.profiles.fold(e.message ?: genericFailure) { value, config -> config.redact(value) }.take(2400)
            else -> genericFailure
        }
    }
    fun loadProjects(next: EtaWorkshopKind) {
        kind = next
        project = null
        checked = null
        recent = emptyList()
        prompt = ""
        error = null
        added = false
        previewError = null
        work = scope.launch {
            try {
                val (projects, compiled) = withContext(Dispatchers.IO) {
                    val available = files.projects(next)
                    available to available.firstOrNull()?.let { runCatching { etaCheckWorkshopSource(it.source) }.getOrNull() }
                }
                recent = projects
                project = projects.firstOrNull() ?: files.fresh(next)
                checked = compiled
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showFailure(e)
            } finally { work = null }
        }
    }
    fun newProject() {
        project = kind?.let(files::fresh)
        checked = null
        prompt = ""
        error = null
        added = false
        previewError = null
    }
    fun reselect() {
        choice = null
        agent = null
        catalogue = null
        error = null
    }
    val close = {
        if (!previewBusy) {
            work?.cancel()
            onClose()
        }
    }
    EtaMobileSheet(stringResource(R.string.eta_workshop_title), onClose = close) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val selected = choice
            val available = catalogue
            val consoleAgent = agent
            if (selected == null) {
                EtaText(stringResource(R.string.eta_chat_select_model), size = 15, strong = true)
                if (consoleAgent != null) {
                    EtaActionRow(stringResource(R.string.eta_chat_back), EtaIcon.Collapse, enabled = work == null, onClick = ::reselect)
                    if (available != null) {
                        val options = available.models.filter { available.allowModelSelection || it.id == available.current.model }
                        if (options.isEmpty()) EtaActionRow(consoleAgent.label, EtaIcon.Terminal, detail = available.current.model) {
                            choice = EtaWorkshopModel.Console(consoleAgent, available.current, available.current.model ?: consoleAgent.label)
                        }
                        for (row in options) {
                            EtaActionRow(row.name, EtaIcon.Terminal, detail = consoleAgent.label) {
                                val settings = if (row.id == available.current.model) available.current else EtaConsoleSettings(model = row.id)
                                choice = EtaWorkshopModel.Console(consoleAgent, settings, row.name)
                            }
                        }
                    }
                } else {
                    for (profile in chat.profiles) {
                        EtaActionRow(profile.modelLabel, EtaIcon.Chat, detail = profile.provider.label, enabled = work == null) {
                            choice = EtaWorkshopModel.Api(profile.profileKey, profile.modelLabel)
                            error = null
                        }
                    }
                    for (cli in EtaConsoleAgent.entries) {
                        EtaActionRow(stringResource(cli.title), EtaIcon.Terminal, enabled = work == null && chat.archAvailable) {
                            agent = cli
                            error = null
                            work = scope.launch {
                                try { catalogue = runner.models(cli) }
                                catch (e: CancellationException) { throw e }
                                catch (e: Exception) { showFailure(e) }
                                finally { work = null }
                            }
                        }
                    }
                    if (chat.profiles.isEmpty() && !chat.archAvailable) {
                        EtaText(stringResource(R.string.eta_chat_open_settings), size = 13, color = colors.secondary)
                    }
                }
            } else {
                EtaActionRow(selected.label, EtaIcon.Chat, detail = stringResource(R.string.eta_chat_select_model), enabled = work == null, onClick = ::reselect)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((type, label) in listOf(EtaWorkshopKind.Program to R.string.eta_workshop_program,
                        EtaWorkshopKind.Game to R.string.eta_workshop_game)) {
                        EtaPill(stringResource(label), enabled = work == null, selected = kind == type, modifier = Modifier.weight(1f)) {
                            if (kind != type) loadProjects(type)
                        }
                    }
                }
                val current = project
                val candidate = checked
                if (current != null) {
                    if (candidate != null) {
                        EtaText(candidate.program.name, size = 17, strong = true, maxLines = 2)
                        EtaText(stringResource(R.string.eta_workshop_checked, Compiler.LEVEL), size = 12, color = colors.secondary)
                        for (warning in candidate.program.warnings.take(3)) EtaText(warning, size = 12, color = colors.secondary, maxLines = 2)
                        EtaPill(stringResource(R.string.eta_workshop_preview), work == null, primary = true,
                            modifier = Modifier.fillMaxWidth()) { error = null; preview = true }
                        EtaPill(stringResource(R.string.eta_workshop_new), work == null, modifier = Modifier.fillMaxWidth(), onClick = ::newProject)
                    }
                    EtaField(prompt, { prompt = it.take(4096) }, stringResource(R.string.eta_workshop_prompt), enabled = work == null, multiline = true)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EtaPill(stringResource(R.string.eta_workshop_generate), enabled = prompt.isNotBlank() && work == null,
                            primary = candidate == null, modifier = Modifier.weight(1f)) {
                            val request = prompt.trim()
                            val diagnostic = previewError
                            error = null
                            added = false
                            work = scope.launch {
                                try {
                                    val result = runner.generate(selected, current, request, diagnostic) { fixing ->
                                        withContext(Dispatchers.Main.immediate) { repairing = fixing }
                                    }
                                    val updated = withContext(Dispatchers.IO) {
                                        files.save(current.copy(source = result.source, title = result.program.name))
                                    }
                                    project = updated
                                    recent = (listOf(updated) + recent).distinctBy(EtaWorkshopProject::id)
                                    checked = result
                                    previewError = null
                                    prompt = ""
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { showFailure(e) }
                                finally { repairing = false; work = null }
                            }
                        }
                        if (work != null) EtaIconButton(EtaIcon.Stop, stringResource(R.string.eta_run_stop)) { work?.cancel() }
                    }
                    val others = recent.filter { it.id != current.id }.take(8)
                    if (others.isNotEmpty()) {
                        EtaText(stringResource(R.string.eta_chat_drawer_recent), size = 13, color = colors.secondary)
                        for (item in others) EtaActionRow(item.title.ifBlank { item.fileName }, EtaIcon.File, enabled = work == null) {
                            prompt = ""
                            error = null
                            added = false
                            previewError = null
                            work = scope.launch {
                                try {
                                    checked = withContext(Dispatchers.Default) { etaCheckWorkshopSource(item.source) }
                                    project = item
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { showFailure(e) }
                                finally { work = null }
                            }
                        }
                    }
                }
            }
            if (work != null) EtaText(stringResource(if (repairing) R.string.eta_workshop_repair else R.string.settings_checking), size = 13, color = colors.secondary)
            if (added) EtaText(stringResource(R.string.eta_workshop_added), size = 13, color = colors.success)
            error?.let { EtaText(it, size = 13, color = colors.danger, maxLines = 12) }
        }
    }
    val current = project
    val candidate = checked
    if (preview && current != null && candidate != null) {
        EtaWorkshopPreview(runtime, current, candidate, previewBusy, { preview = false }, { previewError = it }) { sha ->
            previewBusy = true
            scope.launch {
                try {
                    val updated = withContext(Dispatchers.IO) {
                        val job = currentCoroutineContext()
                        files.publish(current, sha) { job.ensureActive() }
                    }
                    project = updated
                    recent = recent.map { if (it.id == updated.id) updated else it }
                    added = true
                    preview = false
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { showFailure(e); preview = false }
                finally { previewBusy = false }
            }
        }
    }
}

@Composable
private fun EtaWorkshopPreview(
    runtime: Runtime, project: EtaWorkshopProject, candidate: EtaWorkshopChecked,
    saving: Boolean, onClose: () -> Unit, onDiagnostic: (String) -> Unit, onPublish: (String) -> Unit,
) {
    val colors = etaUi
    val scope = rememberCoroutineScope()
    var error by remember(candidate.sha) { mutableStateOf<String?>(null) }
    var ready by remember(candidate.sha) { mutableStateOf(false) }
    var laidOut by remember(candidate.sha) { mutableStateOf(false) }
    val dismiss by rememberUpdatedState { if (!saving) onClose() }
    val report by rememberUpdatedState(onDiagnostic)
    val spec = remember(project.id, candidate.sha) {
        WidgetSpec(File(project.fileName), candidate.program.name, 1, 0, candidate.program, kind = OwlKind.App)
    }
    val instance = remember(runtime, project.id, candidate.sha) {
        runtime.widgets.workshopPreview(candidate.program, { error = it; report(it.take(2400)) }, { dismiss() })
    }
    DisposableEffect(instance) {
        instance.start(scope) { true }
        onDispose(instance::stop)
    }
    LaunchedEffect(instance) {
        snapshotFlow { laidOut }.first { it }
        withTimeoutOrNull(1200) { snapshotFlow { instance.loaded() }.first { it } }
        withFrameNanos { }
        ready = true
    }
    Dialog(onDismissRequest = { if (!saving) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                EtaText(stringResource(R.string.eta_workshop_preview), Modifier.weight(1f), size = 16, strong = true)
                EtaIconButton(EtaIcon.Close, stringResource(R.string.eta_chat_back), enabled = !saving, onClick = onClose)
            }
            Box(Modifier.fillMaxWidth().weight(1f).onSizeChanged { laidOut = it.width > 0 && it.height > 0 }) {
                LauncherDirection { OwlAppWindow(spec, instance) }
            }
            Column(Modifier.fillMaxWidth().background(colors.surface).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                EtaText(stringResource(R.string.eta_workshop_preview_note), size = 12, color = colors.secondary)
                error?.let { EtaText(it, size = 13, color = colors.danger, maxLines = 5) }
                EtaPill(stringResource(if (project.publishedSha == null) R.string.eta_workshop_publish else R.string.eta_workshop_update),
                    enabled = ready && error == null && !saving, primary = true, modifier = Modifier.fillMaxWidth()) { onPublish(candidate.sha) }
            }
        }
    }
}
