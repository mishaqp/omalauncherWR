package dev.omalauncher.ui.home

import android.content.Context
import android.os.Process
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.androidwindow.WindowProtocol
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TileSpec
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.render.DrawerDrag
import kotlin.math.roundToInt

internal fun Runtime.pinToDesktop(context: Context, state: LauncherState, app: AndroidApp, point: Offset? = null): Boolean {
    if (app.user != Process.myUserHandle() || app.profile != null || state.drawer.value < .99f) return false
    val current = widgets.hyprLayout(widgets.activePage) ?: return false
    val component = app.component.flattenToString()
    val next = current.addIcon(component, point?.x, point?.y)
    if (next.icons.none { it.component == component }) {
        Toast.makeText(context, context.getString(R.string.hypr_icon) + " · ${next.icons.size}/24", Toast.LENGTH_SHORT).show()
        return true
    }
    if (next != current) widgets.saveHyprland(next)
    if (next.visible.isNotEmpty()) state.windowWallpaperId = next.id
    return true
}

@Composable
internal fun rememberDrawerDrag(runtime: Runtime, state: LauncherState, panel: String?): HyprDrawerDrag? {
    if (panel != WidgetEngine.DRAWER && panel != WidgetEngine.STOCK_DRAWER) return null
    val id by remember(runtime, state) {
        derivedStateOf { if (state.drawer.value > 0f) runtime.widgets.hyprLayout(runtime.widgets.activePage)?.id else null }
    }
    val context = LocalContext.current
    return remember(runtime, state, id, context) { id?.let { HyprDrawerDrag(runtime, state, it, context) } }
}

internal class HyprDrawerDrag(
    private val runtime: Runtime,
    private val state: LauncherState,
    private val pageId: String,
    private val context: Context,
) : DrawerDrag {
    private class Source { var coordinates: LayoutCoordinates? = null }

    private var held: AndroidApp? = null
    private var original: (() -> Unit)? = null
    private var app by mutableStateOf<AndroidApp?>(null)
    private var point by mutableStateOf(Offset.Zero)
    private var bounds = Rect.Zero
    private var window by mutableStateOf(Rect.Zero)
    val dragging get() = app != null

    private fun scene() = runtime.widgets.hyprLayout(runtime.widgets.activePage)?.takeIf {
        it.id == pageId && state.drawer.value >= .99f && !state.homeMoving()
    }

    private fun canOpen(page: HyprLayout) = with(runtime.androidWindows) {
        supported && settings.enabled && tiles.size < WindowProtocol.MAX_WINDOWS && page.order.size < 6
    }

    override fun deferMenu(show: () -> Unit): Boolean {
        if (held == null) return false
        original = show
        return true
    }

    @Composable
    override fun handle(key: String): Modifier {
        val icon = remember(this, key) { Source() }
        return Modifier.onPlaced { icon.coordinates = it }.pointerInput(this@HyprDrawerDrag, key) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val page = scene() ?: return@awaitEachGesture
                val choice = runtime.androidApps.byKey[key]?.takeIf {
                    it.profile == null && it.user == Process.myUserHandle() && it.component.packageName != context.packageName
                } ?: return@awaitEachGesture
                if (held != null) return@awaitEachGesture
                held = choice
                try {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()?.takeIf { it.id == down.id } ?: break
                        val menu = original
                        if (menu == null) {
                            if (!change.pressed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                            continue
                        }
                        if (!change.pressed) {
                            if (!change.isConsumed) {
                                if (dragging) drop(choice) else menu()
                            }
                            break
                        }
                        if (!dragging && (change.position - down.position).getDistance() <= viewConfiguration.touchSlop) continue
                        val source = icon.coordinates?.takeIf { it.isAttached } ?: break
                        if (scene()?.id != page.id) break
                        change.consume()
                        point = source.localToRoot(change.position)
                        app = choice
                    }
                } finally {
                    held = null
                    original = null
                    app = null
                    window = Rect.Zero
                }
            }
        }
    }

    private fun drop(choice: AndroidApp) {
        val page = scene() ?: return
        if (point !in bounds || runtime.androidApps.byKey[choice.key]?.user != choice.user) return
        if (point in window) {
            if (!canOpen(page)) return
            val next = page.add(TileSpec(TileContent.Android, choice.component.flattenToString())) ?: return
            val kind = next.focus ?: return
            if (runtime.androidWindows.tile(page.id, kind) != null ||
                !runtime.androidWindows.open(page.id, kind, choice.component, choice.label)) {
                Toast.makeText(context, R.string.hypr_android_failed, Toast.LENGTH_SHORT).show()
                return
            }
            runtime.widgets.saveHyprland(next)
            state.windowWallpaperId = null
        } else {
            val position = Offset((point.x - bounds.left) / bounds.width, (point.y - bounds.top) / bounds.height)
            if (!runtime.pinToDesktop(context, state, choice, position)) return
        }
        state.closeNow()
    }

    @Composable
    fun Preview() {
        val current = app ?: return
        val page = scene() ?: return
        val ink = remember(page.style) { windowInk(page.style) }
        val over by remember { derivedStateOf { point in window } }
        val target = if (over) ink.accent else ink.line
        val shape = RoundedCornerShape(14.dp)
        CompositionLocalProvider(LocalWindowInk provides ink) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(10.dp).onPlaced { bounds = it.boundsInRoot() }) {
                if (canOpen(page)) {
                    Row(
                        Modifier.fillMaxWidth().height(64.dp).testTag("window_drop_app")
                            .onPlaced { window = it.boundsInRoot() }.background(ink.surface, shape).border(2.dp, target, shape),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WindowGlyph(WindowIcon.Add, ink.accent)
                        BasicText(stringResource(R.string.hypr_android_app),
                            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = if (over) ink.accent else ink.text))
                    }
                }
                BasicText(
                    stringResource(R.string.hypr_icon) + " · " + current.label,
                    Modifier.align(Alignment.BottomCenter).background(ink.surface, shape).padding(12.dp),
                    style = TextStyle(fontFamily = FontFamily.Monospace, color = ink.text, fontSize = 14.sp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Box(
                    Modifier.absoluteOffset {
                        IntOffset((point.x - bounds.left).roundToInt() - 28.dp.roundToPx(), (point.y - bounds.top).roundToInt() - 58.dp.roundToPx())
                    }.size(56.dp).background(ink.surface, shape).border(1.dp, ink.accent, shape),
                    contentAlignment = Alignment.Center,
                ) {
                    DeskLogo(runtime, current, Modifier.size(42.dp))
                }
            }
        }
    }
}
