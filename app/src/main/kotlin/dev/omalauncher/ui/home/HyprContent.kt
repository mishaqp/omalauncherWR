package dev.omalauncher.ui.home

import android.content.ComponentName
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.omalauncher.InstantActivity
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.apps.androidAppKey
import dev.omalauncher.eta.EtaChatActivity
import dev.omalauncher.eta.EtaEntryOrigin
import dev.omalauncher.eta.EtaLaunchContext
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.widgets.Folder
import dev.omalauncher.widgets.Shortcut
import dev.omalauncher.widgets.TileContent
import dev.omalauncher.widgets.TileSpec
import dev.omalauncher.widgets.WidgetSpec
import dev.omalauncher.widgets.lang.OwlKind
import dev.omalauncher.widgets.render.BrowserView
import dev.omalauncher.widgets.render.EmbeddedBrowser
import java.util.UUID

internal fun hyprOwlChoices(runtime: Runtime): List<WidgetSpec> {
    val engine = runtime.widgets
    val used = engine.layout.desks().values.flatMap { desk -> desk.order.map(desk::spec) }
        .filter { it.content == TileContent.Owl }.mapTo(HashSet()) { it.value }
    return engine.specs.filter {
        it.kind == OwlKind.Widget && it.file.name !in used &&
            engine.instance(it) != null && engine.missing[it.file.name].isNullOrEmpty()
    }
}

internal fun hyprFolders(runtime: Runtime) = runtime.widgets.shortcuts.onGrid().filterIsInstance<Folder>()

private fun Runtime.deskApp(value: String): Shortcut? {
    val component = ComponentName.unflattenFromString(value) ?: return null
    val app = androidApps.byKey[androidAppKey(component, null)] ?: return null
    return Shortcut(app.key, widgets.activePage, app.label, app.component)
}

@Composable
internal fun HyprContent(
    runtime: Runtime,
    state: LauncherState,
    spec: TileSpec,
    active: Boolean,
    focused: Boolean,
    modifier: Modifier,
) {
    val input = active && !state.homeCovered && state.windowMenuId == null && !state.homeMenuOpen && !state.homeMoving()
    key(spec.uid, spec.content, spec.value) {
        when (spec.content) {
            TileContent.Agent -> AgentActions(runtime, input, modifier.testTag("hypr_content_agent"))
            TileContent.Web -> WebWindow(runtime, spec.value, input && focused, modifier.testTag("hypr_content_web"))
            TileContent.Owl, TileContent.OwlApp -> HyprOwl(runtime, spec, active, input, input && focused, modifier)
            TileContent.Shortcut -> {
                val shortcut = runtime.widgets.shortcuts.items.firstOrNull { it.key == spec.value } ?: runtime.deskApp(spec.value)
                if (shortcut == null) MissingContent(modifier)
                else AppButton(runtime, shortcut, input, modifier.testTag("hypr_content_shortcut"))
            }
            TileContent.Folder -> {
                val apps = if (spec.value.startsWith("folder:")) {
                    hyprFolders(runtime).firstOrNull { it.key == spec.value }?.apps.orEmpty()
                } else hyprFolderComponents(spec.value).mapNotNull { runtime.deskApp(it) }
                if (apps.isEmpty()) MissingContent(modifier)
                else BoxWithConstraints(modifier.testTag("hypr_content_folder")) {
                    val cols = ((maxWidth + 2.dp) / 62.dp).toInt().coerceIn(1, apps.size)
                    val rows = ((apps.size + cols - 1) / cols).coerceAtMost((maxHeight / 54.dp).toInt().coerceAtLeast(1))
                    val height = ((maxHeight - 4.dp) / rows).coerceIn(44.dp, 82.dp)
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(cols),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(vertical = 2.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        items(apps) { app -> AppButton(runtime, app, input, Modifier.height(height), folderItem = true) }
                    }
                }
            }
            else -> Unit
        }
    }
}

@Composable
internal fun MissingContent(modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        BasicText(stringResource(R.string.editor_not_found), style = TextStyle(
            color = LocalWindowInk.current.muted, fontFamily = FontFamily.Monospace, fontSize = 14.sp,
        ))
    }
}

@Composable
private fun AppButton(runtime: Runtime, app: Shortcut, active: Boolean, modifier: Modifier, folderItem: Boolean = false) {
    val enabled by rememberUpdatedState(active)
    ShortcutTile(
        app, runtime.shortcutLabel(app), runtime.shortcutIcon(app, LauncherStyle.monochromeIcons), false, modifier,
        onTap = { if (enabled) runtime.open(app) },
        paused = runtime.androidApps.paused(app.profile),
        clone = runtime.androidApps.cloned(app.profile),
        dot = runtime.hasDot(app),
        framed = false,
        visible = enabled,
        folderItem = folderItem,
    )
}

@Composable
private fun WebWindow(runtime: Runtime, value: String, focused: Boolean, modifier: Modifier) {
    val url = remember(value) { hyprWebUrl(value) } ?: return MissingContent(modifier)
    val tiles = runtime.terminals
    val browser = remember(url, tiles) { EmbeddedBrowser(tiles, url, js = false, zoom = 1.0) }
    DisposableEffect(browser) {
        onDispose { browser.close() }
    }
    LaunchedEffect(focused) {
        if (!focused && tiles.browser === browser) tiles.deactivate()
    }
    BrowserView(browser, modifier)
    BackHandler(enabled = focused && browser.canGoBack) { browser.back() }
}

@Composable
private fun AgentActions(runtime: Runtime, active: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalArrangement = Arrangement.Center) {
        ContentAction(WindowIcon.Agent, stringResource(R.string.eta_chat_title), "hypr_chat", active) {
            runtime.openAiChat(EtaEntryOrigin.Home)
        }
        ContentAction(WindowIcon.Add, stringResource(R.string.eta_chat_new), "hypr_chat_new", active) {
            val entry = EtaLaunchContext(EtaEntryOrigin.Home, null, runtime.widgets.layout.screen.key, runtime.widgets.activePage)
            InstantActivity.startInstantly(context, EtaChatActivity.intent(context, entry, UUID.randomUUID().toString()))
        }
    }
}

@Composable
private fun ContentAction(icon: WindowIcon, title: String, tag: String, enabled: Boolean, click: () -> Unit) {
    val ink = LocalWindowInk.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 46.dp).testTag(tag).clickable(enabled, role = Role.Button, onClick = click)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        WindowGlyph(icon, if (enabled) ink.accent else ink.muted)
        BasicText(title, style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = if (enabled) ink.text else ink.muted),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun HyprFolderPicker(runtime: Runtime, done: (String) -> Unit) {
    val folders = hyprFolders(runtime)
    var creating by remember { mutableStateOf(folders.isEmpty()) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    if (!creating && folders.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            ContentAction(WindowIcon.Add, stringResource(R.string.files_new_folder), "hypr_folder_new", true) { creating = true }
            for (folder in folders) {
                val label = folder.name ?: folder.apps.take(3).joinToString(", ") { runtime.shortcutLabel(it) }
                ContentAction(WindowIcon.Files, label, "hypr_folder_${folder.key}", true) { done(folder.key) }
            }
        }
        return
    }
    val ink = LocalWindowInk.current
    Column(Modifier.fillMaxWidth().heightIn(max = 475.dp)) {
        ContentAction(WindowIcon.Check, stringResource(R.string.files_new_folder) + " · ${selected.size}/$HYPR_FOLDER_LIMIT",
            "hypr_folder_done", selected.size >= 2) { done(selected.joinToString(",")) }
        Spacer(Modifier.fillMaxWidth().height(1.dp).background(ink.line))
        AndroidPicker(runtime, false, query, { query = it }, selected) {
            val value = it.app.component.flattenToString()
            if (value in selected) selected -= value
            else if (selected.size < HYPR_FOLDER_LIMIT && selected.sumOf { key -> key.length + 1 } + value.length <= 8192) {
                selected += value
            }
        }
    }
}
