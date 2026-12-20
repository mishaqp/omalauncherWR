package dev.omalauncher.eta

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dev.omalauncher.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val START_SUGGESTIONS = "quickActions"

internal enum class EtaStartAction { Development, Widget, Review, Project, Terminal, Browser, Workspace }

internal fun etaStartActions(widget: Boolean, project: Boolean, linux: Boolean, workspace: Boolean) = buildList {
    if (widget) add(EtaStartAction.Review) else {
        add(EtaStartAction.Development)
        add(EtaStartAction.Widget)
        if (project) add(EtaStartAction.Project)
        if (linux) add(EtaStartAction.Terminal)
        if (!linux && !project) add(EtaStartAction.Browser)
    }
    if (workspace) add(EtaStartAction.Workspace)
}

@Composable
internal fun EtaEmblem(modifier: Modifier) {
    val ink = etaUi.text
    Canvas(modifier) {
        val u = size.minDimension / 44f
        val path = Path().apply {
            moveTo(5*u, 13*u)
            cubicTo(5*u, 7*u, 14*u, 7*u, 14*u, 14*u)
            lineTo(14*u, 31*u)
            lineTo(14*u, 19*u)
            cubicTo(14*u, 5*u, 34*u, 4*u, 34*u, 17*u)
            lineTo(34*u, 38*u)
        }
        drawPath(path, ink, style = Stroke(3.2f*u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

internal fun etaSuggestionColumns(widthDp: Float, fontScale: Float) = if (widthDp >= 304f * fontScale.coerceAtLeast(1f)) 2 else 1

internal fun Context.setEtaSuggestions(show: Boolean) {
    applicationContext.etaAppearancePreferences().edit { putBoolean(START_SUGGESTIONS, show) }
}

@Composable
internal fun rememberEtaSuggestions(): Boolean {
    val prefs = LocalContext.current.applicationContext.etaAppearancePreferences()
    var expanded by remember(prefs) { mutableStateOf(prefs.getBoolean(START_SUGGESTIONS, true)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { store, key ->
            if (key == START_SUGGESTIONS) expanded = store.getBoolean(key, true)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return expanded
}

@Composable
private fun Suggestion(icon: EtaIcon, label: Int, onClick: () -> Unit) {
    val colors = etaUi
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(colors.surface.copy(alpha = .82f))
        .border(.5.dp, colors.outline.copy(alpha = .37f), shape).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 54.dp).padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(26.dp).background(colors.raised, CircleShape), contentAlignment = Alignment.Center) {
            EtaMark(icon, colors.secondary, Modifier.size(14.dp))
        }
        EtaText(stringResource(label), Modifier.weight(1f), size = 13)
    }
}

private const val START_LAYOUT = "actionOrder"

internal data class EtaStartLayout(
    val order: List<EtaStartAction> = EtaStartAction.entries,
    val hidden: Set<EtaStartAction> = emptySet(),
) {
    fun show(available: List<EtaStartAction>) = order.filter { it in available && it !in hidden }

    fun toggle(action: EtaStartAction) = copy(hidden = if (action in hidden) hidden - action else hidden + action)

    fun move(action: EtaStartAction, by: Int): EtaStartLayout {
        val index = order.indexOf(action)
        if (index < 0 || index + by !in order.indices) return this
        return copy(order = order.toMutableList().apply { add(index + by, removeAt(index)) })
    }

    fun write() = order.joinToString(",") { if (it in hidden) "-" + it.name else it.name }

    companion object {
        fun read(value: String?): EtaStartLayout {
            val order = mutableListOf<EtaStartAction>()
            val hidden = mutableSetOf<EtaStartAction>()
            for (field in value.orEmpty().take(512).split(',')) {
                val action = EtaStartAction.entries.firstOrNull { it.name == field.removePrefix("-") } ?: continue
                if (action in order) continue
                order += action
                if (field.startsWith('-')) hidden += action
            }
            return EtaStartLayout(order + EtaStartAction.entries.filterNot { it in order }, hidden)
        }
    }
}

internal fun etaStartRecent(records: List<EtaTaskRecord>, owner: String, current: String, chats: Set<String>) =
    records.firstOrNull { it.owner == owner && it.target == null && it.sessionId != current && it.sessionId in chats }

private val EtaStartAction.label: Int get() = when (this) {
    EtaStartAction.Development -> R.string.eta_start_desktop
    EtaStartAction.Widget -> R.string.eta_start_widget
    EtaStartAction.Project -> R.string.eta_start_project
    EtaStartAction.Review -> R.string.eta_chat_prompt_widget_review
    EtaStartAction.Terminal -> R.string.eta_start_terminal
    EtaStartAction.Workspace -> R.string.eta_ws_title
    EtaStartAction.Browser -> R.string.eta_control_browser
}

private val EtaStartAction.icon: EtaIcon get() = when (this) {
    EtaStartAction.Development -> EtaIcon.Workspace
    EtaStartAction.Widget -> EtaIcon.Plus
    EtaStartAction.Project, EtaStartAction.Review -> EtaIcon.Search
    EtaStartAction.Terminal -> EtaIcon.Terminal
    EtaStartAction.Workspace -> EtaIcon.Settings
    EtaStartAction.Browser -> EtaIcon.Globe
}

@Composable
private fun EtaStartOrder(initial: EtaStartLayout, close: () -> Unit, save: (EtaStartLayout) -> Unit) {
    var layout by remember(initial) { mutableStateOf(initial) }
    EtaMobileSheet(stringResource(R.string.eta_start_quick), close) {
        Column(Modifier.fillMaxWidth().weight(1f, false).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
            for ((index, action) in layout.order.withIndex()) key(action) {
                val on = action !in layout.hidden
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).clip(EtaShapes.row)
                        .toggleable(on, role = Role.Checkbox) { layout = layout.toggle(action) }
                        .padding(horizontal = 6.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(20.dp).border(1.dp, if (on) etaUi.accent else etaUi.outline, CircleShape),
                            contentAlignment = Alignment.Center) {
                            if (on) EtaMark(EtaIcon.Check, etaUi.accent, Modifier.size(14.dp))
                        }
                        EtaText(stringResource(action.label), Modifier.weight(1f), size = 14,
                            color = if (on) etaUi.text else etaUi.secondary)
                    }
                    EtaIconButton(EtaIcon.Expand, stringResource(R.string.eta_control_up), enabled = index > 0) {
                        layout = layout.move(action, -1)
                    }
                    EtaIconButton(EtaIcon.Chevron, stringResource(R.string.eta_control_down), enabled = index < layout.order.lastIndex) {
                        layout = layout.move(action, 1)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            EtaPill(stringResource(R.string.style_reset), modifier = Modifier.weight(1f)) { layout = EtaStartLayout() }
            EtaPill(stringResource(R.string.eta_chat_save), primary = true, modifier = Modifier.weight(1f)) { save(layout) }
        }
    }
}

@Composable
private fun EtaStartLinks(model: EtaChatModel, expand: (() -> Unit)?, select: ((String) -> Unit)?) {
    val context = LocalContext.current
    val owner = etaPersonalOwner(model)
    val revision = EtaPersonalSelection.version
    var favorites by remember(owner, revision) { mutableStateOf(emptyList<Pair<String, String>>()) }
    LaunchedEffect(owner, revision) {
        favorites = withContext(Dispatchers.IO) {
            etaReadChatPart {
                etaPersonalLibrary(EtaChatStore(context.applicationContext, null), owner).commands.list()
                    .asSequence().filter { it.favorite && it.valid }.take(4).map { it.id to it.title }.toList()
            }.getOrDefault(emptyList())
        }
    }
    val records = EtaTasks.records
    val chats = model.conversations
    val recent = remember(model, model.sessionId, owner, records, chats) {
        etaStartRecent(records, EtaTasks.owner(model), model.sessionId, chats.mapTo(mutableSetOf()) { it.id })
    }
    if (recent != null) {
        val title = chats.firstOrNull { it.id == recent.sessionId }?.title ?: return
        Row(Modifier.fillMaxWidth().clip(EtaShapes.row).background(etaUi.surface).testTag("eta_start_recent").clickable(role = Role.Button) {
            if (EtaTasks.owner(model) == recent.owner && model.conversations.any { it.id == recent.sessionId }) {
                if (select != null) select(recent.sessionId) else EtaTasks.show(context, recent)
            }
        }.heightIn(min = 52.dp).padding(horizontal = 13.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            EtaMark(EtaIcon.Clock, etaUi.secondary, Modifier.size(17.dp))
            Column(Modifier.weight(1f)) {
                EtaText(stringResource(R.string.eta_control_resume), size = 11, color = etaUi.secondary)
                EtaText(etaConversationTitle(title, model::captureDisplayName), size = 14, maxLines = 1)
            }
            EtaMark(EtaIcon.Chevron, etaUi.secondary, Modifier.size(16.dp))
        }
    }
    if (favorites.isNotEmpty()) BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = if (favorites.size == 1 || maxWidth < 270.dp) maxWidth else (maxWidth - 6.dp) / 2
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((id, title) in favorites) {
                Row(Modifier.width(width).clip(CircleShape).background(etaUi.surface)
                    .clickable(role = Role.Button) {
                        if (owner == etaPersonalOwner(model) && revision == EtaPersonalSelection.version) {
                            EtaPersonalSelection.showScenario(model, id)
                            expand?.invoke()
                        }
                    }.heightIn(min = 46.dp).padding(horizontal = 13.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    EtaMark(EtaIcon.Star, etaUi.secondary, Modifier.size(14.dp))
                    EtaText(title, size = 13, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun EtaQuickActions(model: EtaChatModel, target: String?, onWorkspace: (() -> Unit)?, expand: (() -> Unit)?,
    select: ((String) -> Unit)?, roomy: Boolean) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val expanded = rememberEtaSuggestions()
    val state = stringResource(if (expanded) R.string.eta_start_hide else R.string.eta_start_show)
    val prefs = remember(context) { context.applicationContext.etaAppearancePreferences() }
    var layout by remember(prefs) { mutableStateOf(EtaStartLayout.read(prefs.getString(START_LAYOUT, null))) }
    var editing by remember { mutableStateOf(false) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { store, name ->
            if (name == START_LAYOUT) layout = EtaStartLayout.read(store.getString(START_LAYOUT, null))
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val actions = layout.show(etaStartActions(target != null, model.workspace != null, model.runtime.linuxRunning, onWorkspace != null))
    Column(Modifier.widthIn(max = 470.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (roomy) EtaEmblem(Modifier.padding(bottom = 10.dp).size(36.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(48.dp))
            Row(Modifier.weight(1f).heightIn(min = 46.dp).clip(EtaShapes.row).testTag("eta_start_toggle")
                .clickable(role = Role.Button, onClickLabel = state) { context.setEtaSuggestions(!expanded) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                EtaText(stringResource(R.string.eta_control_help), Modifier.weight(1f, fill = false), size = if (roomy) 20 else 16, strong = true)
                EtaMark(if (expanded) EtaIcon.Expand else EtaIcon.Chevron, etaUi.secondary, Modifier.padding(start = 6.dp).size(14.dp))
            }
            EtaIconButton(EtaIcon.Preferences, stringResource(R.string.eta_start_quick)) { editing = true }
        }
        AnimatedVisibility(expanded, enter = expandVertically(tween(190)) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(150)) + fadeOut(tween(100))) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                val columns = etaSuggestionColumns(maxWidth.value, LocalDensity.current.fontScale)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    for (group in actions.chunked(columns)) {
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            for (action in group) Box(Modifier.weight(1f).fillMaxHeight().testTag("eta_quick_$action"),
                                propagateMinConstraints = true) {
                                Suggestion(action.icon, action.label) {
                                    when (action) {
                                        EtaStartAction.Development -> model.tools.desk.local("development")
                                        EtaStartAction.Widget -> model.updateDraft(resources.getString(R.string.eta_chat_prompt_owl))
                                        EtaStartAction.Project -> model.updateDraft(resources.getString(R.string.eta_start_project_prompt))
                                        EtaStartAction.Review -> model.updateDraft(resources.getString(R.string.eta_chat_prompt_widget_review))
                                        EtaStartAction.Terminal -> model.runtime.terminal(null, "Terminal")
                                        EtaStartAction.Workspace -> onWorkspace?.invoke()
                                        EtaStartAction.Browser -> context.etaOpenBrowser()
                                    }
                                }
                            }
                        }
                    }
                    if (target == null && model.historyTarget == null) EtaStartLinks(model, expand, select)
                }
            }
        }
    }
    if (editing) EtaStartOrder(layout, { editing = false }) {
        prefs.edit { putString(START_LAYOUT, it.write()) }
        layout = it
        editing = false
    }
}

@Composable
internal fun EtaEmptyChat(
    model: EtaChatModel,
    target: String?,
    modifier: Modifier = Modifier,
    onPick: (() -> Unit)? = null,
    onWorkspace: (() -> Unit)? = null,
    header: Boolean = false,
    expand: (() -> Unit)? = null,
    select: ((String) -> Unit)? = null,
) {
    if (onPick != null) {
        EtaPromptChoices(model, target, modifier, onPick)
        return
    }
    val idle by remember(model) { derivedStateOf {
        model.draft.isEmpty() && model.attachments.isEmpty() && model.referenceImages.isEmpty() &&
            !model.importingAttachment && !model.saving && !model.loading && !model.running &&
            !model.tools.desk.busy && !model.hasInterruptedRun && model.quote == null
    } }
    BoxWithConstraints(modifier.fillMaxWidth().testTag("eta_start"), contentAlignment = Alignment.Center) {
        val inset = if (header && maxHeight >= etaChatHeaderHeight) etaChatHeaderHeight else 0.dp
        val available = maxHeight - inset
        val scale = LocalDensity.current.fontScale
        val width = maxWidth
        val roomy = available >= 252.dp && width >= 224.dp
        val showActions = idle && available >= 90.dp && width >= 164.dp && width.value / scale >= 124f
        if (available > 32.dp) {
            val scroll = if (constraints.hasBoundedHeight) Modifier.fillMaxSize().verticalScroll(rememberScrollState(), reverseScrolling = header) else Modifier
            Column(Modifier.padding(top = inset).then(scroll)
                .padding(horizontal = if (maxWidth >= 386.dp) 16.dp else 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = if (header && showActions) Arrangement.Bottom else Arrangement.Center) {
                if (idle && !showActions) EtaEmblem(Modifier.size(if (roomy) 46.dp else 26.dp))
                if (showActions) {
                    EtaQuickActions(model, target, onWorkspace, expand, select, roomy && available >= 320.dp)
                }
            }
        }
    }
}
