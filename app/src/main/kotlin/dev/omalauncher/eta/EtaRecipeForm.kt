package dev.omalauncher.eta

import android.os.Process
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.diagnostics.DiagnosticShares
import dev.omalauncher.diagnostics.LauncherDiagnostics

@Composable
internal fun etaCrashRecipe(): EtaSavedCommand {
    val title = stringResource(R.string.eta_recipe_crash)
    val prompt = stringResource(R.string.eta_recipe_prompt, "{{app}}", "{{minutes}}")
    return remember(title, prompt) { EtaSavedCommand(title = title, body = "$prompt\n{{events}}", template = true) }
}

@Composable
internal fun EtaRecipeInserts(command: EtaSavedCommand, enabled: Boolean, change: (EtaSavedCommand) -> Unit) {
    EtaText(stringResource(R.string.eta_recipe_hint), size = 13,
        color = if (command.body.isBlank() || etaRecipeFields(command.body).isNotEmpty()) etaUi.secondary else etaUi.danger)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((key, title) in listOf("app" to R.string.activity_app, "minutes" to R.string.home_news_minutes,
            "events" to R.string.eta_recipe_events)) {
            EtaPill(stringResource(title), enabled = enabled, icon = EtaIcon.Plus) {
                val gap = if (command.body.isBlank()) "" else if (key == "events") "\n" else " "
                change(command.copy(body = command.body + gap + "{{$key}}"))
            }
        }
    }
}

@Composable
private fun EtaRecipeApp(runtime: Runtime, selected: String?, enabled: Boolean, choose: (String?) -> Unit) {
    if (selected != null) {
        EtaActionRow(stringResource(R.string.activity_app), EtaIcon.Search, detail = selected,
            enabled = enabled) { choose(null) }
        return
    }
    var query by remember { mutableStateOf("") }
    EtaField(query, { if (it.length <= 160) query = it }, stringResource(R.string.eta_recipe_app),
        enabled = enabled, icon = EtaIcon.Search, modifier = Modifier.testTag("eta_recipe_app"))
    val self = LocalContext.current.packageName
    val label = stringResource(R.string.app_name)
    val apps = runtime.androidApps.apps.toList()
    val choices = remember(apps, query, self, label) {
        val entries = listOf(self to label) + apps.map { it.component.packageName to it.label }
        entries.filter { it.first.contains(query.trim(), true) || it.second.contains(query.trim(), true) }
            .distinctBy { it.first }
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp)) {
        items(choices, key = { it.first }) { (pkg, name) ->
            EtaActionRow(name, EtaIcon.Frame, detail = pkg, enabled = enabled) { choose(pkg) }
        }
    }
}

@Composable
private fun EtaRecipeEvents(minutes: Int, enabled: Boolean): String {
    var rows by remember { mutableStateOf<List<String>?>(null) }
    var included by remember { mutableStateOf(setOf<Int>()) }
    var expanded by remember { mutableStateOf(false) }
    fun refresh() {
        val session = LauncherDiagnostics.session()
        rows = etaRecipeEvents(session.events, LauncherDiagnostics.clock() - Process.getStartElapsedRealtime(), minutes)
        included = emptySet()
        expanded = true
    }
    EtaText(stringResource(R.string.eta_recipe_privacy), size = 13, color = etaUi.secondary)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val count = if (rows == null) "" else " · ${included.size}/${rows?.size}"
        EtaPill(stringResource(R.string.eta_recipe_events) + count, enabled = enabled, icon = EtaIcon.Clock,
            modifier = Modifier.weight(1f).testTag("eta_recipe_events")) {
            if (rows == null) refresh() else expanded = !expanded
        }
        if (rows != null) EtaIconButton(EtaIcon.Retry, stringResource(R.string.home_refresh), enabled, onClick = ::refresh)
    }
    val entries = rows.orEmpty()
    if (expanded && entries.isNotEmpty()) {
        EtaPill(stringResource(R.string.eta_chat_filter_all), enabled = enabled) {
            included = if (included.size == entries.size) emptySet() else entries.indices.toSet()
        }
        for ((index, line) in entries.withIndex()) {
            val checked = index in included
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(checked, enabled, Role.Checkbox) {
                included = if (it) included + index else included - index
            }.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                EtaMark(if (checked) EtaIcon.Check else EtaIcon.Plus, if (checked) etaUi.accent else etaUi.secondary, Modifier.size(16.dp))
                EtaText(line, size = 13)
            }
        }
    }
    return if (included.isEmpty()) stringResource(R.string.eta_recipe_empty)
    else entries.filterIndexed { index, _ -> index in included }.joinToString("\n")
}

internal class EtaRecipePreview(val before: String, val after: String, val pkg: String?, val revision: Long?) {
    fun current(model: EtaChatModel): Boolean {
        if (before != model.draft || revision != null && revision != DiagnosticShares.revision.value) return false
        if (pkg == null) return true
        val runtime = model.runtime
        return EtaPrivacy.allowed(runtime.context, "android_list_apps", model) &&
            (pkg == runtime.context.packageName || runtime.androidApps.apps.any { it.component.packageName == pkg })
    }
}

@Composable
internal fun EtaRecipeForm(
    model: EtaChatModel, entry: EtaSavedCommand, busy: Boolean,
    onEdit: () -> Unit, onDraft: (EtaRecipePreview) -> Unit,
) {
    val fields = remember(entry) { etaRecipeFields(entry.body) }
    val context = LocalContext.current
    val values = mutableMapOf<String, String>()
    var pkg by remember { mutableStateOf<String?>(null) }
    var minutes by remember { mutableIntStateOf(recipeMinutes.first()) }
    var inputs by remember { mutableStateOf(emptyMap<String, String>()) }
    val revision by DiagnosticShares.revision.collectAsState()
    EtaText(entry.title, strong = true)
    if ("app" in fields) {
        if (EtaPrivacy.allowed(context, "android_list_apps", model)) {
            EtaRecipeApp(model.runtime, pkg, !busy) { pkg = it }
            pkg?.let { values["app"] = it }
        } else EtaText(stringResource(R.string.eta_access_denied), color = etaUi.danger)
    }
    if ("minutes" in fields || "events" in fields) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (period in recipeMinutes) {
                EtaPill("$period " + stringResource(R.string.home_news_minutes), enabled = !busy,
                    selected = period == minutes) { minutes = period }
            }
        }
        values["minutes"] = minutes.toString()
    }
    for (name in fields) if (name !in listOf("app", "minutes", "events")) {
        EtaField(inputs[name].orEmpty(), {
            if (it.length <= 512 && etaProjectMemoryTextValid(it) && it.none { c -> c.category == CharCategory.FORMAT }) {
                inputs = inputs + (name to it)
            }
        }, name, enabled = !busy)
    }
    values.putAll(inputs)
    if ("events" in fields) values["events"] = key(revision, minutes, pkg) { EtaRecipeEvents(minutes, !busy) }
    val body = entry.fillRecipe(values)
    val before = model.draft
    val draft = body?.let { etaAppendCommand(before, it) }
    val secret = model.credentials.any { it.hasSecretIn(draft.orEmpty()) }
    if (draft != null) {
        EtaText(stringResource(R.string.eta_activity_preview), strong = true)
        if (secret) EtaText(stringResource(R.string.eta_chat_key_in_message), color = etaUi.danger)
        else if (!draft.etaPromptFits()) EtaText(stringResource(R.string.eta_chat_input_limit, ETA_PROMPT_LIMIT), color = etaUi.danger)
        else EtaText(draft, size = 14, modifier = Modifier.testTag("eta_recipe_preview"))
    }
    EtaText(stringResource(R.string.eta_recipe_draft), size = 13, color = etaUi.secondary)
    EtaPill(stringResource(R.string.eta_handoff_open_draft),
        enabled = !busy && !secret && draft != null && draft.etaPromptFits() && model.canChooseOptions, primary = true,
        modifier = Modifier.fillMaxWidth().testTag("eta_recipe_open")) {
        if (draft != null) onDraft(EtaRecipePreview(before, draft, pkg, revision.takeIf { "events" in fields }))
    }
    EtaPill(stringResource(R.string.files_edit), enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = onEdit)
}
