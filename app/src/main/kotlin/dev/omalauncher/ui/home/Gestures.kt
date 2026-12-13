package dev.omalauncher.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.core.content.edit
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.system.GestureResult
import dev.omalauncher.system.ScreenLock
import dev.omalauncher.system.SystemGesture
import dev.omalauncher.system.SystemSafety
import dev.omalauncher.ui.RestrictedSettings
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.Setting
import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleStore
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.editWidgetCommand
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import dev.omalauncher.ui.BelowAnchorEnd
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ChoicePopup
import dev.omalauncher.ui.Glyph
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.Symbol
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.settings.SettingsPage
import kotlin.math.abs

/** Agents can write style.toml and the panels it names. */
class Gestures(
    internal val context: Context,
    private val style: StyleStore,
) {
    private val assignments = mutableStateMapOf<Setting.Text, GestureAction>()
    private val systemPrefs = SystemSafety.prefs(context)

    internal val systemEnabled: Boolean get() = canLock && !SystemSafety.disabled(context)

    internal fun action(setting: Setting.Text) = assignments[setting]?.enabled(systemEnabled)

    internal fun choice(setting: Setting.Text): String {
        val action = action(setting)
        if (action is GestureAction.App) return action.id
        return gestureChoice(setting, LauncherStyle.style[setting], (action as? GestureAction.System)?.gesture)
    }

    internal fun panel(setting: Setting.Text, file: String) {
        if (SystemGesture.named(file) != null || GestureAction.application(file) != null) return
        if (assignments.remove(setting) != null) systemPrefs.edit { remove(SYSTEM_PREFIX + setting.key) }
        style.update { it.with(setting, file) }
    }

    internal fun select(setting: Setting.Text, choice: String) {
        val action = SystemGesture.named(choice) ?: return panel(setting, choice)
        if (!systemEnabled) return
        assign(setting, GestureAction.System(action))
    }

    internal fun assign(setting: Setting.Text, action: GestureAction) {
        assignments[setting] = action
        systemPrefs.edit { putString(SYSTEM_PREFIX + setting.key, action.stored()) }
    }

    var swipeUp: String
        get() = choice(Style.SWIPE_UP)
        set(choice) = panel(Style.SWIPE_UP, choice)

    var swipeDown: String
        get() = choice(Style.SWIPE_DOWN)
        set(choice) = panel(Style.SWIPE_DOWN, choice)

    var doubleTap: String
        get() = choice(Style.DOUBLE_TAP)
        set(choice) = panel(Style.DOUBLE_TAP, choice)

    val canLock: Boolean get() = ScreenLock.declared(context)
    internal val usesService: Boolean get() = canLock && (doubleTap == LOCK || (systemEnabled && assignments.values.any { it is GestureAction.System }))

    internal fun actionLabel(choice: String): Int? =
        when {
            choice == NONE -> R.string.gestures_nothing
            choice == "pages" -> R.string.pages_title
            choice == "settings" -> R.string.settings_title
            GestureAction.application(choice) != null -> R.string.gestures_app
            !canLock -> null
            choice == LOCK -> R.string.gestures_lock
            else -> SystemGesture.named(choice)?.title
        }

    fun forget(panel: String) {
        for (setting in Style.GESTURES) {
            if (choice(setting) == panel) this.panel(setting, setting.default)
        }
    }

    init {
        // Launchers before style.toml kept swipe up in preferences; moved over once, and left there for a downgrade.
        val prefs = LauncherData.prefs(context)
        if (!prefs.getBoolean(MOVED, false)) {
            if (prefs.getString(OLD_SWIPE_UP, null) == NONE) swipeUp = NONE
            prefs.edit { putBoolean(MOVED, true) }
        }
        val saved = systemPrefs.all
        for (setting in Style.GESTURES) {
            GestureAction.read(saved[SYSTEM_PREFIX + setting.key] as? String)?.let { assignments[setting] = it }
        }
    }

    companion object {
        const val NONE = "none"
        const val LOCK = "lock"
        internal const val SYSTEM_PREFIX = "system_action."
        private const val OLD_SWIPE_UP = "gesture_swipe_up"
        private const val MOVED = "gestures_in_style"
    }
}

internal fun gestureChoice(setting: Setting.Text, panel: String, assigned: SystemGesture?): String =
    assigned?.id ?: if (SystemGesture.named(panel) == null && GestureAction.application(panel) == null) panel else setting.default

internal fun Runtime.panelOf(choice: String) = choice.takeIf { it != Gestures.NONE }?.takeIf { widgets.panelInstance(it) != null }

internal fun Runtime.gestureLabel(choice: String) =
    GestureAction.application(choice)?.let { it.resolve(androidApps.byKey)?.spoken ?: gestures.context.getString(R.string.studio_missing) }
        ?: gestures.actionLabel(choice)?.let { gestures.context.getString(it) }
        ?: widgets.panels().firstOrNull { it.file.name == choice }?.let(::panelName)
        ?: choice.removeSuffix(".owl")

internal fun Runtime.panelName(spec: WidgetSpec) =
    if (spec.file.name == WidgetEngine.DRAWER && spec.name == widgets.specs.firstOrNull { it.file.name == WidgetEngine.STOCK_DRAWER }?.name) {
        gestures.context.getString(R.string.gestures_app_drawer)
    } else {
        spec.name
    }

internal fun Runtime.doubleTapAction(
    state: LauncherState,
    onLockOff: () -> Unit,
): (() -> Unit)? {
    val choice = gestures.doubleTap
    val action = gestures.action(Style.DOUBLE_TAP)
    return when {
        action != null -> ({ performGesture(Style.DOUBLE_TAP, action, state) })
        choice == Gestures.NONE -> null
        choice == Gestures.LOCK -> if (gestures.canLock) ({ if (!ScreenLock.lock()) onLockOff() }) else null
        else -> ({ panelOf(choice)?.let(state::openPull) })
    }
}

internal fun Runtime.performGesture(setting: Setting.Text, action: GestureAction, state: LauncherState) {
    if (state.drawer.value != 0f || state.pulled != null || state.homeMenuOpen || state.homeCovered || state.editing != null) return
    if (state.homeOverlay || state.homeMoving() || terminals.locked || gestures.action(setting) != action) return
    val context = gestures.context
    when (action) {
        is GestureAction.App -> {
            val app = action.resolve(androidApps.byKey)
            if (app == null && !androidApps.listed) {
                Toast.makeText(context, R.string.pages_loading, Toast.LENGTH_SHORT).show()
            } else if (app == null) {
                Toast.makeText(context, R.string.studio_missing, Toast.LENGTH_SHORT).show()
                state.show(SettingsPage.Gestures)
            } else {
                AppHit.Android(app).open(this)
            }
        }
        is GestureAction.System -> when (ScreenLock.perform(context, action.gesture)) {
            GestureResult.Done -> Unit
            GestureResult.NeedsAccess -> state.show(SettingsPage.Gestures)
            GestureResult.Disabled -> Toast.makeText(context, R.string.integration_safe, Toast.LENGTH_SHORT).show()
            GestureResult.Unavailable -> Toast.makeText(context, R.string.gestures_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
}

internal fun Runtime.gestureProblems(): List<Pair<String, List<String>>> {
    val context = gestures.context
    val drawer =
        widgets.drawerPanel()?.let { if (it == WidgetEngine.STOCK_DRAWER) context.getString(R.string.gestures_stock_drawer) else gestureLabel(it) }
            ?: context.getString(R.string.gestures_nothing)
    val drawerShows = context.getString(R.string.gestures_drawer_shows, drawer)
    val meanwhile =
        linkedMapOf(gestures.swipeUp to drawerShows, WidgetEngine.DRAWER to drawerShows) +
            (gestures.swipeDown to context.getString(R.string.gestures_swipe_down_nothing)) +
            (gestures.doubleTap to context.getString(R.string.gestures_double_tap_nothing)) +
            twoFingerLabels.mapNotNull { (setting, label) ->
                val choice = gestures.choice(setting)
                if (choice.endsWith(".owl")) choice to (context.getString(label) + " — " + context.getString(R.string.gestures_nothing)) else null
            }
    val panels =
        meanwhile.mapNotNull { (choice, what) ->
            val spec = widgets.panels().firstOrNull { it.file.name == choice && it.error != null } ?: return@mapNotNull null
            spec.file.name to listOf(context.getString(R.string.gestures_until_fixed, what, spec.error!!.lineSequence().first()))
        }
    val keys = widgets.specs.firstOrNull { it.file.name == WidgetEngine.KEYBAR && it.error != null }?.let { it.file.name to listOf(context.getString(R.string.gestures_keybar_until_fixed, it.error!!.lineSequence().first())) }
    val strip =
        widgets.specs.firstOrNull { it.file.name == WidgetEngine.STRIP && it.error != null && LauncherStyle.recentApps }
            ?.let { it.file.name to listOf(context.getString(R.string.gestures_strip_until_fixed, it.error!!.lineSequence().first())) }
    return panels + listOfNotNull(keys, strip)
}

@Composable
internal fun Modifier.drawerSwipe(
    state: LauncherState,
    enabled: Boolean = true,
): Modifier {
    val screenHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    return draggable(
        orientation = Orientation.Vertical,
        enabled = enabled,
        state = rememberDraggableState { dy -> state.dragBy(-dy / screenHeight) },
        onDragStopped = { velocity -> state.settle(velocity) },
    )
}

private enum class HomeDrag { Undecided, Drawer, Pull, Ignored }

private class DragTrack {
    var kind = HomeDrag.Undecided
}

internal fun releasedSystemSwipe(firstY: Float, dx: Float, dy: Float, threshold: Float): Boolean =
    firstY * dy > 0f && abs(dy) >= threshold && abs(dy) > abs(dx)

private fun Modifier.actionSwipes(
    runtime: Runtime,
    state: LauncherState,
    up: GestureAction?,
    down: GestureAction?,
): Modifier = pointerInput(runtime, state, up, down) {
    val threshold = 48.dp.toPx()
    awaitEachGesture {
        val start = awaitFirstDown(requireUnconsumed = false)
        var firstY = 0f
        while (true) {
            val change = awaitPointerEvent().changes.singleOrNull() ?: break
            if (change.id != start.id || change.isConsumed) break
            val delta = change.position - start.position
            if (firstY == 0f) {
                if (!change.pressed) break
                if (delta.getDistance() < viewConfiguration.touchSlop) continue
                if (abs(delta.x) >= abs(delta.y)) break
                if ((if (delta.y < 0f) up else down) == null) break
                firstY = delta.y
            }
            change.consume()
            if (!change.pressed) {
                val action = if (firstY < 0f) up else down
                if (action != null && releasedSystemSwipe(firstY, delta.x, delta.y, threshold)) {
                    runtime.performGesture(if (firstY < 0f) Style.SWIPE_UP else Style.SWIPE_DOWN, action, state)
                }
                break
            }
        }
    }
}

@Composable
internal fun Modifier.homeSwipe(
    runtime: Runtime,
    state: LauncherState,
    enabled: Boolean = true,
): Modifier {
    val gestures = runtime.gestures
    val up = gestures.action(Style.SWIPE_UP)
    val down = gestures.action(Style.SWIPE_DOWN)
    val drawerShown by remember(state) { derivedStateOf { state.drawer.value > 0f } }
    // Box is inline in Compose: reading whether the drawer shows here would recompose all of home each time it opens or closes.
    val drags = drawerShown || (up == null && gestures.swipeUp != Gestures.NONE) || (down == null && gestures.swipeDown != Gestures.NONE)
    val screenHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val drag = remember { DragTrack() }
    // Compose drops a drag under way when its handler is replaced.
    val panels = draggable(
        orientation = Orientation.Vertical,
        enabled = enabled && drags,
        state =
            rememberDraggableState { dy ->
                if (drag.kind == HomeDrag.Undecided && dy != 0f) {
                    drag.kind =
                        when {
                            state.drawer.value > 0f -> HomeDrag.Drawer
                            dy < 0f && up == null && gestures.swipeUp != Gestures.NONE -> HomeDrag.Drawer
                            dy > 0f && down == null -> runtime.panelOf(gestures.swipeDown)?.let { name -> state.pulled = name; HomeDrag.Pull } ?: HomeDrag.Ignored
                            else -> HomeDrag.Ignored
                        }
                }
                when (drag.kind) {
                    HomeDrag.Drawer -> state.dragBy(-dy / screenHeight)
                    HomeDrag.Pull -> state.pullBy(dy / screenHeight)
                    else -> {}
                }
            },
        onDragStarted = {
            drag.kind = HomeDrag.Undecided
            state.startPull()
        },
        onDragStopped = { velocity ->
            when (drag.kind) {
                HomeDrag.Drawer -> state.settle(velocity)
                HomeDrag.Pull -> state.settlePull(velocity)
                else -> {}
            }
            drag.kind = HomeDrag.Undecided
        },
    )
    return if (enabled && !drawerShown && (up != null || down != null)) panels.actionSwipes(runtime, state, up, down) else panels
}

@Composable
internal fun Modifier.pullSwipe(state: LauncherState): Modifier {
    val screenHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val pushToClose =
        remember(state, screenHeight) {
            object : NestedScrollConnection {
                override fun onPreScroll(
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y <= 0f || state.pull.value >= 1f) return Offset.Zero
                    state.pullBy(available.y / screenHeight)
                    return Offset(0f, available.y)
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source != NestedScrollSource.UserInput || available.y >= 0f) return Offset.Zero
                    if (state.pull.value >= 1f) state.startPull()
                    state.pullBy(available.y / screenHeight)
                    return Offset(0f, available.y)
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (state.pull.value >= 1f) return Velocity.Zero
                    state.settlePull(available.y)
                    return available
                }
            }
        }
    return nestedScroll(pushToClose).draggable(
        orientation = Orientation.Vertical,
        state = rememberDraggableState { dy -> state.pullBy(dy / screenHeight) },
        onDragStarted = { state.startPull() },
        onDragStopped = { velocity -> state.settlePull(velocity) },
    )
}

@Composable
fun GesturesScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
    onStore: () -> Unit,
    onShare: (WidgetSpec) -> Unit,
) {
    val gestures = runtime.gestures
    val panels = runtime.widgets.panels().map { it.file.name to runtime.panelName(it).let { name -> if (it.program == null) stringResource(R.string.gestures_has_errors, name) else name } }
    val nothing = Gestures.NONE to stringResource(R.string.gestures_nothing)
    val system = if (gestures.systemEnabled) SystemGesture.entries.map { it.id to stringResource(it.title) } else emptyList()
    val actions = listOf(PICK_APP to stringResource(R.string.gestures_open_app)) + system
    var picking by remember { mutableStateOf<Setting.Text?>(null) }
    fun select(setting: Setting.Text, choice: String) {
        if (choice == PICK_APP) picking = setting else gestures.select(setting, choice)
    }
    OverlayPanel(stringResource(R.string.gestures_title), onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            GestureRow(runtime, stringResource(R.string.gestures_swipe_up), panels + actions + nothing, gestures.swipeUp) { select(Style.SWIPE_UP, it) }
            EditPanel(runtime, gestures.swipeUp, onAgent, onShare)
            Spacer(Modifier.height(8.dp))
            GestureRow(runtime, stringResource(R.string.gestures_swipe_down), listOf(nothing) + actions + panels, gestures.swipeDown) { select(Style.SWIPE_DOWN, it) }
            EditPanel(runtime, gestures.swipeDown, onAgent, onShare)
            Spacer(Modifier.height(8.dp))
            val lock = if (gestures.canLock) listOf(Gestures.LOCK to stringResource(R.string.gestures_lock)) else emptyList()
            GestureRow(runtime, stringResource(R.string.gestures_double_tap), listOf(nothing) + lock + actions + panels, gestures.doubleTap) { select(Style.DOUBLE_TAP, it) }
            EditPanel(runtime, gestures.doubleTap, onAgent, onShare)
            BasicText(
                stringResource(R.string.gestures_two_fingers_hint),
                Modifier.padding(top = 12.dp, start = 14.dp, end = 14.dp),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
            val more = listOf(
                nothing,
                "pages" to stringResource(R.string.pages_title),
                "settings" to stringResource(R.string.settings_title),
            ) + actions + panels
            for ((setting, label) in twoFingerLabels) {
                val current = gestures.choice(setting)
                Spacer(Modifier.height(8.dp))
                GestureRow(runtime, stringResource(label), more, current) { select(setting, it) }
                EditPanel(runtime, current, onAgent, onShare)
            }
            if (gestures.usesService) ScreenLockRow(gestures.context)
            Spacer(Modifier.height(8.dp))
            BracketAction(stringResource(R.string.gestures_store), Palette.accent, Modifier.padding(start = 6.dp), onStore)
            BasicText(
                stringResource(R.string.gestures_hint),
                Modifier.padding(top = 12.dp, start = 14.dp, end = 14.dp),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }
    }
    picking?.let { setting ->
        StudioAppPicker(runtime, onlyAndroid = true, onPick = { key ->
            val action = GestureAction.application(key)
            if (action != null && action.resolve(runtime.androidApps.byKey) != null) {
                gestures.assign(setting, action)
                picking = null
            } else {
                Toast.makeText(gestures.context, R.string.studio_missing, Toast.LENGTH_SHORT).show()
            }
        }, onDismiss = { picking = null })
    }
}

private const val PICK_APP = "a:"

@Composable
private fun ScreenLockRow(context: Context) {
    val on = ScreenLock.on
    val restricted = !on && RestrictedSettings.blocksAccessibility(Build.VERSION.SDK_INT, RestrictedSettings.source(context))
    Column(Modifier.padding(start = 6.dp, top = 2.dp).fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable {
                    runCatching { context.startActivity(ScreenLock.settings()) }
                        .onFailure { Toast.makeText(context, R.string.gestures_unavailable, Toast.LENGTH_SHORT).show() }
                }
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                "[ ${stringResource(if (on) R.string.gestures_lock_settings else R.string.gestures_lock_allow)} ]",
                Modifier.padding(end = 8.dp),
                style = Mono.copy(color = if (on) Palette.muted else Palette.accent),
            )
            BasicText(
                stringResource(if (on) R.string.gestures_lock_on else R.string.gestures_lock_off),
                style = Mono.copy(color = if (on) Palette.green else Palette.muted, fontSize = TextSize.Small),
            )
        }
        if (!on) {
            val notes = listOf(R.string.gestures_lock_why) + if (restricted) listOf(R.string.gestures_lock_restricted) else emptyList()
            for (note in notes) {
                BasicText(
                    stringResource(note),
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
        }
    }
}

@Composable
private fun EditPanel(
    runtime: Runtime,
    choice: String,
    onAgent: (title: String, command: (bin: String) -> String) -> Unit,
    onShare: (WidgetSpec) -> Unit,
) {
    val spec = runtime.widgets.panels().firstOrNull { it.file.name == choice } ?: return
    Row(
        Modifier.padding(start = 6.dp, top = 2.dp).fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PanelAction(stringResource(R.string.gestures_edit)) { onAgent("Edit ${spec.name}") { editWidgetCommand(it, spec) } }
        PanelAction(stringResource(R.string.gestures_share)) { onShare(spec) }
        BasicText(spec.file.name, Modifier.padding(start = 8.dp), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}

@Composable
private fun PanelAction(
    label: String,
    onClick: () -> Unit,
) {
    BasicText(
        "[ $label ]",
        Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        style = Mono.copy(color = Palette.accent),
    )
}

@Composable
private fun GestureRow(
    runtime: Runtime,
    label: String,
    choices: List<Pair<String, String>>,
    current: String,
    onPick: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val app = GestureAction.application(current) != null
    val selected = if (app) PICK_APP else current
    val picked = choices.firstOrNull { it.first == selected } ?: (current to stringResource(R.string.gestures_missing, current))
    Row(
        Modifier.card(onClick = { open = !open }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(label, Modifier.weight(1f), style = Mono.copy(fontSize = TextSize.Item))
        Box(Modifier.weight(1.35f), contentAlignment = Alignment.CenterEnd) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText(
                    if (app) runtime.gestureLabel(current) else picked.second, Modifier.weight(1f, fill = false),
                    style = Mono.copy(color = Palette.accent, fontSize = TextSize.Item),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Symbol(if (open) Glyph.ChevronUp else Glyph.ChevronDown, Palette.muted, Modifier.padding(start = 4.dp))
            }
            if (open) {
                ChoicePopup(choices, picked, BelowAnchorEnd, onDismiss = { open = false }, onPick = { onPick(it.first) }, label = { it.second })
            }
        }
    }
}

