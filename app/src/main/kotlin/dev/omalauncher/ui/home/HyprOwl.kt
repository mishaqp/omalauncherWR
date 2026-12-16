package dev.omalauncher.ui.home

import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.omalauncher.Runtime
import dev.omalauncher.ui.LocalScreenShape
import dev.omalauncher.ui.ScreenShape
import dev.omalauncher.widgets.HyprLayout
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TileSpec
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.lang.text
import dev.omalauncher.widgets.render.LocalHomeCovered
import dev.omalauncher.widgets.render.LocalInputFocus
import dev.omalauncher.widgets.render.LocalMenuOpened
import dev.omalauncher.widgets.render.LocalOwlWindow
import dev.omalauncher.widgets.render.WidgetContent
import dev.omalauncher.widgets.render.WidgetScreen
import dev.omalauncher.widgets.runtime.WidgetInstance

private fun WidgetEngine.owlSpec(tile: TileSpec): WidgetSpec? {
    val kind = when (tile.content) {
        TileContent.Owl -> OwlKind.Widget
        TileContent.OwlApp -> OwlKind.App
        else -> return null
    }
    return specs.firstOrNull { it.file.name == tile.value && it.kind == kind }
}

private fun WidgetEngine.screenOpen(tile: TileSpec) =
    tile.content == TileContent.OwlApp || hyprScreens[tile.value] == tile.uid

internal fun hyprFocusedOwl(runtime: Runtime, scene: HyprLayout): WidgetInstance? {
    val slot = scene.focus ?: return null
    val tile = scene.tiles[slot] ?: return null
    val engine = runtime.widgets
    val spec = engine.owlSpec(tile) ?: return null
    if (!engine.hostsOwl(tile.value, tile)) return null
    return engine.instance(spec)
}

internal fun hyprOwlTyping(runtime: Runtime, scene: HyprLayout) =
    runtime.terminals.typing && hyprFocusedOwl(runtime, scene)?.let(runtime.terminals::typingIn) == true

internal fun hyprOwlTitle(runtime: Runtime, tile: TileSpec): String? {
    val engine = runtime.widgets
    val spec = engine.owlSpec(tile) ?: return null
    if (!engine.screenOpen(tile) || !engine.hostsOwl(tile.value, tile)) return spec.name
    val instance = engine.instance(spec) ?: return spec.name
    val title = instance.program.screenTitle?.let { instance.eval(it, instance.root, "title").text() }
    return title?.takeIf { it.isNotBlank() } ?: spec.name
}

internal fun hyprOwlBack(runtime: Runtime, tile: TileSpec): (() -> Unit)? {
    val engine = runtime.widgets
    val spec = engine.owlSpec(tile) ?: return null
    if (!engine.screenOpen(tile) || !engine.hostsOwl(tile.value, tile)) return null
    val instance = engine.instance(spec) ?: return null
    if (tile.content == TileContent.OwlApp && !instance.canGoUp()) return null
    return {
        if (engine.hostsOwl(tile.value, tile) && !instance.goUp() && engine.hyprScreens[tile.value] == tile.uid) {
            engine.hyprScreens.remove(tile.value)
        }
    }
}

private fun WidgetEngine.closeOwl(tile: TileSpec) {
    val scene = hyprLayout(activePage) ?: return
    val slot = scene.order.firstOrNull { scene.tiles[it]?.uid == tile.uid } ?: return
    if (hostsOwl(tile.value, tile)) saveHyprland(scene.closeTile(slot))
}

@Composable
internal fun HyprOwl(runtime: Runtime, tile: TileSpec, active: Boolean, interactive: Boolean, focused: Boolean, modifier: Modifier) {
    val engine = runtime.widgets
    val name = tile.value
    val spec = engine.owlSpec(tile) ?: return MissingContent(modifier)
    val instance = engine.instance(spec) ?: return MissingContent(modifier)
    if (!engine.missing[name].isNullOrEmpty()) return MissingContent(modifier)
    if (!engine.hostsOwl(name, tile)) return Box(modifier)
    if (active) DisposableEffect(engine, tile.uid) {
        engine.owlMounted(tile.uid, true)
        onDispose { engine.owlMounted(tile.uid, false) }
    }
    val app = spec.kind == OwlKind.App
    val screen = engine.screenOpen(tile)
    val terminals = runtime.terminals
    fun release() {
        if (terminals.typingIn(instance)) terminals.deactivate()
    }
    DisposableEffect(instance, screen) { onDispose { release() } }
    LaunchedEffect(focused, instance) { if (!focused) release() }
    if (app) {
        LaunchedEffect(engine, tile.uid) {
            engine.hyprAppCloses.collect { if (it == tile.uid) engine.closeOwl(tile) }
        }
    }
    val back = if (focused && screen) hyprOwlBack(runtime, tile) else null
    BackHandler(enabled = focused && screen && !terminals.typing &&
        (back != null || app && engine.hyprLayout(engine.activePage)?.zoom == null)) {
        if (back != null) back() else engine.closeOwl(tile)
    }
    val style = engine.hyprLayout(engine.activePage)?.style
    val radius = with(LocalDensity.current) {
        if (style?.decorated == true) (style.radius - style.padding).coerceAtLeast(0).dp.toPx() else 0f
    }
    val shape = remember(radius) {
        if (radius == 0f) ScreenShape.None else ScreenShape(0, 0, Surface.ROTATION_0, List(4) { radius }, null)
    }
    val covered = LocalHomeCovered.current
    val tag = if (app) "hypr_content_owlapp" else "hypr_content_owl"
    val owner = remember(instance, tile.uid) { Any() }
    DisposableEffect(instance, owner) {
        instance.mountTile(owner)
        onDispose { instance.unmountTile(owner) }
    }
    CompositionLocalProvider(
        LocalOwlWindow provides owner,
        LocalScreenShape provides shape,
        LocalInputFocus provides (focused && screen),
        LocalMenuOpened provides { release() },
    ) {
        key(instance, screen) {
            if (screen) {
                SideEffect {
                    instance.setScreenTop(0.0)
                    instance.setScreenInset(0.0)
                    instance.setScreenSides(0.0, 0.0)
                }
                WidgetScreen(instance, modifier.testTag(tag), covered)
            } else {
                val cells = engine.layout.cell(name)?.let { it.w to it.h } ?: spec.size
                val enabled by rememberUpdatedState(interactive)
                WidgetContent(instance, modifier.testTag(tag).pointerInput(spec) {
                    detectTapGestures(onTap = { if (enabled) engine.tap(spec) })
                }, cells)
            }
        }
    }
}
