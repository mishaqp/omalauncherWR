package dev.omalauncher.ui.home

import dev.omalauncher.apps.IconSource
import dev.omalauncher.apps.iconKey
import android.content.ComponentName
import android.os.Process
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.apps.AppHit
import dev.omalauncher.apps.open
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.ui.LeftToRight
import dev.omalauncher.widgets.HyprLayout
import kotlin.math.roundToInt

private fun Runtime.deskApp(component: String) =
    ComponentName.unflattenFromString(component)?.let { androidApps.pinned(it, null) }?.takeIf {
        it.profile == null && it.user == Process.myUserHandle()
    }

@Composable
internal fun DeskLogo(runtime: Runtime, app: AndroidApp?, modifier: Modifier) {
    val ink = LocalWindowInk.current
    val mono = LauncherStyle.monochromeIcons
    val logo = app?.let { if (mono) runtime.androidApps.masks[it.key] else runtime.androidApps.icons[it.key] }
    if (logo == null) WindowGlyph(WindowIcon.Phone, ink.muted, modifier)
    else Image(logo, null, modifier, colorFilter = if (mono) ColorFilter.tint(ink.accent) else null)
}

@Composable
private fun DeskAction(
    runtime: Runtime,
    component: String,
    available: Boolean,
    modifier: Modifier,
    transform: Modifier,
    drag: (Offset?) -> Unit,
    drop: (Offset) -> Unit,
    remove: () -> Unit,
    dock: Boolean,
) {
    val app by remember(runtime, component) { derivedStateOf { runtime.deskApp(component) } }
    val origin = rememberHomeIcon(app?.iconKey(), if (dock) IconSource.DOCK else IconSource.WALLPAPER, available)
    val label = app?.label ?: component.substringBefore('/')
    val haptics = LocalHapticFeedback.current
    val removeText = stringResource(R.string.home_remove)
    var editing by remember(available) { mutableStateOf(false) }
    val onDrag by rememberUpdatedState(drag)
    val onDrop by rememberUpdatedState(drop)
    val ink = LocalWindowInk.current
    val removeAction = { editing = true }
    Box(
        modifier.semantics {
            contentDescription = label
            if (available) customActions = listOf(CustomAccessibilityAction(removeText) { removeAction(); true })
        }.clickable(enabled = available, role = Role.Button) {
            val target = app
            if (target == null) removeAction()
            else if (origin != null) origin.launch { AppHit.Android(target).open(runtime) }
            else AppHit.Android(target).open(runtime)
        }.pointerInput(available, component) {
            if (!available) return@pointerInput
            var delta = Offset.Zero
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    delta = Offset.Zero
                    onDrag(delta)
                },
                onDragCancel = { onDrag(null) },
                onDragEnd = {
                    onDrag(null)
                    if (delta.getDistance() < viewConfiguration.touchSlop) removeAction() else onDrop(delta)
                },
            ) { change, amount ->
                change.consume()
                delta += amount
                onDrag(delta)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        DeskLogo(runtime, app, Modifier.fillMaxSize(if (dock) .68f else .78f).then(transform).then(origin?.measure ?: Modifier))
    }
    if (editing && available) {
        Dialog(onDismissRequest = { editing = false }) {
            Column(
                Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(12.dp)).background(ink.surface).padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DeskLogo(runtime, app, Modifier.size(26.dp))
                    BasicText(label, Modifier.padding(start = 10.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = ink.text))
                    Box(Modifier.height(40.dp)) {
                        WindowTool(WindowIcon.Close, stringResource(R.string.link_close), "window_icon_cancel") { editing = false }
                    }
                }
                BasicText(removeText, Modifier.fillMaxWidth().testTag("window_icon_remove").clickable(role = Role.Button) {
                    editing = false
                    remove()
                }.padding(vertical = 12.dp), style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.accent, fontSize = 15.sp))
            }
        }
    }
}

@Composable
internal fun DeskIcons(
    runtime: Runtime,
    state: LauncherState,
    scene: HyprLayout,
    available: Boolean,
    save: (HyprLayout) -> Unit,
) {
    if (scene.icons.isEmpty()) return
    val footer = if (state.windowWallpaperId == scene.id && scene.visible.isNotEmpty()) 52.dp else 0.dp
    BoxWithConstraints(Modifier.fillMaxSize().padding(bottom = footer).testTag("window_wallpaper_icons")) {
        val cell = minOf(58.dp, maxWidth / 4, maxHeight / 6)
        val width = with(LocalDensity.current) { (maxWidth - cell).toPx().coerceAtLeast(1f) }
        val height = with(LocalDensity.current) { (maxHeight - cell).toPx().coerceAtLeast(1f) }
        for ((index, icon) in scene.icons.withIndex()) key(scene.id, icon.component) {
            var drag by remember(available) { mutableStateOf<Offset?>(null) }
            val dragging by remember(available) { derivedStateOf { drag != null } }
            val start = Offset(icon.x * width, icon.y * height)
            DeskAction(
                runtime, icon.component, available, Modifier
                    .zIndex(if (dragging) 1f else 0f)
                    .absoluteOffset { IntOffset(start.x.roundToInt(), start.y.roundToInt()) }
                    .size(cell).testTag("window_wallpaper_icon_$index").ownsWindowGesture(state) {},
                transform = Modifier.graphicsLayer {
                    val delta = drag ?: Offset.Zero
                    translationX = delta.x.coerceIn(-start.x, width - start.x)
                    translationY = delta.y.coerceIn(-start.y, height - start.y)
                    scaleX = if (drag == null) 1f else 1.12f
                    scaleY = scaleX
                },
                drag = { drag = it },
                drop = { save(scene.addIcon(icon.component, (start.x + it.x) / width, (start.y + it.y) / height)) },
                remove = { save(scene.copy(icons = scene.icons - icon)) },
                dock = false,
            )
        }
    }
}

@Composable
internal fun HyprDock(
    runtime: Runtime,
    state: LauncherState,
    scene: HyprLayout,
    available: Boolean,
    save: (HyprLayout) -> Unit,
) {
    if (!scene.dock) return
    var picker by remember(scene.id, available) { mutableStateOf(false) }
    val apps = scene.dockApps
    val ink = LocalWindowInk.current
    val shape = RoundedCornerShape(scene.style.radius.coerceAtMost(24).dp)
    val bar = scene.style.bar
    val label = stringResource(R.string.hypr_dock)
    val canAdd = apps.size < 6
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        val cell = minOf(54.dp, (maxWidth - 12.dp) / 6).coerceAtLeast(1.dp)
        val pixels = with(LocalDensity.current) { cell.toPx().coerceAtLeast(1f) }
        LeftToRight {
            Row(
                Modifier.testTag("window_dock").clip(shape).background(ink.surface.copy(alpha = bar.opacity / 100f))
                    .ownsWindowGesture(state) {}.padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for ((i, component) in apps.withIndex()) key(component) {
                    var drag by remember(available) { mutableStateOf<Offset?>(null) }
                    val dragging by remember(available) { derivedStateOf { drag != null } }
                    DeskAction(
                        runtime, component, available, Modifier.size(cell).testTag("window_dock_$i")
                            .zIndex(if (dragging) 1f else 0f),
                        transform = Modifier.graphicsLayer {
                            translationX = (drag?.x ?: 0f).coerceIn(-i * pixels, (apps.lastIndex - i) * pixels)
                            scaleX = if (drag == null) 1f else 1.12f
                            scaleY = scaleX
                        },
                        drag = { drag = it },
                        drop = { save(scene.moveDock(component, (i + (it.x / pixels).roundToInt()).coerceIn(apps.indices))) },
                        remove = { save(scene.copy(dockApps = apps - component)) },
                        dock = true,
                    )
                }
                if (canAdd) {
                    Row(
                        Modifier.height(cell).widthIn(min = cell).testTag("window_dock_add")
                            .semantics { contentDescription = label }.clickable(enabled = available, role = Role.Button) { picker = true },
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WindowGlyph(WindowIcon.Add, ink.accent, Modifier.size(22.dp))
                        if (apps.isEmpty()) BasicText(label, Modifier.padding(start = 6.dp, end = 8.dp),
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = ink.text))
                    }
                }
            }
        }
    }
    if (picker && canAdd) {
        var query by remember { mutableStateOf("") }
        Dialog(onDismissRequest = { picker = false }) {
            Column(
                Modifier.fillMaxWidth().imePadding().clip(RoundedCornerShape(12.dp)).background(ink.surface)
                    .border(1.dp, ink.line, RoundedCornerShape(12.dp)).padding(12.dp),
            ) {
                Row(Modifier.fillMaxWidth().height(42.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicText(label, Modifier.weight(1f),
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp, color = ink.text))
                    WindowTool(WindowIcon.Close, stringResource(R.string.link_close), "window_dock_cancel") { picker = false }
                }
                AndroidPicker(runtime, false, query, { query = it }, apps.toSet()) {
                    save(scene.pinDock(it.app.component.flattenToString()))
                    picker = false
                }
            }
        }
    }
}
