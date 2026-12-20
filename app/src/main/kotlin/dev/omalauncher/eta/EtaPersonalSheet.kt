package dev.omalauncher.eta

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.InstantActivity
import dev.omalauncher.R
import dev.omalauncher.Runtime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object EtaPersonalSelection {
    var version by mutableIntStateOf(0)
        private set

    fun changed() {
        version++
    }

    var pending by mutableStateOf<Pair<String, String>?>(null)
        private set

    fun showScenario(model: EtaChatModel, scenarioId: String) {
        if (etaScenarioIdValid(scenarioId)) pending = model.sessionId to scenarioId
    }

    fun clear(selection: Pair<String, String>) {
        if (pending == selection) pending = null
    }
}

internal fun etaOpenScenario(context: Context, id: String) {
    if (etaScenarioIdValid(id)) InstantActivity.startInstantly(context, EtaChatActivity.scenarioIntent(context, id))
}

@Composable
internal fun EtaPersonalShortcut(runtime: Runtime, model: EtaChatModel, onLocal: (String) -> Unit) {
    val selection = EtaPersonalSelection.pending ?: return
    if (selection.first == model.sessionId && !model.loading) {
        EtaPersonalSheet(runtime, model, { EtaPersonalSelection.clear(selection) }, onLocal, scenario = selection.second)
    }
}

@Composable
internal fun EtaPersonalSheet(
    runtime: Runtime,
    model: EtaChatModel,
    onClose: () -> Unit,
    onLocal: (String) -> Unit,
    initialCommand: String? = null,
    scenario: String? = null,
) {
    val app = LocalContext.current.applicationContext
    val owner = etaPersonalOwner(model)
    val store = remember(app) { EtaChatStore(app, null) }
    val library = remember(owner, store) { etaPersonalLibrary(store, owner) }
    var page by remember(model, owner, initialCommand, scenario) {
        mutableStateOf(EtaNoteScope.User.takeUnless { initialCommand != null || scenario != null })
    }
    val tabs = listOf(
        Triple(EtaNoteScope.User, R.string.eta_personal_user, "eta_personal_user"),
        Triple(EtaNoteScope.Workspace, R.string.eta_personal_workspace, "eta_personal_workspace"),
        Triple(EtaNoteScope.Project, R.string.eta_personal_project, "eta_personal_project"),
        Triple(null, R.string.eta_personal_commands, "eta_personal_commands"),
    )
    EtaMobileSheet(stringResource(R.string.eta_personal_title), onClose = onClose, secure = true) {
        Column(
            Modifier.fillMaxWidth().weight(1f, fill = false).testTag("eta_personal").padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (scenario == null) {
                val scroll = rememberScrollState()
                Row(Modifier.fillMaxWidth().horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    tabs.forEach { (tab, label, tag) ->
                        EtaPill(stringResource(label), selected = page == tab, modifier = Modifier.testTag(tag)) { page = tab }
                    }
                }
            }
            key(owner, model, page, scenario) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val scope = page
                    if (model.loading) EtaText(stringResource(R.string.settings_checking))
                    else if (model.readFailed || model.profileMissing) EtaText(stringResource(R.string.eta_personal_unavailable), color = etaUi.secondary)
                    else if (scope == null) {
                        EtaCommandList(runtime, model, library.commands, onClose, onLocal, initialCommand, scenario)
                    } else key(runtime.widgets.activePage, runtime.widgets.layout.screen, model.projectWorkspace) {
                        EtaMemoryEditor(runtime, model, library, store, scope)
                    }
                }
            }
        }
    }
}

private inline fun <T> withLayoutEdit(block: () -> T): T {
    val mutex = EtaWorkspaceWrites.mutex
    if (!mutex.tryLock()) throw EtaPersonalConflict()
    return try {
        block()
    } finally {
        mutex.unlock()
    }
}

@Composable
private fun EtaMemoryEditor(
    runtime: Runtime,
    model: EtaChatModel,
    library: EtaPersonalLibrary,
    store: EtaChatStore,
    scope: EtaNoteScope,
) {
    val colors = etaUi
    val jobs = rememberCoroutineScope()
    val owner = etaPersonalOwner(model)
    val project = model.projectWorkspace
    var initial by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var legacy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var saved by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var desk by remember(reload) { mutableStateOf(etaPersonalDesktop(runtime)) }
    LaunchedEffect(reload) {
        busy = true
        error = null
        initial = null
        saved = false
        rejected = false
        legacy = false
        try {
            val value = withContext(Dispatchers.IO) { library.read(scope, desk, project) }
            initial = value
            text = value
            if (scope == EtaNoteScope.Project && value.isEmpty()) {
                legacy = withContext(Dispatchers.IO) {
                    EtaProjectMemory(store.privateFiles("project-notes-v1")).load(project).isNotBlank()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = R.string.eta_project_memory_storage
        } finally {
            busy = false
        }
    }

    fun save(value: String) {
        val expected = initial ?: return
        if (busy) return
        if (model.credentials.any { it.hasSecretIn(value) }) {
            error = R.string.eta_chat_key_in_message
            return
        }
        busy = true
        error = null
        jobs.launch {
            try {
                if (owner != etaPersonalOwner(model) || project != model.projectWorkspace) throw EtaPersonalConflict()
                if (scope == EtaNoteScope.Workspace) {
                    if (desk != etaPersonalDesktop(runtime)) throw EtaPersonalConflict()
                    if (desk.isEmpty() && value.isNotBlank()) desk = withLayoutEdit { etaPersonalSaveDesktop(runtime) }
                }
                val target = desk
                withContext(Dispatchers.IO) { library.update(scope, target, project, expected, value) }
                initial = value
                text = value
                saved = true
                rejected = false
                legacy = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = when (failure) {
                    is EtaPersonalConflict -> R.string.eta_personal_conflict
                    is EtaProjectMemoryFull -> R.string.eta_project_memory_full
                    else -> R.string.eta_project_memory_storage
                }
            } finally {
                busy = false
            }
        }
    }

    val label = when (scope) {
        EtaNoteScope.User -> model.consoleAgent?.label ?: model.config?.modelLabel ?: stringResource(R.string.eta_personal_offline)
        EtaNoteScope.Workspace -> stringResource(R.string.eta_personal_page, runtime.widgets.activePage)
        EtaNoteScope.Project -> project
    }
    EtaText(label, strong = true)
    EtaText(stringResource(R.string.eta_personal_disclosure), size = 13, color = colors.secondary)
    EtaField(
        value = text,
        onChange = {
            rejected = !etaProjectMemoryTextValid(it)
            if (!rejected) text = it
            error = null
            saved = false
        },
        placeholder = stringResource(R.string.eta_personal_note),
        modifier = Modifier.testTag("eta_personal_note").heightIn(min = 96.dp),
        enabled = initial != null && !busy,
        multiline = true,
    )
    if (legacy && text.isEmpty()) {
        EtaPill(stringResource(R.string.eta_personal_import), enabled = !busy) {
            busy = true
            jobs.launch {
                try {
                    text = withContext(Dispatchers.IO) { EtaProjectMemory(store.privateFiles("project-notes-v1")).load(project) }
                    legacy = false
                    saved = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = R.string.eta_project_memory_storage
                } finally {
                    busy = false
                }
            }
        }
    }
    if (rejected) EtaText(stringResource(R.string.eta_project_memory_limit, ETA_PROJECT_MEMORY_LIMIT), color = colors.danger, size = 13)
    if (saved) EtaText(stringResource(R.string.eta_chat_status_ready), color = colors.accent, size = 13)
    error?.let { problem ->
        EtaText(stringResource(problem), color = colors.danger, size = 13)
        if (initial == null || problem == R.string.eta_personal_conflict) {
            EtaPill(stringResource(R.string.home_refresh), enabled = !busy) { reload++ }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!initial.isNullOrEmpty()) {
            EtaPill(stringResource(R.string.home_clear_text), enabled = !busy) {
                text = ""
                saved = false
                rejected = false
            }
        }
        EtaPill(
            stringResource(R.string.eta_chat_save),
            enabled = !busy && initial != null && text != initial && !rejected,
            primary = true,
            modifier = Modifier.weight(1f).testTag("eta_personal_save"),
        ) { save(text.takeUnless(String::isBlank).orEmpty()) }
    }
}

private fun pinScenario(runtime: Runtime, command: EtaSavedCommand): Int? {
    val engine = runtime.widgets
    val current = engine.activePage
    if (!engine.loaded) return null
    val page = engine.pages.firstOrNull { it == current && it > 0 }
        ?: engine.pages.firstOrNull { it > 0 } ?: return null
    val id = command.id
    if (engine.shortcuts.items.none { it.key == "eta:$id" }) engine.shortcuts.addScenario(id, command.title, page)
    return page
}

private fun unpinScenario(runtime: Runtime, id: String) {
    val engine = runtime.widgets
    val key = "eta:$id"
    engine.layout.remove(key)
    engine.shortcuts.remove(key)
}

@Composable
private fun EtaCommandList(
    runtime: Runtime,
    model: EtaChatModel,
    storage: EtaSavedCommands,
    onClose: () -> Unit,
    onLocal: (String) -> Unit,
    initial: String?,
    selected: String?,
) {
    val context = LocalContext.current
    val jobs = rememberCoroutineScope()
    val colors = etaUi
    val owner = etaPersonalOwner(model)
    var items by remember { mutableStateOf<List<EtaSavedCommand>?>(null) }
    var edit by remember { mutableStateOf(initial?.let { EtaSavedCommand(body = it, local = true) }) }
    var filling by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var rejected by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var pinnedTo by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(reload) {
        busy = true
        error = null
        try {
            val rows = withContext(Dispatchers.IO) { storage.list() }
            items = rows
            if (selected != null) {
                edit = rows.firstOrNull { it.id == selected }
                filling = edit?.template == true
                if (edit == null) error = R.string.eta_personal_unavailable
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = R.string.eta_chat_storage_error
        } finally {
            busy = false
        }
    }

    val entry = edit
    val existing = items?.firstOrNull { it.id == entry?.id }
    val pinned = entry?.let { command -> runtime.widgets.shortcuts.items.any { it.key == "eta:${command.id}" } } == true

    fun hasKey(command: EtaSavedCommand) =
        model.credentials.any { it.hasSecretIn(command.title) || it.hasSecretIn(command.body) }

    fun verified(action: () -> Unit) {
        val expected = existing ?: return
        if (busy) return
        busy = true
        error = null
        jobs.launch {
            try {
                withContext(Dispatchers.IO) { storage.requireCurrent(expected) }
                if (owner != etaPersonalOwner(model) || edit != expected || hasKey(expected)) throw EtaPersonalConflict()
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = if (failure is EtaPersonalConflict) R.string.eta_personal_conflict else R.string.eta_chat_storage_error
            } finally {
                busy = false
            }
        }
    }

    fun save(next: EtaSavedCommand?) {
        if (busy) return
        if (next != null && hasKey(next)) {
            error = R.string.eta_chat_key_in_message
            return
        }
        busy = true
        error = null
        jobs.launch {
            try {
                if (owner != etaPersonalOwner(model)) throw EtaPersonalConflict()
                items = if (pinned && existing != null && existing.title != next?.title) {
                    withLayoutEdit {
                        withContext(NonCancellable) {
                            val rows = withContext(Dispatchers.IO) { storage.replace(existing, next) }
                            if (next == null) unpinScenario(runtime, existing.id)
                            else runtime.widgets.shortcuts.renameScenario(next.id, next.title)
                            rows
                        }
                    }
                } else withContext(Dispatchers.IO) { storage.replace(existing, next) }
                EtaPersonalSelection.changed()
                edit = next
                if (selected != null && next == null) onClose()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = if (failure is EtaPersonalConflict) R.string.eta_personal_conflict else R.string.eta_chat_storage_error
            } finally {
                busy = false
                deleting = false
            }
        }
    }

    if (busy && items == null) EtaText(stringResource(R.string.settings_checking))
    error?.let { problem ->
        val message = if (problem == R.string.eta_chat_input_limit) stringResource(problem, ETA_PROMPT_LIMIT) else stringResource(problem)
        EtaText(message, color = colors.danger, size = 13)
        if (items == null || problem == R.string.eta_personal_conflict) EtaPill(stringResource(R.string.home_refresh), enabled = !busy) {
            edit = null
            reload++
        }
    }
    if (items == null) return
    if (entry == null) {
        if (selected != null) return
        val rows = items.orEmpty()
        val crash = etaCrashRecipe()
        EtaActionRow(crash.title, EtaIcon.Alert, detail = stringResource(R.string.eta_recipe_events),
            modifier = Modifier.testTag("eta_recipe_crash")) {
            edit = crash
            filling = true
            error = null
        }
        EtaPill(
            stringResource(R.string.eta_personal_new),
            enabled = rows.size < ETA_SAVED_COMMAND_LIMIT,
            modifier = Modifier.fillMaxWidth().testTag("eta_command_new"),
            icon = EtaIcon.Plus,
        ) {
            edit = EtaSavedCommand(body = model.draft.takeIf(::etaProjectMemoryTextValid).orEmpty())
            filling = false
            error = null
        }
        for (command in rows) {
            EtaActionRow(
                command.title,
                when {
                    command.favorite -> EtaIcon.Star
                    command.local -> EtaIcon.Frame
                    else -> EtaIcon.Chat
                },
                detail = stringResource(when {
                    command.local -> R.string.eta_personal_local
                    command.template -> R.string.eta_recipe_parameters
                    else -> R.string.eta_handoff_open_draft
                }),
            ) {
                edit = command
                filling = command.template
                error = null
            }
        }
        return
    }

    if (filling && entry.template) {
        key(entry.id, model.config?.conversationKey, model.consoleAgent) {
            EtaRecipeForm(model, entry, busy, onEdit = { filling = false }) { preview ->
                fun applyDraft() {
                    if (!model.canChooseOptions || !preview.current(model) || owner != etaPersonalOwner(model) ||
                        edit != entry || !preview.after.etaPromptFits()) error = R.string.eta_personal_conflict
                    else if (model.credentials.any { it.hasSecretIn(preview.after) }) error = R.string.eta_chat_key_in_message
                    else {
                        model.updateDraft(preview.after)
                        if (model.draft == preview.after) onClose()
                    }
                }
                if (existing != null) verified(::applyDraft) else applyDraft()
            }
        }
        return
    }

    fun change(value: EtaSavedCommand) {
        rejected = !etaProjectMemoryTextValid(value.body) || value.title.length > ETA_COMMAND_TITLE_LIMIT
        if (!rejected) edit = value
        error = null
        deleting = false
        pinnedTo = null
    }

    val saved = existing == entry
    val usable = saved && !busy && !rejected && !deleting && !hasKey(entry)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        EtaPill(
            stringResource(R.string.eta_surface_ask), enabled = !busy, selected = !entry.local,
            modifier = Modifier.weight(1f).testTag("eta_command_agent"),
        ) { change(entry.copy(local = false)) }
        EtaPill(
            stringResource(R.string.eta_personal_local), enabled = !busy && !entry.template, selected = entry.local,
            modifier = Modifier.weight(1f).testTag("eta_command_local"),
        ) { change(entry.copy(local = true, template = false)) }
    }
    EtaField(
        entry.title, { change(entry.copy(title = it)) }, stringResource(R.string.eta_personal_name),
        modifier = Modifier.testTag("eta_command_title"), enabled = !busy,
    )
    EtaField(
        entry.body, { change(entry.copy(body = it)) }, stringResource(R.string.eta_personal_command),
        modifier = Modifier.heightIn(min = 88.dp).testTag("eta_command_body"), enabled = !busy, multiline = true,
    )
    if (!entry.local) {
        EtaPill(stringResource(R.string.eta_recipe_parameters), enabled = !busy, selected = entry.template,
            icon = EtaIcon.Preferences, modifier = Modifier.testTag("eta_recipe_enable")) {
            change(entry.copy(template = !entry.template))
        }
    }
    if (entry.template) EtaRecipeInserts(entry, !busy, ::change)
    else EtaText(stringResource(if (entry.local) R.string.eta_personal_examples else R.string.eta_surface_context),
        size = 13, color = colors.secondary)
    if (rejected) EtaText(stringResource(R.string.eta_project_memory_limit, ETA_PROJECT_MEMORY_LIMIT), color = colors.danger, size = 13)
    if (hasKey(entry)) EtaText(stringResource(R.string.eta_chat_key_in_message), color = colors.danger, size = 13)
    EtaPill(
        stringResource(if (entry.favorite) R.string.eta_console_favorite_remove else R.string.eta_console_favorite_add),
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().testTag("eta_command_favorite"),
        icon = EtaIcon.Star,
    ) {
        val updated = entry.copy(favorite = !entry.favorite)
        if (saved) save(updated) else change(updated)
    }
    if (!saved) {
        EtaPill(
            stringResource(R.string.eta_chat_save), enabled = !busy && !rejected && entry.valid && !hasKey(entry),
            primary = true, modifier = Modifier.fillMaxWidth().testTag("eta_command_save"),
        ) { save(entry.copy(title = entry.title.trim())) }
    } else {
        EtaPill(
            stringResource(when {
                entry.local -> R.string.eta_personal_run
                entry.template -> R.string.eta_recipe_parameters
                else -> R.string.eta_handoff_open_draft
            }),
            enabled = usable && (entry.local || model.canChooseOptions),
            primary = true,
            modifier = Modifier.fillMaxWidth().testTag("eta_command_run"),
        ) {
            verified {
                if (entry.template) filling = true
                else if (entry.local) {
                    if (!EtaPrivacy.allowed(context, "workspace_change", model)) {
                        error = R.string.eta_access_denied
                    } else {
                        onClose()
                        onLocal(entry.body)
                    }
                } else if (model.canChooseOptions) {
                    val draft = etaAppendCommand(model.draft, entry.body)
                    if (!draft.etaPromptFits()) error = R.string.eta_chat_input_limit
                    else {
                        model.updateDraft(draft)
                        if (model.draft == draft) onClose()
                    }
                }
            }
        }
        EtaPill(
            stringResource(if (pinned) R.string.eta_personal_unpin else R.string.eta_personal_pin),
            enabled = usable && runtime.widgets.loaded, modifier = Modifier.fillMaxWidth().testTag("eta_command_pin"),
            icon = if (pinned) EtaIcon.Unpin else EtaIcon.Pin,
        ) {
            verified {
                withLayoutEdit {
                    if (pinned != runtime.widgets.shortcuts.items.any { it.key == "eta:${entry.id}" }) throw EtaPersonalConflict()
                    if (pinned) {
                        unpinScenario(runtime, entry.id)
                        pinnedTo = null
                    } else {
                        pinnedTo = pinScenario(runtime, entry)
                        if (pinnedTo == null) error = R.string.eta_personal_no_page
                    }
                }
            }
        }
        pinnedTo?.let { EtaText(stringResource(R.string.eta_personal_page, it), size = 13, color = colors.accent) }
    }
    if (deleting) EtaText(stringResource(R.string.eta_personal_remove, entry.title), size = 13, color = colors.danger)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EtaPill(
            stringResource(if (deleting) R.string.files_cancel else R.string.eta_chat_back),
            enabled = !busy, modifier = Modifier.weight(1f),
        ) {
            if (deleting) deleting = false
            else if (selected != null) onClose()
            else {
                edit = null
                rejected = false
                error = null
                pinnedTo = null
            }
        }
        if (existing != null) {
            EtaPill(stringResource(R.string.files_delete), enabled = !busy, modifier = Modifier.weight(1f).testTag("eta_command_delete")) {
                if (deleting) save(null) else deleting = true
            }
        }
    }
}
