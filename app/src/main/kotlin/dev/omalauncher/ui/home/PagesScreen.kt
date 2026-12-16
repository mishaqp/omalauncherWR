package dev.omalauncher.ui.home

import dev.omalauncher.ui.LocalPanelScrollEnd
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.editWidgetCommand
import dev.omalauncher.widgets.isFacePage
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Style
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.activateKeys
import dev.omalauncher.ui.frame
import dev.omalauncher.ui.keyStepped

@Composable
internal fun PagesScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
    onShare: (WidgetSpec) -> Unit,
) {
    val engine = runtime.widgets
    val pages = engine.pages
    val home = homePageIn(pages, LauncherStyle.homePage)
    // One state for good: the handles' gestures outlive compositions.
    var order by remember { mutableStateOf(pages) }
    var dragged by remember { mutableStateOf<Int?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Int, Int>() }
    var removing by remember { mutableStateOf<Int?>(null) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var added by remember { mutableStateOf<Int?>(null) }
    val scroll = rememberScrollState()
    LaunchedEffect(added, pages) {
        val page = added ?: return@LaunchedEffect
        if (page in pages) {
            withFrameNanos {}
            try {
                scroll.animateScrollTo(scroll.maxValue)
            } finally {
                if (added == page) added = null
            }
        }
    }
    val haptics = LocalHapticFeedback.current
    val gap = with(LocalDensity.current) { RowGap.roundToPx() }
    val handles = remember { mutableStateMapOf<Int, FocusRequester>() }
    var grabbed by remember { mutableStateOf<Int?>(null) }
    var follow by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(follow) {
        val i = follow ?: return@LaunchedEffect
        withFrameNanos {}
        engine.pages.getOrNull(i)?.let { handles[it]?.requestFocus() }
        follow = null
    }
    OverlayPanel(stringResource(R.string.pages_title), onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        // Android can reopen settings on its own after the process died, without home, which starts the engine.
        if (!engine.loaded) {
            LaunchedEffect(Unit) { runtime.start() }
            BasicText(stringResource(R.string.pages_loading), style = Mono.copy(color = Palette.muted))
            return@OverlayPanel
        }
        Column(Modifier.verticalScroll(scroll).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(RowGap)) {
            BasicText(
                stringResource(R.string.pages_intro),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
            BracketAction(stringResource(R.string.hypr_add_page), Palette.accent) {
                added = engine.addHyprland()
            }
            for (page in if (dragged == null) pages else order) {
                key(page) {
                    val handleFocus = remember { FocusRequester() }
                    DisposableEffect(page) {
                        handles[page] = handleFocus
                        onDispose { if (handles[page] === handleFocus) handles.remove(page) }
                    }
                    val lifted = dragged == page || grabbed != null && grabbed == pages.indexOf(page)
                    val items = engine.itemsOn(page)
                    val scene = engine.hyprLayout(page)
                    PageRow(
                        page = page,
                        home = page == home,
                        onHome = { engine.makeHome(page) },
                        items = items,
                        owner = engine.layout.owner(items) as? WidgetItem,
                        scene = scene,
                        onTypeChange = { engine.setHyprland(page, it) },
                        onAppearance = { editing = scene?.id },
                        lifted = lifted,
                        onAgent = onAgent,
                        onShare = onShare,
                        onRemove = { removing = page },
                        modifier =
                                Modifier
                                    .zIndex(if (lifted) 1f else 0f)
                                    .graphicsLayer { translationY = if (lifted) offset else 0f }
                                    .onSizeChanged { heights[page] = it.height },
                        handle =
                            Modifier
                                .focusRequester(handleFocus)
                                .onFocusChanged { if (!it.isFocused && follow == null && grabbed == engine.pages.indexOf(page)) grabbed = null }
                                .onKeyEvent { e ->
                                    val pick = e.key in activateKeys
                                    if (!pick && !(e.key == Key.Escape && grabbed != null)) return@onKeyEvent false
                                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) {
                                        val i = engine.pages.indexOf(page)
                                        grabbed = if (pick && grabbed != i) i else null
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    true
                                }.keyStepped(vertical = true) { by, _ ->
                                    val now = engine.pages
                                    val i = now.indexOf(page)
                                    if (grabbed != i) return@keyStepped false
                                    if (follow != null) return@keyStepped true
                                    val to = i + by
                                    if (i < 0 || to !in now.indices) return@keyStepped false
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    engine.arrangePages(now.toMutableList().apply { add(to, removeAt(i)) })
                                    grabbed = to
                                    follow = to
                                    true
                                }.pointerInput(page) {
                                    detectVerticalDragGestures(
                                        onDragStart = {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            order = engine.pages
                                            dragged = page
                                            offset = 0f
                                        },
                                        onVerticalDrag = { change, dy ->
                                            change.consume()
                                            offset += dy
                                            val i = order.indexOf(page)
                                            if (i < 0) return@detectVerticalDragGestures
                                            val next = order.getOrNull(i + 1)
                                            val prev = order.getOrNull(i - 1)
                                            val nextHeight = next?.let { heights[it] } ?: 0
                                            val prevHeight = prev?.let { heights[it] } ?: 0
                                            if (next != null && offset > nextHeight / 2f) {
                                                order = order.toMutableList().apply { add(i + 1, removeAt(i)) }
                                                offset -= nextHeight + gap
                                            } else if (prev != null && offset < -prevHeight / 2f) {
                                                order = order.toMutableList().apply { add(i - 1, removeAt(i)) }
                                                offset += prevHeight + gap
                                            }
                                        },
                                        onDragEnd = {
                                            dragged = null
                                            offset = 0f
                                            // Read now, not as composed: the drag outlives the composition it started in.
                                            if (order != engine.pages) engine.arrangePages(order)
                                        },
                                        onDragCancel = {
                                            dragged = null
                                            offset = 0f
                                        },
                                    )
                                },
                    )
                }
            }
        }
    }
    editing?.let { id ->
        val scene = pages.firstNotNullOfOrNull { engine.hyprLayout(it)?.takeIf { layout -> layout.id == id } }
        if (scene != null) {
            HyprStyleEditor(
                scene = scene,
                onApply = { engine.saveHyprland(it) },
                close = { editing = null },
            )
        }
    }
    removing?.let { page ->
        val items = engine.itemsOn(page)
        val owner = engine.layout.owner(items) as? WidgetItem
        val scene = engine.hyprLayout(page)
        ConfirmDialog(
            if (owner != null) stringResource(R.string.pages_remove_named, owner.spec.name) else stringResource(R.string.pages_remove_page),
            when {
                scene != null -> stringResource(R.string.hypr_remove_info)
                owner != null -> stringResource(R.string.pages_remove_face_message)
                else -> stringResource(R.string.pages_remove_tiles_message, pageContents(items))
            },
            stringResource(R.string.pages_remove),
            onDismiss = { removing = null },
        ) {
            removing = null
            if (engine.hyprLayout(page)?.id == scene?.id) engine.removePage(page)
        }
    }
}

private val RowGap = 8.dp

@Composable
private fun pageContents(items: List<HomeItem>): String {
    val widgets = items.filterIsInstance<WidgetItem>().map { it.spec.name }
    val apps = items.size - widgets.size
    val appCount = if (apps > 0) pluralStringResource(R.plurals.pages_apps, apps, apps) else null
    return (widgets + listOfNotNull(appCount)).joinToString(", ").ifEmpty { stringResource(R.string.pages_empty) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageRow(
    page: Int,
    home: Boolean,
    onHome: () -> Unit,
    items: List<HomeItem>,
    owner: WidgetItem?,
    scene: HyprLayout?,
    onTypeChange: (Boolean) -> Unit,
    onAppearance: () -> Unit,
    lifted: Boolean,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
    onShare: (WidgetSpec) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier,
    handle: Modifier,
) {
    Box(
        modifier
            .frame(if (lifted) 2.dp else 1.dp, if (lifted) Palette.accent else Palette.border, Palette.background, radius = 12.dp)
            .padding(end = 12.dp),
    ) {
        Box(Modifier.matchParentSize()) {
            Box(handle.width(56.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                BasicText("≡", style = Mono.copy(color = if (lifted) Palette.accent else Palette.muted, fontSize = 34.sp))
            }
        }
        Column(Modifier.fillMaxWidth().padding(start = 60.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val spec = owner?.spec
            val label = when {
                spec != null -> spec.name
                scene != null -> scene.visible.map { stringResource(scene.spec(it).content.title) }.joinToString(" · ").ifEmpty { stringResource(R.string.pages_empty) }
                else -> pageContents(items)
            }
            Row(verticalAlignment = Alignment.Top) {
                if (home) {
                    BasicText(
                        stringResource(R.string.pages_home),
                        Modifier.padding(end = 8.dp),
                        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                    )
                }
                BasicText(label, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item), maxLines = 2, overflow = TextOverflow.Ellipsis)
                BasicText(
                    when {
                        spec?.error != null -> stringResource(R.string.pages_doesnt_compile)
                        spec != null -> stringResource(R.string.pages_face)
                        else -> ""
                    },
                    style = Mono.copy(color = if (spec?.error != null) Palette.red else Palette.muted, fontSize = TextSize.Small),
                )
            }
            if (!isFacePage(page) && items.none { it.isFace }) {
                PageTypeSelector(scene != null, onTypeChange)
            }
            FlowRow(Modifier.offset(x = (-8).dp)) {
                if (!home && page in Style.HOME_PAGE.range) BracketAction(stringResource(R.string.pages_make_home), Palette.accent, onClick = onHome)
                if (scene != null) BracketAction(stringResource(R.string.hypr_appearance), Palette.accent, onClick = onAppearance)
                if (spec != null) {
                    BracketAction(stringResource(R.string.pages_edit), Palette.accent) { onAgent("Edit ${spec.name}") { editWidgetCommand(it, spec) } }
                    BracketAction(stringResource(R.string.pages_share), Palette.accent) { onShare(spec) }
                }
                BracketAction(stringResource(R.string.pages_remove), Palette.red, onClick = onRemove)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageTypeSelector(hyprland: Boolean, onChange: (Boolean) -> Unit) {
    FlowRow(
        Modifier.selectableGroup().padding(top = 6.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (hypr in listOf(false, true)) {
            val active = hypr == hyprland
            Box(
                Modifier
                    .frame(1.dp, if (active) Palette.accent else Palette.border, if (active) Palette.accent else Palette.background, radius = 8.dp)
                    .selectable(active, role = Role.RadioButton) { if (!active) onChange(hypr) }
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    stringResource(if (hypr) R.string.hyprland_title else R.string.hypr_page_oml),
                    style = Mono.copy(color = if (active) Palette.background else Palette.foreground, fontSize = TextSize.Small),
                )
            }
        }
    }
}
