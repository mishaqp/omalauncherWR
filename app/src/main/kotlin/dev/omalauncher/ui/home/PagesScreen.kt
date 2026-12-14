package dev.omalauncher.ui.home

import dev.omalauncher.ui.LocalPanelScrollEnd
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.widgets.AndroidWidgetItem
import dev.omalauncher.widgets.HomeItem
import dev.omalauncher.widgets.WidgetItem
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.editWidgetCommand
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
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
    onStudio: (StudioTarget) -> Unit,
    onEditPage: (Int) -> Unit,
) {
    val engine = runtime.widgets
    val pages = engine.pages
    val home = homePageIn(pages, LauncherStyle.homePage)
    // One state for good: the handles' gestures outlive compositions.
    var order by remember { mutableStateOf(pages) }
    var dragged by remember { mutableStateOf<Int?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<Int, Int>() }
    var removing by remember { mutableStateOf<Pair<Int, List<HomeItem>>?>(null) }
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
        BasicText(
            stringResource(R.string.pages_intro),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
        Spacer(Modifier.height(12.dp))
    // Android can reopen settings on its own after the process died, without home, which starts the engine.
        if (!engine.loaded) {
            LaunchedEffect(Unit) { runtime.start() }
            BasicText(stringResource(R.string.pages_loading), style = Mono.copy(color = Palette.muted))
            return@OverlayPanel
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(LocalPanelScrollEnd.current), verticalArrangement = Arrangement.spacedBy(RowGap)) {
            for (page in if (dragged == null) pages else order) {
                key(page) {
                    val handleFocus = remember { FocusRequester() }
                    DisposableEffect(page) {
                        handles[page] = handleFocus
                        onDispose { if (handles[page] === handleFocus) handles.remove(page) }
                    }
                    val lifted = dragged == page || grabbed != null && grabbed == pages.indexOf(page)
                    val items = engine.itemsOn(page)
                    val owner = engine.layout.owner(items) as? WidgetItem
                    val design = LauncherStyle.style.editablePageDesign(engine.layout.screen, page, items.any { it.isFace })
                    PageRow(
                        home = page == home,
                        items = items,
                        owner = owner,
                        name = design?.name?.takeIf { it.isNotBlank() },
                        onEditPage = if (design != null) ({ onEditPage(page) }) else null,
                        lifted = lifted,
                        onAgent = onAgent,
                        onShare = onShare,
                        onStudio = { onStudio(StudioTarget(engine.layout.screen, it.file.name)) },
                        onRemove = { removing = page to engine.itemsOn(page) },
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
    removing?.let { (page, items) ->
        val context = LocalContext.current
        val owner = engine.layout.owner(items) as? WidgetItem
        val design = LauncherStyle.style.editablePageDesign(engine.layout.screen, page, items.any { it.isFace })
        val name = owner?.spec?.name ?: design?.name?.takeIf { it.isNotBlank() }
        ConfirmDialog(
            if (name != null) stringResource(R.string.pages_remove_named, name) else stringResource(R.string.pages_remove_page),
            listOfNotNull(
                if (owner == null) stringResource(R.string.pages_remove_tiles_message, pageContents(items)) else null,
                if (items.any { it is WidgetItem }) stringResource(R.string.owl_removal_warning) else null,
                if (items.any { it is AndroidWidgetItem }) stringResource(R.string.android_widget_remove_notice) else null,
            ).joinToString("\n\n"),
            stringResource(R.string.pages_remove),
            onDismiss = { removing = null },
        ) {
            removing = null
            if (!engine.removePage(page, items)) {
                val reason = if (engine.itemsOn(page) != items) R.string.files_failed else R.string.owl_remove_failed
                Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
            }
        }
    }
}

private val RowGap = 8.dp

@Composable
private fun pageContents(items: List<HomeItem>): String {
    val widgets = items.filterIsInstance<WidgetItem>().map { it.spec.name } +
        items.filterIsInstance<AndroidWidgetItem>().map { it.provider.substringBefore('/') }
    val apps = items.size - widgets.size
    val appCount = if (apps > 0) pluralStringResource(R.plurals.pages_apps, apps, apps) else null
    return (widgets + listOfNotNull(appCount)).joinToString(", ").ifEmpty { stringResource(R.string.pages_empty) }
}

internal fun pageLabels(home: Boolean, face: Boolean, error: Boolean): List<Int> = buildList {
    if (home) add(R.string.pages_home)
    if (face) add(R.string.pages_face)
    if (error) add(R.string.pages_doesnt_compile)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PageRow(
    home: Boolean,
    items: List<HomeItem>,
    owner: WidgetItem?,
    name: String?,
    onEditPage: (() -> Unit)?,
    lifted: Boolean,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
    onShare: (WidgetSpec) -> Unit,
    onStudio: (WidgetSpec) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier,
    handle: Modifier,
) {
    Row(
        modifier
            .height(IntrinsicSize.Min)
            .frame(if (lifted) 2.dp else 1.dp, if (lifted) Palette.accent else Palette.border, Palette.background, radius = 12.dp)
            .padding(end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(handle.width(56.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
            BasicText("≡", style = Mono.copy(color = if (lifted) Palette.accent else Palette.muted, fontSize = 34.sp))
        }
        Spacer(Modifier.width(4.dp))
        Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val spec = owner?.spec
            val title = if (onEditPage != null) Modifier.clickable(onClickLabel = stringResource(R.string.page_edit), onClick = onEditPage) else Modifier
            BasicText(spec?.name ?: name ?: pageContents(items), title, style = Mono.copy(fontSize = TextSize.Item), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (name != null) BasicText(
                pageContents(items), style = Mono.copy(fontSize = TextSize.Small, color = Palette.muted),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (home || spec != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (label in pageLabels(home, spec != null, spec?.error != null)) {
                        val color = when (label) {
                            R.string.pages_home -> Palette.accent
                            R.string.pages_doesnt_compile -> Palette.red
                            else -> Palette.muted
                        }
                        BasicText(stringResource(label), style = Mono.copy(color = color, fontSize = TextSize.Small))
                    }
                }
            }
            FlowRow(Modifier.offset(x = (-8).dp)) {
                if (onEditPage != null) BracketAction(stringResource(R.string.page_edit), Palette.accent, onClick = onEditPage)
                if (spec != null) {
                    if (spec.isFace) BracketAction(stringResource(R.string.studio_menu), Palette.accent) { onStudio(spec) }
                    BracketAction(stringResource(R.string.pages_edit), Palette.accent) { onAgent("Edit ${spec.name}") { editWidgetCommand(it, spec) } }
                    BracketAction(stringResource(R.string.pages_share), Palette.accent) { onShare(spec) }
                }
                BracketAction(stringResource(R.string.pages_remove), Palette.red, onClick = onRemove)
            }
        }
    }
}
