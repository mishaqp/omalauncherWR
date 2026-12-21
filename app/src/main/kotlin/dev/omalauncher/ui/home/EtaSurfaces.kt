package dev.omalauncher.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.content.edit
import kotlin.math.roundToInt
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntRect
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

@Composable
internal fun etaAppDraft(app: AndroidApp) =
    stringResource(R.string.eta_surface_app, app.component.flattenToShortString())

@Composable
internal fun etaPanelAction(apps: AndroidAppCatalog, state: LauncherState): (@Composable (WidgetInstance, () -> Unit) -> Unit)? {
    if (!LocalEtaEntries.current.hasEntryPoint()) return null
    return { inst, dismiss -> EtaAppMenu(apps, state, inst, dismiss) }
}

@Composable
private fun EtaAppMenu(apps: AndroidAppCatalog, state: LauncherState, inst: WidgetInstance, dismiss: () -> Unit) {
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
internal fun EtaBarButton(state: LauncherState, search: Boolean, ink: Color = Palette.foreground) {
    val label = stringResource(R.string.eta_surface_ask)
    Box(Modifier.size(40.dp).testTag(if (search) "eta_surface_search" else "eta_surface_panel")
        .clip(CircleShape).semantics { contentDescription = label }
        .clickable(role = Role.Button) {
            state.openEta(if (search) state.query else "")
            if (search) state.query = ""
        }, contentAlignment = Alignment.Center) {
        EtaMark(EtaIcon.Chat, ink, Modifier.size(20.dp))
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

@Composable
internal fun EtaDesktop(runtime: Runtime, state: LauncherState) {
    val entries = LocalEtaEntries.current
    val buttons = EtaEntry.Floating in entries || EtaEntry.Edge in entries
    val transition = remember { MutableTransitionState(false) }
    transition.targetState = state.etaPanelOpen
    val hidden = !transition.targetState && !transition.currentState && transition.isIdle
    if (!buttons && hidden) return
    val available by remember(runtime, state) { derivedStateOf {
        state.drawerClosed && !state.homeCovered && state.pulled == null && !state.homeMenuOpen &&
            state.editing == null && runtime.widgets.openScreen == null && !state.homeMoving() && !runtime.terminals.locked
    } }
    if (buttons && available) {
        val label = stringResource(R.string.eta_surface_ask)
        Box(Modifier.fillMaxSize().etaHiddenInCaptures().windowInsetsPadding(WindowInsets.safeGestures.union(WindowInsets.safeDrawing))) {
            if (EtaEntry.Floating in entries) EtaLauncherColors {
                Box(Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 118.dp)
                    .size(48.dp).clip(CircleShape).background(etaUi.text)
                    .testTag("eta_surface_float").semantics { contentDescription = label }
                    .clickable(role = Role.Button) { state.openEta() }, contentAlignment = Alignment.Center) {
                    EtaMark(EtaIcon.Chat, etaUi.background, Modifier.size(23.dp))
                }
            }
            if (EtaEntry.Edge in entries) EtaLauncherColors {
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
    if (hidden) return
    val back = etaPanelBackProgress(state.etaPanelOpen, state::closeEta)
    AnimatedVisibility(transition, modifier = Modifier.etaHiddenInCaptures(), enter = fadeIn(tween(160)), exit = fadeOut(tween(150))) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()
                .drawBehind { drawRect(Color.Black, alpha = .46f * (1f - back.value * .8f)) }
                .clickable(onClick = state::closeEta))
            BoxWithConstraints(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 8.dp, vertical = 6.dp).widthIn(max = 620.dp).fillMaxWidth()
                .graphicsLayer { translationY = size.height * .45f * back.value }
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
                        EtaPanelBody(runtime, state, model, active = state.etaPanelOpen)
                    }
                }
            }
        }
    }
    if (state.etaPanelOpen) {
        val model = EtaTasks.current ?: return
        if (!etaWorkspacePending(model)) return
        var resumed by remember { mutableStateOf(false) }
        LifecycleResumeEffect(Unit) {
            resumed = true
            onPauseOrDispose { resumed = false }
        }
        if (resumed) EtaLauncherColors { EtaWorkspaceApproval(model) }
    }
}

internal fun etaCapsuleArea(
    area: IntRect, occupied: List<IntRect>, target: Int, minimum: Int, height: Int, preferred: IntOffset? = null,
): IntRect? {
    if (area.width < minimum || area.height < height || minimum < 1 || height < 1 || target < minimum) return null
    val candidates = buildList {
        add(area.top)
        if (preferred != null) {
            add(area.bottom - height)
            add((preferred.y - height / 2).coerceIn(area.top, area.bottom - height))
            for (item in occupied) add(item.top - height)
        }
        for (item in occupied) add(item.bottom)
    }.filter { it in area.top..area.bottom - height }.distinct().sorted()
    var nearest = Long.MAX_VALUE
    val blocks = occupied.sortedBy { it.left }
    var best: IntRect? = null
    for (top in candidates) {
        var left = area.left
        fun consider(end: Int) {
            val width = minOf(target, end - left)
            if (width < minimum) return
            val start = ((preferred ?: area.center).x - width / 2).coerceIn(left, end - width)
            val previous = best
            val spot = IntRect(start, top, start + width, top + height)
            if (preferred != null) {
                val dx = spot.center.x.toLong() - preferred.x
                val dy = spot.center.y.toLong() - preferred.y
                val distance = dx * dx + dy * dy
                if (distance < nearest || distance == nearest && width > (previous?.width ?: 0)) {
                    nearest = distance
                    best = spot
                }
            } else if (previous == null || width > previous.width || width == previous.width && top == previous.top &&
                kotlin.math.abs(spot.center.x - area.center.x) < kotlin.math.abs(previous.center.x - area.center.x)) {
                best = spot
            }
        }
        for (block in blocks) {
            if (block.top >= top + height || block.bottom <= top) continue
            consider(minOf(block.left, area.right))
            left = maxOf(left, block.right)
            if (left >= area.right) break
        }
        consider(area.right)
        if (best?.width == target && (preferred == null || nearest == 0L)) break
    }
    return best
}

internal val LocalEtaPromptSlot = staticCompositionLocalOf { mutableStateOf(false) }

@Composable
internal fun EtaPromptCapsule(trailing: Dp) {
    if (!LocalEtaPromptSlot.current.value) return
    EtaTaskSlot {
        BoxWithConstraints(Modifier.heightIn(max = PromptBarHeight)) {
            val free = maxWidth - trailing - 48.dp
            if (free >= 94.dp) EtaTaskCapsule(Modifier.widthIn(max = free).etaHiddenInCaptures())
        }
    }
}

@Composable
internal fun EtaGridCapsule(area: IntRect, occupied: List<IntRect>) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val safe = WindowInsets.safeGestures
    with(density) {
        val available = IntRect(
            maxOf(area.left, safe.getLeft(this, direction)), maxOf(area.top, safe.getTop(this)),
            minOf(area.right, LocalWindowInfo.current.containerSize.width - safe.getRight(this, direction)),
            minOf(area.bottom, LocalWindowInfo.current.containerSize.height - safe.getBottom(this)),
        )
        val app = LocalContext.current.applicationContext
        val prefs = remember(app) { app.etaAppearancePreferences() }
        val key = "capsule-" + LocalConfiguration.current.orientation
        val xKey = "$key-x"
        val yKey = "$key-y"
        var saved by remember(key, available) {
            val x = prefs.getFloat(xKey, -1f)
            val y = prefs.getFloat(yKey, -1f)
            mutableStateOf(if (x in 0f..1f && y in 0f..1f)
                IntOffset(available.left + (x * available.width).roundToInt(), available.top + (y * available.height).roundToInt()) else null)
        }
        var moving by remember(available, occupied, key) { mutableStateOf<IntOffset?>(null) }
        val blocks = remember(occupied, this) { occupied.map { it.inflate(2.dp.roundToPx()) } }
        val target = remember(available, blocks, this, moving, saved) {
            etaCapsuleArea(available, blocks, 254.dp.roundToPx(), 94.dp.roundToPx(), 42.dp.roundToPx(), moving ?: saved)
        }
        if (target == null) {
            val slot = LocalEtaPromptSlot.current
            DisposableEffect(slot) {
                slot.value = true
                onDispose { slot.value = false }
            }
            return
        }
        val current by rememberUpdatedState(target)
        val drag = Modifier.pointerInput(available, blocks, key) {
            var grab = Offset.Zero
            detectDragGesturesAfterLongPress(
                onDragStart = { point ->
                    grab = Offset(point.x - size.width / 2f, point.y - size.height / 2f)
                },
                onDragCancel = { moving = null },
                onDragEnd = {
                    moving?.let { point ->
                        val spot = IntOffset(point.x.coerceIn(available.left, available.right), point.y.coerceIn(available.top, available.bottom))
                        saved = spot
                        prefs.edit {
                            putFloat(xKey, (spot.x - available.left).toFloat() / available.width)
                            putFloat(yKey, (spot.y - available.top).toFloat() / available.height)
                        }
                    }
                    moving = null
                },
            ) { change, _ ->
                change.consume()
                val point = change.position - grab
                moving = IntOffset(current.center.x + (point.x - size.width / 2f).roundToInt(),
                    current.center.y + (point.y - size.height / 2f).roundToInt())
            }
        }
        Box(Modifier.absoluteOffset { target.topLeft }.size(target.width.toDp(), target.height.toDp()).etaHiddenInCaptures(),
            contentAlignment = Alignment.Center) {
            EtaTaskCapsule(drag)
        }
    }
}
