package dev.omalauncher.eta

import androidx.compose.foundation.Image
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.ui.home.EtaSurfaceSettings
import dev.omalauncher.widgets.lang.OwlKind
import org.json.JSONObject

@Composable
private fun WorkspaceList(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
private fun Entry(tag: String, title: Int, icon: EtaIcon, detail: Int? = null, enabled: Boolean = true, click: () -> Unit) {
    EtaActionRow(stringResource(title), icon, detail?.let { stringResource(it) }, enabled = enabled,
        modifier = Modifier.testTag("eta_workspace_$tag"), onClick = click)
}

@Composable
internal fun EtaWorkspaceSheet(model: EtaChatModel, close: () -> Unit) {
    val desk = model.tools.desk
    val runtime = model.runtime
    var command by rememberSaveable { mutableStateOf("") }
    var section by rememberSaveable { mutableIntStateOf(0) }
    val back = { section = 0 }
    val run: (String) -> Unit = {
        close()
        desk.local(it)
    }
    when (section) {
        1 -> EtaTaskManager(runtime, close)
        2 -> EtaPersonalSheet(runtime, model, back, run, command.takeIf(String::isNotBlank))
        3 -> EtaMobileSheet(stringResource(R.string.eta_ws_privacy), back, secure = true) {
            WorkspaceList { EtaPrivacySettings(runtime, model) }
        }
        else -> EtaMobileSheet(stringResource(R.string.eta_ws_title), close, secure = command.isNotEmpty()) {
            Column(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 15.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                EtaWorkspaceResult(model)
                Column(Modifier.fillMaxWidth()) {
                    Entry("tasks", R.string.eta_ws_tasks, EtaIcon.Clock) { section = 1 }
                    Entry("personal", R.string.eta_ws_personal, EtaIcon.Star) { section = 2 }
                }
                EtaText(stringResource(R.string.eta_ws_local), Modifier.padding(start = 9.dp, top = 5.dp),
                    size = 13, color = etaUi.secondary, strong = true)
                EtaField(command, { command = it.take(96000) }, stringResource(R.string.eta_ws_hint),
                    Modifier.fillMaxWidth().testTag("eta_workspace_input"), multiline = true, icon = EtaIcon.Terminal)
                AnimatedVisibility(command.isNotBlank()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EtaPill(stringResource(R.string.eta_ws_run), primary = true, enabled = !desk.busy && command.isNotBlank(),
                            modifier = Modifier.testTag("eta_workspace_run")) { run(command) }
                        EtaPill(stringResource(R.string.eta_ws_save)) { section = 2 }
                    }
                }
                Entry("development", R.string.eta_ws_development, EtaIcon.Workspace, R.string.eta_ws_dev_detail, !desk.busy) { run("development") }
                val pages = runtime.widgets.pages.filter { it > 0 }
                var selected by rememberSaveable { mutableIntStateOf(runtime.widgets.activePage) }
                val page = selected.takeIf { it in pages } ?: pages.firstOrNull()
                if (pages.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (id in pages) EtaPill(stringResource(R.string.eta_ws_page, id), selected = page == id) { selected = id }
                }
                Entry("battery", R.string.eta_ws_battery, EtaIcon.Frame, enabled = !desk.busy && page != null) {
                    run(JSONObject().put("op", "battery").put("page", page).toString())
                }
                Entry("app", R.string.eta_ws_app, EtaIcon.Plus, enabled = !desk.busy) { run("owl app") }
                Spacer(Modifier.fillMaxWidth().height(.7.dp).background(etaUi.outline))
                Entry("privacy", R.string.eta_ws_privacy, EtaIcon.Settings) { section = 3 }
                EtaSurfaceSettings(runtime)
            }
        }
    }
}

@Composable
internal fun EtaWorkspaceResult(model: EtaChatModel) {
    val desk = model.tools.desk
    val status = desk.status ?: return
    val change = desk.result?.takeIf { status == R.string.eta_ws_applied }
    Row(Modifier.fillMaxWidth().background(etaUi.surface).padding(horizontal = 10.dp, vertical = 4.dp)
        .horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val label = if (change?.plan?.reversible == false) R.string.eta_ws_sent else status
        EtaText(stringResource(label), Modifier.widthIn(max = 166.dp), size = 13)
        if (change?.plan?.reversible == true) {
            EtaPill(stringResource(R.string.eta_ws_undo), !desk.busy, modifier = Modifier.testTag("eta_workspace_undo"), onClick = desk::undo)
        }
        val file = change?.file
        if (file?.kind == OwlKind.App) EtaPill(stringResource(R.string.eta_ws_open), modifier = Modifier.testTag("eta_workspace_open")) { model.runtime.openOwlApp(file.name) }
        if (!desk.busy) EtaPill(stringResource(R.string.eta_ws_dismiss), onClick = desk::dismiss)
    }
}

@Composable
internal fun EtaWorkspaceApproval(model: EtaChatModel) {
    EtaPrivacyApproval(model)
    val review = model.tools.desk.review ?: return
    if (review.owner != model.privacyKey()) {
        LaunchedEffect(review) { review.approval.complete(false) }
        return
    }
    val cancel: () -> Unit = { review.approval.complete(false) }
    key(review) {
        val scope = rememberCoroutineScope()
        var editing by remember { mutableStateOf(false) }
        var checking by remember { mutableStateOf(false) }
        var invalid by remember { mutableStateOf(false) }
        var input by remember { mutableStateOf("") }
        val close: () -> Unit = { if (editing) editing = false else cancel() }
        EtaMobileSheet(stringResource(R.string.eta_ws_review), close, secure = editing || !review.safeTemplate) {
            Column(Modifier.fillMaxWidth().weight(1f, false).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (editing) {
                    val title = when {
                        review.development -> R.string.eta_desk_url
                        review.operation == "owl" -> R.string.eta_ws_source
                        else -> R.string.eta_ws_hint
                    }
                    EtaText(stringResource(title), size = 14, strong = true)
                    EtaField(input, { input = it.take(96000); invalid = false }, stringResource(title),
                        Modifier.testTag("eta_plan_edit"), enabled = !checking, multiline = !review.development)
                    if (invalid) EtaText(stringResource(R.string.eta_ws_invalid), color = etaUi.danger, size = 13)
                } else {
                    val plan = review.plan
                    val file = review.file
                    val bitmap by produceState<ImageBitmap?>(null, file) {
                        if (file != null) value = decodeEtaImage(file.preview.image, 880)
                    }
                    if (plan != null) {
                        if (!plan.reversible) EtaText(stringResource(R.string.eta_ws_external), size = 13, color = etaUi.danger)
                        if (plan.before.getJSONArray("pages").length() > 0) DeskPreview(R.string.eta_ws_before, plan.before)
                        DeskPreview(R.string.eta_ws_after, plan.after, if (review.development) bitmap else null)
                    }
                    if (file != null) {
                        if (!review.development) bitmap?.let {
                            Image(it, file.name, Modifier.fillMaxWidth().heightIn(max = 226.dp).clip(RoundedCornerShape(12.dp)))
                        }
                        EtaText(stringResource(R.string.eta_ws_isolated), size = 13, color = etaUi.secondary)
                        var show by remember { mutableStateOf(false) }
                        EtaPill(stringResource(R.string.eta_ws_source), selected = show,
                            icon = if (show) EtaIcon.Expand else EtaIcon.Chevron) { show = !show }
                        if (show) {
                            SelectionContainer {
                                BasicText(file.source, Modifier.fillMaxWidth().clip(EtaShapes.row).background(etaUi.background)
                                    .horizontalScroll(rememberScrollState()).padding(12.dp),
                                    style = TextStyle(color = etaUi.text, fontSize = 12.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace))
                            }
                        }
                    }
                    val details = if (review.development) review.actions.getJSONObject(1).getString("url")
                        else etaDeskSummary(review.request)
                    if (details.isNotBlank() && (file == null || details != stringResource(R.string.eta_ws_source))) {
                        EtaText(if (review.development) etaDeskReviewField(details) else details, size = 13, color = etaUi.secondary)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (editing) {
                    EtaPill(stringResource(R.string.eta_ws_cancel), enabled = !checking, modifier = Modifier.weight(1f)) { editing = false }
                    EtaPill(stringResource(if (checking) R.string.eta_ws_checking else R.string.eta_activity_preview),
                        enabled = !checking && input.isNotBlank(), primary = true, modifier = Modifier.weight(1.25f).testTag("eta_plan_preview")) {
                        checking = true
                        scope.launch {
                            invalid = !model.tools.desk.revise(review, input)
                            checking = false
                        }
                    }
                } else {
                    EtaPill(stringResource(R.string.eta_ws_apply), primary = true, modifier = Modifier.weight(1f).testTag("eta_workspace_apply")) {
                        review.approval.complete(true)
                    }
                    EtaPill(stringResource(R.string.home_edit).replaceFirstChar { it.titlecase() },
                        modifier = Modifier.weight(1f).testTag("eta_workspace_edit")) {
                        input = review.initialText()
                        invalid = false
                        editing = true
                    }
                    Box(Modifier.testTag("eta_workspace_cancel").size(46.dp).clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = cancel), contentAlignment = Alignment.Center) {
                        val label = stringResource(R.string.eta_ws_cancel)
                        EtaMark(EtaIcon.Close, etaUi.secondary, Modifier.size(20.dp).semantics { contentDescription = label })
                    }
                }
            }
        }
    }
}

@Composable
private fun DeskPreview(title: Int, state: JSONObject, sample: ImageBitmap? = null) {
    val pages = state.getJSONArray("pages")
    for (i in 0 until pages.length()) {
        val page = pages.getJSONObject(i)
        val label = stringResource(R.string.eta_ws_page, page.getInt("page"))
        EtaText("${stringResource(title)} · $label · ${etaDeskLabel(page.getString("kind"))}", size = 14, strong = true)
        val windows = page.optJSONArray("windows")
        val grid = page.optJSONArray("grid")
        if (windows != null || grid != null) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(if (sample == null) 158.dp else 228.dp)
                .clip(EtaShapes.row).background(etaUi.background).border(.7.dp, etaUi.outline, EtaShapes.row).padding(4.dp)) {
                val groups = if (windows != null) listOf(windows)
                    else listOfNotNull(page.optJSONArray("icons"), page.optJSONArray("folders"), page.optJSONArray("widgets"))
                for (group in groups) for (j in 0 until group.length()) {
                    val item = group.getJSONObject(j)
                    if (!item.has("x") || item.optBoolean("hidden")) continue
                    fun unit(key: String) = item.optDouble(key, 1.0).toFloat() /
                        (grid?.optInt(if (key == "x" || key == "w") 0 else 1, 1) ?: 1).coerceAtLeast(1)
                    val w = maxWidth * unit("w")
                    val h = maxHeight * unit("h")
                    val shape = RoundedCornerShape(8.dp)
                    val kind = item.optString("kind")
                    val name = if (kind.isNotBlank()) etaDeskLabel(kind)
                        else etaDeskReviewField(item.optString("name", item.optString("value", "")))
                    val stroke = if (item.optBoolean("active")) etaUi.text else etaUi.outline
                    Box(Modifier.absoluteOffset(maxWidth * unit("x"), maxHeight * unit("y"))
                        .size(w, h).padding(2.dp).clip(shape).background(etaUi.background)
                        .border(.75.dp, stroke, shape).padding(7.dp), contentAlignment = Alignment.Center) {
                        if (windows == null || w < 90.dp || h < 54.dp) {
                            EtaText(name, size = 11, maxLines = 1)
                        } else {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    val icon = when (kind) {
                                        "terminal" -> EtaIcon.Terminal
                                        "web" -> EtaIcon.Search
                                        "agent" -> EtaIcon.Chat
                                        else -> EtaIcon.Frame
                                    }
                                    EtaMark(icon, etaUi.secondary, Modifier.size(14.dp))
                                    EtaText(name, size = 12, maxLines = 1, strong = true)
                                }
                                Spacer(Modifier.fillMaxWidth().height(.6.dp).background(etaUi.outline))
                                if (sample != null && kind == "owl") {
                                    Image(sample, name, Modifier.fillMaxWidth().weight(1f))
                                } else {
                                    val detail = when (kind) {
                                        "web" -> item.optString("host")
                                        "terminal" -> item.optString("project")
                                        else -> item.optString("android", item.optString("value"))
                                    }
                                    if (detail.isNotEmpty()) EtaText(etaDeskReviewField(detail), size = 11, color = etaUi.secondary, maxLines = 3)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (windows == null) {
            fun count(key: String) = page.optJSONArray(key)?.length() ?: 0
            EtaText(stringResource(R.string.eta_ws_summary, count("icons"), count("folders"), count("widgets")), size = 12, color = etaUi.secondary)
        }
    }
}
