package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.apps.AndroidAppCatalog
import dev.omalauncher.widgets.runtime.WidgetInstance
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.eta.*
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.HyprWindow
import dev.omalauncher.widgets.TileContent

@Composable
internal fun etaAppDraft(app: AndroidApp) =
    stringResource(R.string.eta_surface_app, app.component.flattenToShortString())

@Composable
internal fun EtaAppMenu(apps: AndroidAppCatalog, state: LauncherState, inst: WidgetInstance, dismiss: () -> Unit) {
    val index = remember(inst) {
        val globals = inst.program.globals
        if (globals.none { it is Global.State && it.name == "menuShortcuts" && !it.secret }) -1
        else globals.indexOfFirst { it is Global.State && it.name == "menu" && !it.secret }
    }
    if (index < 0 || state.etaPanelOpen) return
    val target = (inst.read(index) as? Str)?.v?.takeIf { it.startsWith("a:") } ?: return
    val app = apps.byKey[target.substring(2)]?.takeUnless { apps.paused(it.profile) } ?: return
    val draft = etaAppDraft(app)
    BasicText(stringResource(R.string.eta_surface_ask), Modifier.fillMaxWidth().testTag("eta_surface_ask")
        .clickable(role = Role.Button) {
            if ((inst.read(index) as? Str)?.v == target && !apps.paused(app.profile)) {
                dismiss()
                state.openEta(draft)
            }
        }.padding(12.dp), style = Mono.copy(fontSize = TextSize.Item, color = Palette.accent))
}

@Composable
internal fun EtaBarButton(state: LauncherState, search: Boolean) {
    val label = stringResource(R.string.eta_surface_ask)
    Box(Modifier.size(40.dp).testTag(if (search) "eta_surface_search" else "eta_surface_panel")
        .clip(CircleShape).semantics { contentDescription = label }
        .clickable(role = Role.Button) {
            state.openEta(if (search) state.query else "")
            if (search) state.query = ""
        }, contentAlignment = Alignment.Center) {
        EtaMark(EtaIcon.Chat, Palette.foreground, Modifier.size(20.dp))
    }
}

@Composable
internal fun EtaQuickLine(state: LauncherState, modifier: Modifier) {
    EtaLauncherColors {
        Row(modifier.fillMaxWidth().padding(bottom = 6.dp)
            .clip(CircleShape).background(etaUi.input).testTag("eta_surface_quick")
            .clickable(role = Role.Button) { state.openEta(); state.etaQuick = true }
            .height(44.dp).padding(horizontal = 15.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            EtaMark(EtaIcon.Chat, etaUi.text, Modifier.size(18.dp))
            EtaText(stringResource(R.string.eta_surface_command), Modifier.weight(1f), size = 14,
                color = etaUi.secondary, maxLines = 1)
            EtaMark(EtaIcon.Expand, etaUi.secondary, Modifier.size(17.dp))
        }
    }
}

@Composable
internal fun EtaLauncherColors(content: @Composable () -> Unit) {
    val appearance = rememberEtaAppearance()
    val panel = if (EtaEntry.Mono in LocalEtaEntries.current) appearance.copy(monochrome = true) else appearance
    EtaChatColors(panel, isSystemInDarkTheme(), content)
}

internal fun Modifier.etaHiddenInCaptures() = graphicsLayer {
    alpha = if (EtaPrivacyWindows.capturing) 0f else 1f
}

internal fun HyprLayout.hasEtaPanel(side: Boolean, guest: (HyprWindow) -> Boolean): Boolean {
    if (!enabled) return false
    if (side && zoom == null) return true
    return order.any { slot ->
        slot !in hidden && (zoom == null || zoom == slot) && spec(slot).content == TileContent.Agent && !guest(slot)
    }
}

@Composable
internal fun EtaDesktop(runtime: Runtime, state: LauncherState) {
    val entries = LocalEtaEntries.current
    val available by remember(runtime, state) { derivedStateOf {
        state.drawerClosed && !state.homeCovered && state.pulled == null && !state.homeMenuOpen &&
            state.editing == null && runtime.widgets.openScreen == null && !state.homeMoving() && !runtime.terminals.locked
    } }
    val desk = runtime.widgets.hyprLayout(state.currentPage)
    val embedded = desk != null && desk.hasEtaPanel(EtaEntry.Side in entries) { slot ->
        runtime.androidWindows.tile(desk.id, slot) != null ||
            runtime.wm.tile?.let { it.pageId == desk.id && it.kind == slot } == true
    }
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    if (available) {
        val label = stringResource(R.string.eta_surface_ask)
        Box(Modifier.fillMaxSize().etaHiddenInCaptures().windowInsetsPadding(WindowInsets.safeGestures.union(WindowInsets.safeDrawing))) {
            EtaTaskCapsule(Modifier.align(Alignment.TopCenter).padding(top = 5.dp))
            if (!embedded && EtaEntry.Floating in entries) EtaLauncherColors {
                Box(Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 118.dp)
                    .size(48.dp).clip(CircleShape).background(etaUi.text)
                    .testTag("eta_surface_float").semantics { contentDescription = label }
                    .clickable(role = Role.Button) { state.openEta() }, contentAlignment = Alignment.Center) {
                    EtaMark(EtaIcon.Chat, etaUi.background, Modifier.size(23.dp))
                }
            }
            if (!embedded && EtaEntry.Edge in entries) EtaLauncherColors {
                Box(Modifier.align(AbsoluteAlignment.CenterRight).testTag("eta_surface_edge")
                    .semantics { contentDescription = label }
                    .width(22.dp).height(78.dp).pointerInput(state) {
                        var dragged = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dragged = 0f },
                            onHorizontalDrag = { _, amount -> dragged += amount },
                            onDragEnd = {
                                if (dragged < -30.dp.toPx()) {
                                    state.openEta()
                                    state.etaQuick = true
                                }
                            },
                        )
                    }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(3.dp, 40.dp).background(etaUi.text.copy(alpha = .68f), CircleShape))
                }
            }
        }
    }
    BackHandler(enabled = state.etaPanelOpen) { state.closeEta() }
    AnimatedVisibility(state.etaPanelOpen, modifier = Modifier.etaHiddenInCaptures(), enter = fadeIn(tween(160)), exit = fadeOut(tween(150))) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .46f))
                .clickable(onClick = state::closeEta))
            BoxWithConstraints(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 8.dp, vertical = 6.dp).widthIn(max = 620.dp).fillMaxWidth()
                .animateEnterExit(
                    enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it },
                    exit = slideOutVertically(tween(175, easing = FastOutLinearInEasing)) { it },
                )) {
                val model = rememberEtaTask(runtime, state.etaPanelOpen)
                val context = LocalContext.current
                LaunchedEffect(model, model?.loading, state.etaSeed) {
                    val seed = state.etaSeed
                    if (model == null || model.loading || seed.isBlank() || !state.etaPanelOpen) return@LaunchedEffect
                    state.etaSeed = ""
                    if (!model.canChooseOptions || model.draft.isNotBlank() || model.hasInterruptedRun || model.historyTarget != null ||
                        model.attachments.isNotEmpty() || model.referenceImages.isNotEmpty() ||
                        model.quote != null || model.queuedMessage != null) {
                        val local = model.consoleAgent?.let { EtaLocalChat(agent = it, settings = model.consoleSettings) }
                        val key = model.config?.conversationKey ?: "legacy".takeIf { model.profileMissing }
                        EtaTasks.newChat(context, runtime, EtaChatSeed(localChat = local, profileKey = key,
                            workspace = model.workspace, initialDraft = EtaDraft(text = seed)))
                    } else model.updateDraft(seed)
                }
                EtaLauncherColors {
                    Column(Modifier.fillMaxWidth().height((maxHeight * .56f).coerceIn(320.dp, 530.dp).coerceAtMost(maxHeight))
                        .clip(RoundedCornerShape(26.dp)).background(etaUi.background)
                        .pointerInput(Unit) { detectTapGestures {} }.testTag("eta_surface_sheet")) {
                        Box(Modifier.fillMaxWidth().height(28.dp).pointerInput(model) {
                            var distance = 0f
                            detectVerticalDragGestures(
                                onDragStart = { distance = 0f },
                                onVerticalDrag = { _, dy -> distance += dy },
                                onDragEnd = {
                                    if (distance > 38.dp.toPx()) state.closeEta()
                                    if (distance < -38.dp.toPx() && model != null) EtaTasks.fullscreen(context, model)
                                },
                            )
                        }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(32.dp, 4.dp).background(etaUi.secondary.copy(alpha = .50f), CircleShape))
                        }
                        EtaPanelBody(runtime, state, model, active = state.etaPanelOpen, sheet = true)
                    }
                }
            }
        }
    }
    if (resumed && (state.etaPanelOpen || available && embedded)) {
        val model = EtaTasks.current ?: return
        EtaLauncherColors { EtaWorkspaceApproval(model) }
    }
}
