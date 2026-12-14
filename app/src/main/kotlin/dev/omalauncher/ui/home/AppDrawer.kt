package dev.omalauncher.ui.home

import androidx.compose.runtime.key
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.render.WidgetContent
import dev.omalauncher.widgets.render.WidgetStrip
import dev.omalauncher.widgets.runtime.WidgetInstance
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Obj
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import dev.omalauncher.R
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Velocity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.ColorFilter
import dev.omalauncher.apps.AndroidApp
import dev.omalauncher.apps.AndroidShortcut
import dev.omalauncher.Runtime
import dev.omalauncher.linux.LinuxApp
import dev.omalauncher.theme.Style
import dev.omalauncher.widgets.PanelKind
import dev.omalauncher.widgets.lang.STORE_APP
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.runtime.NotificationDots
import dev.omalauncher.ui.ClearTextButton
import dev.omalauncher.ui.EdgeGap
import dev.omalauncher.ui.HomeGap
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.linux.AppRemoval
import dev.omalauncher.ui.leavesUpDown

internal sealed interface AppHit {
    val key: String
    val label: String

    val spoken: String get() = label

    val alias: String? get() = null

    fun paused(runtime: Runtime) = false

    val hasDot: Boolean get() = false

    data class Linux(
        val app: LinuxApp,
        val removal: AppRemoval? = null,
    ) : AppHit {
        override val key get() = "l:" + app.id
        override val label get() = app.name
    }

    data class Android(
        val app: AndroidApp,
    ) : AppHit {
        override val key get() = "a:" + app.key
        override val label get() = app.label
        override val spoken get() = app.spoken
        override val alias get() = if (app.profile != null) "${app.label} ${if (app.clone) "clone" else "work"}" else null

        override val hasDot get() = NotificationDots.has(app.component.packageName, app.profile)

        override fun paused(runtime: Runtime) = runtime.androidApps.paused(app.profile)
    }

    data class Owl(
        val spec: WidgetSpec,
    ) : AppHit {
        override val key get() = "o:" + spec.file.name
        override val label get() = spec.name
    }

    data class Shortcut(
        val shortcut: AndroidShortcut,
    ) : AppHit {
        override val key get() = "s:" + shortcut.key
        override val label get() = shortcut.label
        override val spoken get() = shortcut.spoken
        override val alias get() = if (shortcut.profile != null) "${shortcut.label} ${if (shortcut.clone) "clone" else "work"}" else null

        override val hasDot get() = NotificationDots.has(shortcut.ref.packageName, shortcut.profile, shortcut.ref.id)

        override fun paused(runtime: Runtime) = runtime.androidApps.paused(shortcut.profile)
    }

    data class Store(
        override val label: String,
    ) : AppHit {
        override val key get() = STORE_APP
    }
}

internal fun linuxHits(runtime: Runtime): List<AppHit.Linux> = runtime.linuxApps.let { linux -> linux.apps.map { AppHit.Linux(it, linux.removals[it.id]) } }

internal fun allApps(runtime: Runtime): List<AppHit> =
    runtime.widgets.apps().map { AppHit.Owl(it) } + linuxHits(runtime) + runtime.androidApps.apps.map { AppHit.Android(it) } +
        runtime.androidApps.shortcuts.map { AppHit.Shortcut(it) }

internal class AppHandlers(
    val launch: (AppHit) -> Unit,
    val pin: (AppHit) -> Unit,
    val info: (AndroidApp) -> Unit,
    val uninstall: (AndroidApp) -> Unit,
    val uninstallLinux: (LinuxApp, AppRemoval) -> Unit,
    val remove: (AndroidShortcut) -> Unit,
    val shortcuts: (AndroidApp) -> ShortcutMenu,
    val edit: (WidgetSpec) -> Unit,
    val voice: (WidgetSpec) -> Unit,
    val share: (WidgetSpec) -> Unit,
    val removeOwl: (WidgetSpec) -> Unit,
    val openFolder: (Int) -> Unit,
)

/** What `android.drawer` and `android.recent` call its kind. */
internal val AppHit.kind: String
    get() =
        when (this) {
            is AppHit.Android -> "android"
            is AppHit.Linux -> "linux"
            is AppHit.Owl -> "owl"
            is AppHit.Shortcut -> "shortcut"
            is AppHit.Store -> "store"
        }

internal val AppHit.profileKind: String?
    get() =
        when (this) {
            is AppHit.Android -> app.profile?.let { if (app.clone) "clone" else "work" }
            is AppHit.Shortcut -> shortcut.profile?.let { if (shortcut.clone) "clone" else "work" }
            else -> null
        }

internal fun AppHit.actionWords(voice: Boolean = true): List<String> =
    when (this) {
        is AppHit.Linux ->
            listOfNotNull(
                "pin",
                when (removal) {
                    null -> null
                    is AppRemoval.Entry -> "remove"
                    is AppRemoval.Package, is AppRemoval.Program -> "uninstall"
                },
            )
        is AppHit.Owl -> listOfNotNull("pin", "edit", if (voice) "voice" else null, "share", "remove")
        is AppHit.Android -> listOfNotNull("pin", "info", if (app.system) null else "uninstall")
        is AppHit.Shortcut -> listOf("pin", "remove")
        is AppHit.Store -> listOf("pin")
    }

/** A word the app's menu doesn't offer does nothing: widgets call this through `appAction(...)`. */
internal fun AppHit.act(
    word: String,
    handlers: AppHandlers,
) {
    if (word !in actionWords()) return
    when (word) {
        "pin" -> handlers.pin(this)
        "info" -> (this as? AppHit.Android)?.let { handlers.info(it.app) }
        "uninstall" ->
            when (this) {
                is AppHit.Android -> handlers.uninstall(app)
                is AppHit.Linux -> removal?.let { handlers.uninstallLinux(app, it) }
                else -> {}
            }
        "remove" ->
            when (this) {
                is AppHit.Shortcut -> handlers.remove(shortcut)
                is AppHit.Owl -> handlers.removeOwl(spec)
                is AppHit.Linux -> removal?.let { handlers.uninstallLinux(app, it) }
                else -> {}
            }
        "edit" -> (this as? AppHit.Owl)?.let { handlers.edit(it.spec) }
        "voice" -> (this as? AppHit.Owl)?.let { handlers.voice(it.spec) }
        "share" -> (this as? AppHit.Owl)?.let { handlers.share(it.spec) }
    }
}

internal fun AppHit.icons(runtime: Runtime): Pair<ImageBitmap?, ImageBitmap?> =
    when (this) {
        is AppHit.Linux -> runtime.linuxApps.icons[app.id] to runtime.linuxApps.masks[app.id]
        is AppHit.Owl -> runtime.owlIcon(spec, mono = false) to runtime.owlIcon(spec, mono = true)
        is AppHit.Android -> runtime.androidApps.icons[app.key] to runtime.androidApps.masks[app.key]
        is AppHit.Shortcut -> runtime.androidApps.icons[shortcut.key] to runtime.androidApps.masks[shortcut.key]
        is AppHit.Store -> runtime.storeIcon(mono = false) to runtime.storeIcon(mono = true)
    }

internal val AppHit.opensAnimated: Boolean
    get() = LauncherStyle.appAnimation && (this is AppHit.Android || this is AppHit.Shortcut)

internal fun AppHit.open(runtime: Runtime) {
    if (this !is AppHit.Store) runtime.usage.record(key)
    when (this) {
        is AppHit.Linux -> runtime.launch(app)
        is AppHit.Android -> runtime.androidApps.open(app)
        is AppHit.Shortcut -> runtime.androidApps.open(shortcut)
        is AppHit.Owl -> runtime.openOwlApp(spec.file.name)
        is AppHit.Store -> runtime.openAppStore()
    }
}

internal fun appIconOf(
    runtime: Runtime,
    key: String,
    mono: Boolean,
): ImageBitmap? {
    val id = key.substringAfter(':')
    return when (key.substringBefore(':')) {
        "a", "s" -> (if (mono) runtime.androidApps.masks else runtime.androidApps.icons)[id]
        "l" -> (if (mono) runtime.linuxApps.masks else runtime.linuxApps.icons)[id]
        "o" -> runtime.widgets.apps().firstOrNull { it.file.name == id }?.let { runtime.owlIcon(it, mono) }
        else -> null
    }
}

val RecentStripHeight = 56.dp

internal fun panelWidgetExtent(cells: Pair<Int, Int>, vertical: Boolean, unit: Int, limit: Int): Int {
    val span = if (vertical) cells.first else cells.second
    return minOf(limit.toLong(), unit.toLong() * span.coerceAtLeast(1)).toInt()
}

private fun WidgetInstance.stripRoom(vertical: Boolean, limit: Int, fallback: Int, unit: Int): Int {
    val measured = if (vertical) stripWidth else stripHeight
    if (measured >= 0) return minOf(limit, measured)
    if (program.kind != OwlKind.Widget) return minOf(limit, fallback)
    return panelWidgetExtent(program.size ?: program.minSize, vertical, unit, limit)
}

internal data class HomeBarMetrics(
    val vertical: Boolean,
    val edge: Int,
    val gap: Int,
    val prompt: Int,
    val favorites: Int,
    val recent: Int,
    val fallback: Int,
    val summary: Int,
    val dockLimit: Int,
    val nowLimit: Int,
) {
    fun dockRoom(bars: HomeBars<WidgetInstance>): Int {
        val dock = bars.custom.dock
        return when {
            dock != null -> dock.stripRoom(vertical, dockLimit, fallback, fallback)
            bars.favorites == true -> favorites
            bars.recent -> if (recent >= 0) recent else fallback
            else -> 0
        }
    }

    fun nowRoom(bars: HomeBars<WidgetInstance>): Int {
        val now = bars.custom.now
        return when {
            now != null -> now.stripRoom(false, nowLimit, summary, fallback)
            bars.nativeNow == true -> summary
            else -> 0
        }
    }

    fun sideWidth(bars: HomeBars<WidgetInstance>) =
        dockRoom(bars) + homePromptSpace(bars.prompt, bars.dock, edge, if (bars.dock) gap else 0, prompt, 0)

    fun keepClear(system: GridPad, bars: HomeBars<WidgetInstance>, side: HomeSide?, measured: Int): GridPad {
        val width = if (side != null) sideWidth(bars) else 0
        val bottom = if (side != null) 0 else
            dockRoom(bars) + homePromptSpace(bars.prompt, bars.dock || bars.now, edge, gap, prompt, measured)
        return system.copy(
            left = system.left + if (side == HomeSide.Left) width else 0,
            right = system.right + if (side == HomeSide.Right) width else 0,
            bottom = system.bottom + nowRoom(bars) + bottom,
        )
    }
}

@Composable
internal fun homeBarMetrics(runtime: Runtime, vertical: Boolean) = with(LocalDensity.current) {
    HomeBarMetrics(
        vertical, EdgeGap.roundToPx(), HomeGap.roundToPx(), PromptBarHeight.roundToPx(), DockHeight.roundToPx(),
        if (vertical) runtime.widgets.stripWidthPx else runtime.widgets.stripHeightPx,
        RecentStripHeight.roundToPx(), STUDIO_NOW.dp.roundToPx(), stripMax(vertical).roundToPx(), (stripMax(false) / 2).roundToPx(),
    )
}

@Composable
internal fun HomeNowBar(runtime: Runtime, state: LauncherState, modifier: Modifier) {
    if (runtime.homeBars.custom.now == null) NowStrip(runtime, state, modifier)
    else RecentStrip(runtime, modifier, now = true)
}

@Composable
private fun stripMax(vertical: Boolean): Dp {
    val config = LocalConfiguration.current
    return if (vertical) (config.screenWidthDp / 4).dp else (config.screenHeightDp / 3).dp
}

@Composable
internal fun RecentStrip(
    runtime: Runtime,
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
    /** Compose's focus search doesn't find home's tiles from the strip. */
    home: FocusRequester? = null,
    side: HomeSide? = null,
    now: Boolean = false,
) {
    val widgets = runtime.widgets
    val custom = if (now) runtime.homeBars.custom.now else runtime.homeBars.custom.dock
    if (custom != null) DisposableEffect(custom) {
        custom.stripUsers++
        onDispose { custom.stripUsers-- }
    }
    val inst = custom ?: widgets.stripInstance()
    val turning = ((inst?.androidValue("strip") as? Obj)?.fields?.get("vertical") as? Bool)?.let { it.v != vertical } == true
    if (inst == null || turning) {
        val metrics = homeBarMetrics(runtime, vertical)
        val px = if (now) metrics.nowRoom(runtime.homeBars) else metrics.dockRoom(runtime.homeBars)
        val room = with(LocalDensity.current) { px.toDp() }
        Spacer(if (vertical) modifier.width(room) else modifier.height(room))
        return
    }
    val focusManager = LocalFocusManager.current
    val inside = remember { booleanArrayOf(false) }
    val (towardHome, direction) =
        when (side) {
            null -> Key.DirectionUp to FocusDirection.Up
            HomeSide.Left -> Key.DirectionRight to FocusDirection.Right
            HomeSide.Right -> Key.DirectionLeft to FocusDirection.Left
        }
    val keys =
        if (home == null) {
            Modifier
        } else {
            Modifier.onFocusChanged { inside[0] = it.hasFocus }.onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown || e.key != towardHome) return@onKeyEvent false
                if (!(focusManager.moveFocus(direction) && inside[0])) home.requestFocus()
                true
            }
        }
    key(inst, runtime.usage.settled) {
        val limit = if (now) stripMax(false) / 2 else stripMax(vertical)
        HomeStripContent(
            inst,
            vertical,
            limit,
            modifier
                .then(if (vertical) Modifier.fillMaxHeight() else Modifier.padding(horizontal = EdgeGap).fillMaxWidth())
                .then(if (vertical) Modifier.widthIn(max = limit) else Modifier.heightIn(max = limit))
                .clipToBounds()
                .onSizeChanged {
                    when {
                        custom == null -> widgets.stripMeasured(vertical, if (vertical) it.width else it.height)
                        vertical -> custom.stripWidth = it.width
                        else -> custom.stripHeight = it.height
                    }
                }
                .then(keys),
        )
    }
}

@Composable
private fun HomeStripContent(inst: WidgetInstance, vertical: Boolean, limit: Dp, modifier: Modifier) {
    val program = inst.program
    if (program.kind != OwlKind.Widget) {
        WidgetStrip(inst, vertical, modifier)
        return
    }
    val cells = program.size ?: program.minSize
    val extent = with(LocalDensity.current) {
        panelWidgetExtent(cells, vertical, RecentStripHeight.roundToPx(), limit.roundToPx()).toDp()
    }
    val sized = if (vertical) modifier.width(extent) else modifier.height(extent)
    val tap = program.onTap
    WidgetContent(inst, if (tap == null) sized else sized.clickable { tap.run(inst.root, emptyList()) }, cells)
}

internal fun stripPreviewAlignment(slot: PanelKind?, side: HomeSide?): Alignment = when {
    slot == null || slot == PanelKind.NOW || side == null -> Alignment.BottomCenter
    side == HomeSide.Left -> AbsoluteAlignment.CenterLeft
    else -> AbsoluteAlignment.CenterRight
}

@Composable
internal fun StripPreview(inst: WidgetInstance, slot: PanelKind?, side: HomeSide?) {
    val alignment = stripPreviewAlignment(slot, side)
    val vertical = alignment != Alignment.BottomCenter
    val limit = if (slot == PanelKind.NOW) stripMax(false) / 2 else stripMax(vertical)
    val prompt = with(LocalDensity.current) {
        homePromptSpace(LauncherStyle.style[Style.SHOW_HOME_PROMPT], true, EdgeGap.roundToPx(),
            HomeGap.roundToPx(), PromptBarHeight.roundToPx(), 0).toDp()
    }
    val inset = if (vertical) Modifier.padding(vertical = EdgeGap).absolutePadding(
        left = if (side == HomeSide.Left) prompt else 0.dp,
        right = if (side == HomeSide.Right) prompt else 0.dp,
    ) else Modifier.padding(bottom = prompt)
    Box(
        Modifier.fillMaxSize().background(Palette.background).safeDrawingPadding().then(inset),
        contentAlignment = alignment,
    ) {
        val bar = if (vertical) Modifier.fillMaxHeight().widthIn(max = limit)
            else Modifier.padding(horizontal = EdgeGap).fillMaxWidth().then(if (slot == null) Modifier else Modifier.heightIn(max = limit))
        HomeStripContent(inst, vertical, limit, if (inst.program.kind == OwlKind.Widget) bar.clipToBounds() else bar)
    }
}

internal fun familiarApps(
    runtime: Runtime,
    limit: Int,
): List<AppHit> = (recentApps(runtime, limit) + allApps(runtime)).distinctBy { it.key }.take(limit)

internal fun recentApps(
    runtime: Runtime,
    limit: Int,
): List<AppHit> {
    val android = runtime.androidApps
    val owl by lazy { runtime.widgets.apps() }
    return runtime.usage.recent
        .asSequence()
        .mapNotNull { key ->
            val id = key.substringAfter(':')
            when (key.substringBefore(':')) {
                "a" -> android.byKey[id]?.let(AppHit::Android)
                "s" -> android.shortcuts.lastOrNull { it.key == id }?.let(AppHit::Shortcut)
                "l" -> runtime.linuxApps.apps.lastOrNull { it.id == id }?.let { AppHit.Linux(it, runtime.linuxApps.removals[id]) }
                "o" -> owl.lastOrNull { it.file.name == id }?.let(AppHit::Owl)
                else -> null
            }
        }.take(limit)
        .toList()
}

@Composable
internal fun rememberDrawerPull(
    state: LauncherState,
    onScrollDown: () -> Unit,
): NestedScrollConnection {
    val screenHeight = with(LocalDensity.current) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    return remember(state, screenHeight) {
        var keyboardDismissed = false
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput || available.y >= 0f || state.drawer.value >= 1f) return Offset.Zero
                state.dragBy(-available.y / screenHeight)
                return Offset(0f, available.y)
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput && consumed.y != 0f && !keyboardDismissed) {
                    keyboardDismissed = true
                    onScrollDown()
                }
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                state.dragBy(-available.y / screenHeight)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                keyboardDismissed = false
                if (state.drawer.value >= 1f) return Velocity.Zero
                state.settle(available.y)
                return available
            }
        }
    }
}

@Composable
internal fun SearchField(
    query: String,
    onChange: (String) -> Unit,
    onGo: () -> Unit,
    placeholder: String,
) {
    val style = Mono.copy(fontSize = TextSize.Item)
    BasicTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        textStyle = style,
        cursorBrush = SolidColor(Palette.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        modifier =
            Modifier
                .leavesUpDown()
                .fillMaxWidth()
                .clip(LauncherStyle.shape(24.dp))
                .background(Palette.surface)
                .padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        decorationBox = { inner ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).padding(end = 10.dp)) {
                    if (query.isEmpty()) BasicText(placeholder, style = style.copy(color = Palette.muted))
                    inner()
                }
                if (query.isNotEmpty()) ClearTextButton { onChange("") }
            }
        },
    )
}

@Composable
internal fun SettingsButton(
    runtime: Runtime,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(44.dp)
            .clip(LauncherStyle.shape(22.dp))
            .background(Palette.surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(Icons.Gear, stringResource(R.string.home_settings), Modifier.size(22.dp), colorFilter = ColorFilter.tint(Palette.accent))
        if ((runtime.updates.pending?.count ?: 0) > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(8.dp)
                    .background(Palette.red, CircleShape),
            )
        }
    }
}
