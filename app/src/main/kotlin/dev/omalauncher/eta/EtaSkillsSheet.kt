package dev.omalauncher.eta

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
import dev.omalauncher.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EtaSkillsPreview(model: EtaChatModel) {
    val prompt = model.draft.trim()
    if (model.loading || !model.configured || model.readFailed || prompt.isBlank() ||
        model.consoleAgent != null && model.accessMode == EtaAccessMode.ReadOnly ||
        model.hasInterruptedRun && etaReferenceContinuation(prompt)) return
    val owner = etaPersonalOwner(model)
    val context = LocalContext.current.applicationContext
    val credentials = model.credentials
    key(model, owner, prompt, credentials) {
        var selected by remember { mutableStateOf<EtaSkill?>(null) }
        var expanded by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            selected = try {
                withContext(Dispatchers.IO) {
                    val skills = etaSkillLibrary(EtaChatStore(context, null), owner).list()
                    etaSelectedSkill(skills, prompt, credentials)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
        selected?.let { skill ->
            EtaActionRow(stringResource(R.string.eta_skills_title), EtaIcon.Star, detail = skill.tag,
                modifier = Modifier.testTag("eta_skills_preview")) { expanded = !expanded }
            if (expanded) EtaText(skill.steps, Modifier.padding(8.dp), size = 14)
        }
    }
}

@Composable
internal fun EtaSkillsSheet(
    model: EtaChatModel,
    onClose: () -> Unit,
    onBack: () -> Unit = onClose,
    result: String? = null,
) {
    val session = remember { model }
    val owner = remember { etaPersonalOwner(model) }
    val source = remember { result }
    if (session !== model || owner != etaPersonalOwner(model)) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    if (model.loading || model.readFailed || !model.configured) {
        EtaMobileSheet(stringResource(R.string.eta_skills_title), onClose, onBack, secure = true) {
            EtaText(stringResource(if (model.loading) R.string.settings_checking else R.string.eta_personal_unavailable),
                Modifier.padding(16.dp))
        }
        return
    }
    val context = LocalContext.current.applicationContext
    val library = remember(owner) { etaSkillLibrary(EtaChatStore(context, null), owner) }
    val jobs = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<EtaSkill>?>(null) }
    var edit by remember { mutableStateOf(source?.let { etaSkillDraft(it, model.credentials) }) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<Int?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        busy = true
        error = null
        rows = try {
            withContext(Dispatchers.IO) { library.list() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = R.string.eta_chat_storage_error
            null
        } finally {
            busy = false
        }
    }

    val entry = edit
    val stored = rows?.firstOrNull { it.id == entry?.id }
    fun back() {
        if (entry == null || source != null) onBack()
        else if (!busy) {
            edit = null
            error = null
        }
    }

    fun applyDraft(skill: EtaSkill, skills: List<EtaSkill>) {
        if (!model.canChooseOptions || skill.hasSecret(model.credentials) || !skill.enabled ||
            model.consoleAgent != null && model.accessMode == EtaAccessMode.ReadOnly) throw EtaPersonalConflict()
        val draft = skill.addToDraft(model.draft, skills)
        if (!draft.etaPromptFits()) error = R.string.eta_chat_input_limit
        else if (model.credentials.any { it.hasSecretIn(draft) }) error = R.string.eta_chat_key_in_message
        else {
            model.updateDraft(draft)
            if (model.draft == draft) onClose()
        }
    }

    fun update(next: EtaSkill?, use: Boolean = false) {
        if (busy || owner != etaPersonalOwner(model)) return
        busy = true
        error = null
        jobs.launch {
            try {
                if (use) {
                    val current = withContext(Dispatchers.IO) { library.list() }
                    if (owner != etaPersonalOwner(model) || stored == null || stored !in current) throw EtaPersonalConflict()
                    applyDraft(stored, current)
                } else if (next?.hasSecret(model.credentials) == true) {
                    error = R.string.eta_chat_key_in_message
                } else {
                    rows = withContext(Dispatchers.IO) { library.replace(stored, next) }
                    edit = next
                    if (next == null && source != null) onClose()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = if (failure is EtaPersonalConflict) R.string.eta_personal_conflict else R.string.eta_chat_storage_error
            } finally {
                busy = false
            }
        }
    }

    val heading = when {
        entry == null || stored != null -> R.string.eta_skills_title
        source != null -> R.string.eta_skills_save_result
        else -> R.string.eta_skills_new
    }
    EtaMobileSheet(stringResource(heading), onClose, ::back, secure = true) {
        key(entry?.id, reload) {
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).testTag("eta_skills")
                    .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val skills = rows
                if (skills == null && busy) EtaText(stringResource(R.string.settings_checking))
                if (skills != null && entry == null) {
                    EtaText(stringResource(R.string.eta_skills_hint), size = 14, color = etaUi.secondary)
                    val count = "${skills.size} / $ETA_SKILL_LIMIT"
                    EtaPill(stringResource(R.string.eta_skills_new) + " · " + count, icon = EtaIcon.Plus, primary = true,
                        enabled = !busy && skills.size < ETA_SKILL_LIMIT, modifier = Modifier.fillMaxWidth().testTag("eta_skill_new")) {
                        edit = EtaSkill()
                    }
                    skills.forEach { skill ->
                        val detail = if (skill.enabled) skill.trigger.ifBlank { skill.tag }
                            else stringResource(R.string.eta_reasoning_none)
                        EtaActionRow(skill.name, if (skill.enabled) EtaIcon.Star else EtaIcon.Pause, detail = detail,
                            enabled = !busy) { edit = skill }
                    }
                } else if (skills != null && entry != null) {
                    EtaSkillEditor(model, entry, stored, skills, busy, source != null && stored == null,
                        change = { edit = it; error = null }, save = { update(it) }, use = { update(stored, use = true) })
                }
                error?.let { message ->
                    EtaText(if (message == R.string.eta_chat_input_limit) stringResource(message, ETA_PROMPT_LIMIT)
                        else stringResource(message), color = etaUi.danger, size = 13)
                    if (skills == null || message == R.string.eta_personal_conflict) {
                        EtaPill(stringResource(R.string.home_refresh), enabled = !busy) {
                            if (skills != null) edit = null
                            reload++
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EtaSkillEditor(
    model: EtaChatModel, entry: EtaSkill, stored: EtaSkill?, skills: List<EtaSkill>, busy: Boolean, review: Boolean,
    change: (EtaSkill) -> Unit, save: (EtaSkill?) -> Unit, use: () -> Unit,
) {
    var reviewed by remember(entry.steps) { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val candidate = entry.copy(name = entry.name.trim(), trigger = entry.trigger.trim(), steps = entry.steps.trim())
    val saved = stored == entry
    val full = stored == null && skills.size >= ETA_SKILL_LIMIT
    val secret = candidate.hasSecret(model.credentials)
    val duplicate = skills.any(candidate::conflicts)
    val enabled = !busy && !deleting
    val canUse = model.canChooseOptions && (model.consoleAgent == null || model.accessMode != EtaAccessMode.ReadOnly)
    if (!saved) EtaText(stringResource(R.string.eta_skills_hint), size = 13, color = etaUi.secondary)
    EtaText(stringResource(R.string.eta_skills_review), size = 13, color = etaUi.secondary)
    EtaField(entry.name, { change(entry.copy(name = it)) }, stringResource(R.string.eta_personal_name),
        modifier = Modifier.testTag("eta_skill_name"), enabled = enabled)
    if (entry.name.length > ETA_SKILL_NAME_LIMIT) {
        EtaText("${entry.name.length} / $ETA_SKILL_NAME_LIMIT", size = 12, color = etaUi.danger)
    }
    EtaField(entry.trigger, { change(entry.copy(trigger = it)) }, stringResource(R.string.eta_skills_trigger),
        modifier = Modifier.testTag("eta_skill_trigger"), enabled = enabled)
    if (entry.trigger.length > ETA_SKILL_TRIGGER_LIMIT) {
        EtaText("${entry.trigger.length} / $ETA_SKILL_TRIGGER_LIMIT", size = 12, color = etaUi.danger)
    }
    EtaField(entry.steps, { change(entry.copy(steps = it)) }, stringResource(R.string.eta_skills_steps),
        modifier = Modifier.heightIn(min = 88.dp).testTag("eta_skill_steps"), multiline = true, enabled = enabled)
    EtaText("${entry.steps.length} / $ETA_SKILL_STEPS_LIMIT", size = 12,
        color = if (entry.steps.length > ETA_SKILL_STEPS_LIMIT) etaUi.danger else etaUi.secondary)
    if (review) {
        EtaSettingsToggle(stringResource(R.string.eta_skills_checked), "eta_skill_review", reviewed, enabled, { reviewed = it })
    }
    EtaSettingsToggle(stringResource(R.string.eta_skills_enabled), "eta_skill_enabled", entry.enabled, enabled,
        change = { change(entry.copy(enabled = it)) }, detail = candidate.tag.takeIf { candidate.name.isNotBlank() })
    when {
        secret -> EtaText(stringResource(R.string.eta_chat_key_in_message), color = etaUi.danger, size = 13)
        duplicate -> EtaText(stringResource(R.string.eta_skills_duplicate), color = etaUi.danger, size = 13)
        full -> EtaText(stringResource(R.string.eta_skills_title) + " · $ETA_SKILL_LIMIT / $ETA_SKILL_LIMIT",
            color = etaUi.danger, size = 13)
        !candidate.valid && candidate.name.isNotBlank() && candidate.steps.isNotBlank() ->
            EtaText(stringResource(R.string.eta_skills_invalid), color = etaUi.danger, size = 13)
    }
    if (!saved) {
        EtaPill(stringResource(R.string.eta_chat_save), enabled = enabled && candidate.valid && !duplicate &&
            !secret && !full && (!review || reviewed), primary = true,
            modifier = Modifier.fillMaxWidth().testTag("eta_skill_save")) { save(candidate) }
    } else if (entry.enabled) {
        EtaText(stringResource(R.string.eta_skills_hint), size = 13, color = etaUi.secondary)
        EtaPill(stringResource(R.string.eta_privacy_attach), enabled = enabled && !secret && canUse,
            primary = true, modifier = Modifier.fillMaxWidth().testTag("eta_skill_use"), onClick = use)
    }
    if (stored != null) {
        if (deleting) EtaText(stringResource(R.string.files_delete_one, stored.name), color = etaUi.danger)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (deleting) EtaPill(stringResource(R.string.eta_ws_cancel), enabled = !busy, modifier = Modifier.weight(1f)) {
                deleting = false
            }
            EtaPill(stringResource(R.string.files_delete), enabled = !busy, icon = EtaIcon.Trash,
                modifier = Modifier.weight(1f).testTag("eta_skill_delete")) {
                if (deleting) save(null) else deleting = true
            }
        }
    }
}
