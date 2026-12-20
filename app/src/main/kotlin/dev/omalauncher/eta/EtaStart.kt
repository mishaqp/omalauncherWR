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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dev.omalauncher.R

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
    val shape = RoundedCornerShape(13.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(colors.surface.copy(alpha = .55f))
        .border(.5.dp, colors.outline.copy(alpha = .37f), shape).clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 44.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(24.dp).background(colors.raised, CircleShape), contentAlignment = Alignment.Center) {
            EtaMark(icon, colors.secondary, Modifier.size(14.dp))
        }
        EtaText(stringResource(label), Modifier.weight(1f), size = 11)
    }
}

@Composable
private fun EtaQuickActions(model: EtaChatModel, target: String?, onWorkspace: (() -> Unit)?) {
    val context = LocalContext.current
    val expanded = rememberEtaSuggestions()
    val state = stringResource(if (expanded) R.string.eta_start_hide else R.string.eta_start_show)
    val actions = etaStartActions(target != null, model.workspace != null, model.runtime.linuxRunning, onWorkspace != null)
    Column(Modifier.widthIn(max = 490.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.heightIn(min = 42.dp).clip(EtaShapes.row).testTag("eta_start_toggle")
            .clickable(role = Role.Button, onClickLabel = state) { context.setEtaSuggestions(!expanded) }
            .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            EtaText(stringResource(R.string.eta_control_help), size = 19, strong = true)
        }
        AnimatedVisibility(expanded, enter = expandVertically(tween(190)) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(150)) + fadeOut(tween(100))) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                val columns = etaSuggestionColumns(maxWidth.value, LocalDensity.current.fontScale)
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (group in actions.chunked(columns)) {
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (action in group) Box(Modifier.weight(1f).fillMaxHeight().testTag("eta_quick_$action"),
                                propagateMinConstraints = true) {
                                when (action) {
                                    EtaStartAction.Development -> Suggestion(EtaIcon.Workspace, R.string.eta_start_desktop) {
                                        model.tools.desk.local("development")
                                    }
                                    EtaStartAction.Widget -> {
                                        val prompt = stringResource(R.string.eta_chat_prompt_owl)
                                        Suggestion(EtaIcon.Plus, R.string.eta_start_widget) { model.updateDraft(prompt) }
                                    }
                                    EtaStartAction.Project -> {
                                        val prompt = stringResource(R.string.eta_start_project_prompt)
                                        Suggestion(EtaIcon.Search, R.string.eta_start_project) { model.updateDraft(prompt) }
                                    }
                                    EtaStartAction.Review -> {
                                        val prompt = stringResource(R.string.eta_chat_prompt_widget_review)
                                        Suggestion(EtaIcon.Search, R.string.eta_chat_prompt_widget_review) { model.updateDraft(prompt) }
                                    }
                                    EtaStartAction.Terminal -> Suggestion(EtaIcon.Terminal, R.string.eta_start_terminal) {
                                        model.runtime.terminal(null, "Terminal")
                                    }
                                    EtaStartAction.Workspace -> Suggestion(EtaIcon.Settings, R.string.eta_ws_title, requireNotNull(onWorkspace))
                                    EtaStartAction.Browser -> Suggestion(EtaIcon.Globe, R.string.eta_control_browser) { context.etaOpenBrowser() }
                                }
                            }
                        }
                    }
                }
            }
        }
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
            val scroll = if (constraints.hasBoundedHeight) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier
            Column(Modifier.padding(top = inset).then(scroll)
                .padding(horizontal = if (maxWidth >= 386.dp) 16.dp else 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                if (!showActions) EtaEmblem(Modifier.size(if (roomy) 46.dp else 26.dp))
                if (showActions) {
                    EtaQuickActions(model, target, onWorkspace)
                }
            }
        }
    }
}
