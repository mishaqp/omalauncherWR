package dev.omalauncher.eta

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.omalauncher.R
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun etaAnswerEvidence(model: EtaChatModel, messages: List<EtaMessage>): Map<Int, List<EtaAnswerSource>> {
    val history = remember(model, messages, model.branchRevision) { model.sourceHistory() }
    return key(history) {
        val sources by produceState(emptyMap<Int, List<EtaAnswerSource>>()) {
            value = withContext(Dispatchers.Default) { history.collect(messages) }
        }
        sources
    }
}

private fun openEtaSource(context: Context, url: String) {
    val page = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
    try {
        context.startActivity(page)
        return
    } catch (_: ActivityNotFoundException) {
    } catch (_: SecurityException) {
    }
    Toast.makeText(context, R.string.eta_control_no_browser, Toast.LENGTH_SHORT).show()
}

@Composable
internal fun EtaAnswerReferences(evidence: List<EtaAnswerSource>, markdown: List<EtaMd>) {
    val sources = remember(evidence, markdown) { etaAnswerSources(evidence, markdown) }
    if (sources.isEmpty()) return
    val context = LocalContext.current
    val title = stringResource(if (sources.all { it.kind == EtaAnswerSourceKind.Link }) R.string.eta_source_links
        else R.string.eta_source_title)
    var open by remember(sources) { mutableStateOf(false) }
    EtaPill("$title · ${sources.size}", modifier = Modifier.testTag("eta_answer_sources")) { open = true }
    if (open) EtaMobileSheet(title, { open = false }, secure = true) {
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(12.dp)) {
            for (kind in EtaAnswerSourceKind.entries) {
                val group = sources.filter { it.kind == kind }
                if (group.isEmpty()) continue
                val label = when (kind) {
                    EtaAnswerSourceKind.Citation -> R.string.eta_source_title
                    EtaAnswerSourceKind.File -> R.string.eta_source_files
                    EtaAnswerSourceKind.Link -> R.string.eta_source_links
                }
                if (group.size != sources.size || kind == EtaAnswerSourceKind.File) item {
                    EtaText(stringResource(label), Modifier.padding(8.dp), color = etaUi.secondary, size = 13)
                }
                items(group) { source ->
                    if (kind == EtaAnswerSourceKind.File) SelectionContainer {
                        EtaText(source.value, Modifier.fillMaxWidth().padding(10.dp), size = 14)
                    } else EtaActionRow(URI(source.value).host, EtaIcon.Globe, source.value) {
                        openEtaSource(context, source.value)
                    }
                }
            }
        }
    }
}

internal enum class EtaAnswerAction { Branch, Memory }

@Composable
internal fun EtaAnswerSheet(
    action: EtaAnswerAction, model: EtaChatModel, history: List<EtaMessage>, index: Int,
    onSelectConversation: (String) -> Unit, close: () -> Unit,
) {
    val owner = remember { etaPersonalOwner(model) }
    val workspace = remember { model.projectWorkspace }
    val original = remember { history }
    if (original !== history || owner != etaPersonalOwner(model) || workspace != model.projectWorkspace ||
        model.profileMissing || !model.canChooseOptions || model.hasInterruptedRun) {
        SideEffect { close() }
        return
    }
    when (action) {
        EtaAnswerAction.Branch -> EtaBranchReview(model, original[index], index, owner, onSelectConversation, close)
        EtaAnswerAction.Memory -> EtaMemoryReview(model, original, index, owner, workspace, close)
    }
}

@Composable
private fun EtaBranchReview(
    model: EtaChatModel, row: EtaMessage, index: Int, owner: String, onSelectConversation: (String) -> Unit, close: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val revision = remember { model.branchRevision }
    val recipient = remember { model.config?.conversationKey }
    val console = remember { model.consoleAgent }
    var writing by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val title = stringResource(R.string.eta_source_branch)
    val text = row.text.ifBlank { row.attachmentNames.joinToString() }
    val name = listOf(stringResource(R.string.eta_branch76_name), etaHistoryShortTitle(text))
        .filter(String::isNotBlank).joinToString(" · ")
    EtaMobileSheet(title, { if (!writing) close() }, secure = true) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EtaText(stringResource(if (row.role == "user") R.string.eta_chat_user else R.string.eta_chat_assistant),
                size = 13, color = etaUi.secondary)
            EtaText(text.etaTextPrefix(240), size = 14, maxLines = 4)
            EtaText(stringResource(R.string.eta_branch76_detail), size = 13, color = etaUi.secondary)
            problem?.let { EtaText(stringResource(it), size = 13, color = etaUi.danger) }
            EtaPill(stringResource(R.string.eta_chat_new), enabled = !writing && revision != null, primary = true,
                modifier = Modifier.fillMaxWidth().testTag("eta_confirm_branch")) {
                if (writing || revision == null) return@EtaPill
                if (model.branchRevision != revision || !model.canChooseOptions || model.hasInterruptedRun ||
                    EtaTasks.current !== model || etaPersonalOwner(model) != owner || model.config?.conversationKey != recipient ||
                    model.consoleAgent != console || model.messages.getOrNull(index) != row) {
                    problem = R.string.eta_chat_history_changed
                    return@EtaPill
                }
                writing = true
                val target = model.historyTarget
                val id = UUID.randomUUID().toString()
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        etaReadChatPart {
                            val archive = EtaChatStore(context.applicationContext, target).archive
                            archive.branchConversation(model.sessionId, id, revision, index, recipient, console, row, name)
                        }
                    }
                    writing = false
                    if (result.isFailure) {
                        problem = when (result.exceptionOrNull()) {
                            is EtaHistoryFull -> R.string.eta_chat_history_full
                            is EtaHistoryConflict -> R.string.eta_chat_history_changed
                            else -> R.string.eta_chat_storage_error
                        }
                    } else {
                        close()
                        if (EtaTasks.current === model && etaPersonalOwner(model) == owner && target == model.historyTarget &&
                            model.config?.conversationKey == recipient && model.consoleAgent == console && !model.running) {
                            onSelectConversation(id)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EtaMemoryReview(
    model: EtaChatModel, rows: List<EtaMessage>, index: Int, owner: String, path: String, close: () -> Unit,
) {
    var selected by remember { mutableStateOf(setOf(index)) }
    var excerpt by remember { mutableStateOf<String?>(null) }
    var initial by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    val editing = excerpt != null
    val indices = remember(rows) { rows.indices.filter { rows[it].role in setOf("user", "assistant") && rows[it].text.isNotBlank() } }
    val list = rememberLazyListState(indices.indexOf(index).coerceAtLeast(0))
    LaunchedEffect(model, owner, path) {
        try {
            initial = model.loadProjectNotes(path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            problem = R.string.eta_project_memory_storage
        }
    }
    val back: (() -> Unit)? = if (editing) ({ if (!saving) excerpt = null }) else null
    EtaMobileSheet(stringResource(R.string.eta_project_memory), { if (!saving) close() }, onBack = back, secure = true) {
        val loaded = initial
        val note = excerpt
        if (note == null) {
            EtaText(stringResource(R.string.eta_source_select), Modifier.padding(horizontal = 16.dp), size = 14)
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), state = list,
                contentPadding = PaddingValues(8.dp)) {
                items(indices, key = { it }) { i ->
                    val checked = i in selected
                    val row = rows[i]
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(EtaShapes.row).testTag("eta_memory_pick_$i")
                        .toggleable(checked, role = Role.Checkbox) { selected = if (it) selected + i else selected - i }
                        .padding(9.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        EtaMark(if (checked) EtaIcon.Check else EtaIcon.Plus, if (checked) etaUi.text else etaUi.secondary, Modifier.size(18.dp))
                        Column(Modifier.weight(1f)) {
                            EtaText(stringResource(if (row.role == "user") R.string.eta_chat_user else R.string.eta_chat_assistant),
                                size = 12, color = etaUi.secondary)
                            EtaText(row.text.etaTextPrefix(280), size = 14, maxLines = 3)
                        }
                    }
                }
            }
            problem?.let { EtaText(stringResource(it), Modifier.padding(horizontal = 16.dp), size = 13, color = etaUi.danger) }
            EtaPill(stringResource(R.string.eta_chat_question_next) + " · " + selected.size,
                enabled = selected.isNotEmpty() && loaded != null, primary = true,
                modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("eta_memory_review")) {
                val full = etaMemoryExcerpt(rows, selected)
                excerpt = etaBriefExcerpt(full, ETA_PROJECT_MEMORY_LIMIT + 1)
            }
        } else if (loaded != null) {
            val combined = remember(loaded, note) { etaAppendMemory(loaded, note) }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                EtaText(path, size = 14, strong = true)
                EtaText(stringResource(R.string.eta_project_memory_detail), size = 13, color = etaUi.secondary)
                EtaText(stringResource(R.string.eta_source_note), size = 13)
                EtaField(note, { excerpt = it }, stringResource(R.string.eta_project_memory_label),
                    modifier = Modifier.heightIn(min = 88.dp).testTag("eta_memory_excerpt"), enabled = !saving, multiline = true)
                if (combined == null) EtaText(stringResource(R.string.eta_project_memory_limit, ETA_PROJECT_MEMORY_LIMIT),
                    size = 13, color = etaUi.danger)
                problem?.let { EtaText(stringResource(it), size = 13, color = etaUi.danger) }
                EtaPill(stringResource(R.string.eta_chat_save), enabled = !saving && combined != null,
                    primary = true, modifier = Modifier.fillMaxWidth().testTag("eta_memory_commit")) {
                    if (saving || combined == null) return@EtaPill
                    saving = true
                    model.saveProjectNotes(path, combined, owner, loaded) { failure ->
                        saving = false
                        problem = failure
                        if (failure == null) close()
                    }
                }
            }
        }
    }
}
