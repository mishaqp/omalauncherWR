package dev.omalauncher.ui.home

import android.content.ComponentName
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.theme.IconOptions
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.widgets.app

internal fun studioAndroidTarget(id: String): Pair<String, Long?>? {
    val component = id.substringBefore('@')
    val slash = component.indexOf('/')
    if (slash <= 0 || slash == component.lastIndex || slash != component.lastIndexOf('/') || '#' in component) return null
    if (component == id) return component to null
    val serial = id.substringAfter('@')
    val profile = serial.toLongOrNull()?.takeIf { it >= 0 && it.toString() == serial } ?: return null
    return component to profile
}

internal fun Runtime.resolveStudioApp(key: String): AppHit? {
    val id = key.substringAfter(':', "")
    if (id.isEmpty()) return null
    return when (key.substringBefore(':')) {
        "a" -> {
            androidApps.byKey[id]?.let { return AppHit.Android(it) }
            val (name, profile) = studioAndroidTarget(id) ?: return null
            val component = ComponentName.unflattenFromString(name) ?: return null
            androidApps.pinned(component, profile)?.let(AppHit::Android)
        }
        "s" -> androidApps.shortcuts.firstOrNull { it.key == id }?.let(AppHit::Shortcut)
        "l" -> linuxApps.apps.firstOrNull { it.id == id }?.let { AppHit.Linux(it, linuxApps.removals[id]) }
        "o" -> widgets.specs.app(id)?.takeIf { it.program != null && !widgets.waitsForLinux(it) }?.let(AppHit::Owl)
        else -> null
    }
}

@Composable
internal fun studioApp(runtime: Runtime, key: String): AppHit? {
    val hit by remember(runtime, key) { derivedStateOf { runtime.resolveStudioApp(key) } }
    return hit
}

@Composable
internal fun StudioAppIcon(
    runtime: Runtime,
    app: AppHit,
    size: Dp,
    mono: Boolean,
    modifier: Modifier = Modifier,
    styled: Boolean = true,
    options: IconOptions? = null,
    showDot: Boolean = true,
) {
    val icon = if (app is AppHit.Owl) runtime.owlIcon(app.spec, mono) else appIconOf(runtime, app.key, mono)
    Box(
        modifier.size(size).alpha(if (app.paused(runtime)) PausedAlpha else 1f).notificationDot(showDot && app.hasDot)
            .then(if (options == null) Modifier else Modifier.iconBacking(size, options)),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            ShortcutImage(icon, mono, styled)
        } else {
            BasicText(
                initials(app.label), Modifier.clearAndSetSemantics {},
                style = Mono.copy(color = Palette.accent, fontSize = (size.value * 0.4f).sp), maxLines = 1,
            )
        }
    }
}

private val AppHit.sourceName: String
    get() = when (this) {
        is AppHit.Android -> app.component.packageName
        is AppHit.Shortcut -> shortcut.ref.packageName
        is AppHit.Owl -> spec.file.name
        is AppHit.Linux -> app.id
        is AppHit.Store -> key
    }

internal fun studioSearch(apps: List<AppHit>, query: String): List<AppHit> {
    val term = query.trim()
    if (term.isEmpty()) return apps
    return apps.filter { it.spoken.contains(term, true) || it.alias?.contains(term, true) == true || it.sourceName.contains(term, true) }
}

@Composable
internal fun StudioAppPicker(runtime: Runtime, onPick: (String) -> Unit, onDismiss: () -> Unit) =
    StudioAppPicker(runtime, onlyAndroid = false, onPick = onPick, onDismiss = onDismiss)

@Composable
internal fun StudioAppPicker(runtime: Runtime, onlyAndroid: Boolean, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    var query by rememberSaveable { mutableStateOf("") }
    val apps by remember(runtime, onlyAndroid) {
        derivedStateOf {
            val available = if (onlyAndroid) runtime.androidApps.apps.map { AppHit.Android(it) } else allApps(runtime)
            available.distinctBy { it.key }.sortedBy { it.label.lowercase() }
        }
    }
    val matches = remember(apps, query) { studioSearch(apps, query) }
    val close = {
        keyboard?.hide()
        onDismiss()
    }
    val pick = { app: AppHit ->
        keyboard?.hide()
        onPick(app.key)
    }
    BackHandler(onBack = close)
    OverlayPanel(stringResource(R.string.studio_pick), close, contentWidth = ReadingWidth, onBack = null, scrollsUnderBars = true) {
        SearchField(query, { query = it }, onGo = {
            if (matches.size == 1) pick(matches.single()) else keyboard?.hide()
        }, placeholder = stringResource(R.string.files_search))
        Spacer(Modifier.height(8.dp))
        if (matches.isEmpty()) {
            BasicText(stringResource(R.string.studio_no_results), Modifier.padding(12.dp), style = Mono.copy(color = Palette.muted))
        }
        key(query) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = LocalPanelScrollEnd.current) {
                items(matches, key = { it.key }) { app ->
                    Row(
                        Modifier.fillMaxWidth().clip(LauncherStyle.shape(12.dp)).clickable { pick(app) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StudioAppIcon(runtime, app, 40.dp, LauncherStyle.monochromeIcons, styled = !onlyAndroid)
                        Column(Modifier.weight(1f)) {
                            BasicText(app.spoken, style = Mono.copy(fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicText(
                                app.sourceName, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
