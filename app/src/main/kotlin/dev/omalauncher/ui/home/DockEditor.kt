package dev.omalauncher.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.LauncherStyle
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.PanelSearchField
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.settings.DockAppearanceOption
import dev.omalauncher.ui.settings.SwitchRow
import java.io.IOException
import kotlinx.coroutines.launch

private data class DockPick(val newFolder: String? = null, val replace: String? = null)

private class DockDraft(val base: DockRecord) {
    var layout by mutableStateOf(base.current)
    var folderIndex by mutableStateOf<Int?>(null)
    val folder get() = folderIndex?.let { layout.items.getOrNull(it) }
    val changed get() = layout != base.current
    var picker by mutableStateOf<DockPick?>(null)
    var moving by mutableStateOf<String?>(null)
    var naming by mutableStateOf(false)
    var removeFolder by mutableStateOf<Int?>(null)
    var discard by mutableStateOf(false)
    var conflict by mutableStateOf(false)
    var error by mutableStateOf<Int?>(null)

    fun edit(next: DockLayout) {
        layout = next
        error = null
    }

    fun transfer(key: String, from: DockLayout, destination: Int?) {
        if (moving != key) return
        moving = null
        val next = if (layout === from) layout.transfer(key, destination) else layout
        if (next === layout) {
            error = R.string.dock_failed
            return
        }
        if (folder?.keys?.size == 1) folderIndex = null
        edit(next)
    }

    fun pick(key: String) {
        val request = picker ?: return
        picker = null
        val index = folderIndex
        val old = request.replace
        if (key == old) return
        if (key in layout) {
            error = R.string.dock_duplicate
            return
        }
        val next = when {
            old != null -> layout.copy(items = layout.items.map { item ->
                if (old in item.keys) item.copy(keys = item.keys.map { if (it == old) key else it }) else item
            })
            index != null -> layout.addToFolder(index, key)
            request.newFolder != null -> layout.addFolder(request.newFolder, key)
            else -> layout.add(key)
        }
        if (next == layout) {
            error = R.string.dock_failed
            return
        }
        edit(if (layout.items.isEmpty()) next.copy(enabled = true) else next)
        if (request.newFolder != null) folderIndex = next.items.lastIndex
    }
}

@Composable
internal fun DockEditor(runtime: Runtime, state: LauncherState) {
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<DockDraft?>(null) }
    var busy by remember { mutableStateOf(true) }
    suspend fun load() {
        val before = runtime.dockRecord
        try {
            val record = runtime.dock.load()
            if (runtime.dockRecord === before) runtime.dockRecord = record
            draft = DockDraft(record)
        } catch (_: IOException) {
            draft?.error = R.string.dock_failed
        } finally {
            busy = false
        }
    }
    LaunchedEffect(runtime) { load() }
    fun reload() {
        if (busy) return
        busy = true
        scope.launch { load() }
    }
    fun close() {
        state.editingDock = false
    }
    val current = draft
    fun back() {
        when {
            busy -> Unit
            current == null -> close()
            current.picker != null -> current.picker = null
            current.folderIndex != null -> {
                current.folderIndex = null
                current.error = null
            }
            current.changed -> current.discard = true
            else -> close()
        }
    }
    BackHandler { back() }
    if (busy || current == null) {
        OverlayPanel(stringResource(R.string.dock_title), ::back, contentWidth = ReadingWidth, onBack = null) {
            if (busy) {
                BasicText(stringResource(R.string.pages_loading), style = Mono.copy(color = Palette.muted))
            } else {
                BasicText(stringResource(R.string.dock_failed), style = Mono.copy(color = Palette.red))
                BracketAction(stringResource(R.string.home_retry), Palette.accent, onClick = ::reload)
            }
        }
        return
    }
    DockPanel(runtime, current, ::back) {
        if (!busy) {
            busy = true
            val snapshot = current.layout
            scope.launch {
                try {
                    runtime.dockRecord = runtime.dock.save(current.base, snapshot)
                    close()
                } catch (_: DockConflict) {
                    current.conflict = true
                } catch (_: IOException) {
                    current.error = R.string.dock_failed
                } finally {
                    busy = false
                }
            }
        }
    }
    if (current.picker != null) StudioAppPicker(runtime, current::pick) { current.picker = null }
    current.moving?.let { DockMoveDialog(runtime, current, it) }
    if (current.naming) DockNameDialog(current)
    if (current.discard) ConfirmDialog(
        stringResource(R.string.studio_discard), stringResource(R.string.editor_save_confirm_message),
        stringResource(R.string.studio_discard_action), { current.discard = false }, onConfirm = ::close,
    )
    if (current.conflict) ConfirmDialog(
        stringResource(R.string.dock_title), stringResource(R.string.dock_conflict),
        stringResource(R.string.dock_reload), { current.conflict = false },
    ) {
        current.conflict = false
        reload()
    }
    current.removeFolder?.let { index ->
        val folder = current.layout.items[index]
        ConfirmDialog(
            stringResource(R.string.pages_remove_named, folder.title),
            pluralStringResource(R.plurals.files_items, folder.keys.size, folder.keys.size),
            stringResource(R.string.home_remove), { current.removeFolder = null },
        ) {
            current.removeFolder = null
            current.folderIndex = null
            current.edit(current.layout.remove(index))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DockPanel(runtime: Runtime, draft: DockDraft, back: () -> Unit, save: () -> Unit) {
    val layout = draft.layout
    val folder = draft.folder
    val parent = draft.folderIndex
    val title = folder?.title ?: stringResource(R.string.dock_title)
    val count = folder?.keys?.size ?: layout.items.size
    val limit = if (folder == null) MAX_DOCK_ITEMS else MAX_FOLDER_APPS
    val hasFolders = layout.items.any { it.folder }
    OverlayPanel(
        if (draft.changed) stringResource(R.string.editor_title_unsaved, title) else title,
        back,
        actions = { if (draft.changed) BracketAction(stringResource(R.string.editor_save), Palette.accent, onClick = save) },
        contentWidth = ReadingWidth, onBack = back.takeIf { parent != null }, scrollsUnderBars = true,
    ) {
        draft.error?.let {
            BasicText(stringResource(it), Modifier.padding(vertical = 6.dp), style = Mono.copy(color = Palette.red))
        }
        key(parent) {
            LazyColumn(
                Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = LocalPanelScrollEnd.current,
            ) {
                if (parent == null) item {
                    SwitchRow(
                        stringResource(R.string.dock_show), stringResource(R.string.dock_hint), layout.enabled,
                        { draft.edit(layout.copy(enabled = true)) }, { draft.edit(layout.copy(enabled = false)) },
                    )
                }
                if (parent == null && !draft.changed) item { DockAppearanceOption(runtime) }
                item {
                    FlowRow(Modifier.fillMaxWidth()) {
                        BasicText("$count/$limit", Modifier.padding(vertical = 6.dp), style = Mono.copy(color = Palette.muted))
                        if (count < limit) BracketAction(stringResource(R.string.studio_add), Palette.accent) {
                            draft.picker = DockPick()
                        }
                        if (folder != null || count < limit) BracketAction(
                            stringResource(if (folder == null) R.string.dock_new_folder else R.string.files_rename), Palette.accent,
                        ) { draft.naming = true }
                    }
                }
                if (folder != null) item { DockQuickHint(runtime, folder) }
                items(count) { i ->
                    val entry = if (folder == null) layout.items[i] else DockItem("", listOf(folder.keys[i]))
                    DockEntryRow(
                        runtime, entry, i, count,
                        open = {
                            draft.error = null
                            if (entry.folder) draft.folderIndex = i else draft.picker = DockPick(replace = entry.keys.first())
                        },
                        move = { to ->
                            draft.edit(if (parent == null) layout.move(i, to) else layout.moveInFolder(parent, i, to))
                        },
                        transfer = if (entry.folder || !hasFolders) null else ({ draft.moving = entry.keys.first() }),
                        remove = {
                            when {
                                entry.folder -> draft.removeFolder = i
                                parent == null -> draft.edit(layout.remove(i))
                                count == 1 -> draft.removeFolder = parent
                                else -> draft.edit(layout.removeFromFolder(parent, i))
                            }
                        },
                    )
                }
                if (parent == null) draft.base.previous?.let { previous ->
                    if (layout != previous) item {
                        BracketAction(stringResource(R.string.studio_restore), Palette.accent) { draft.edit(previous) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockEntryRow(
    runtime: Runtime, entry: DockItem, index: Int, count: Int, open: () -> Unit, move: (Int) -> Unit,
    transfer: (() -> Unit)?, remove: () -> Unit,
) {
    val app = if (entry.folder) null else studioApp(runtime, entry.keys.first())
    val label = when {
        entry.folder -> entry.title
        app != null -> app.spoken
        else -> stringResource(R.string.studio_missing)
    }
    ActionsRow(Modifier.card(padding = 4.dp), actions = {
        if (transfer != null) Image(
            Icons.Folder, stringResource(R.string.dock_move_to),
            Modifier.size(48.dp).clip(LauncherStyle.shape(16.dp))
                .clickable(role = Role.Button, onClick = transfer).padding(13.dp),
            colorFilter = ColorFilter.tint(Palette.accent),
        )
        for (delta in listOf(-1, 1)) {
            val enabled = index + delta in 0 until count
            Image(
                Icons.Chevron, stringResource(if (delta < 0) R.string.dock_earlier else R.string.dock_later),
                Modifier.size(48.dp).clip(LauncherStyle.shape(16.dp))
                    .clickable(enabled = enabled, role = Role.Button) { move(index + delta) }
                    .padding(14.dp).rotate(if (delta < 0) 0f else 180f),
                colorFilter = ColorFilter.tint(if (enabled) Palette.foreground else Palette.muted.copy(alpha = .35f)),
            )
        }
        Image(
            Icons.Close, stringResource(R.string.home_remove),
            Modifier.size(48.dp).clip(LauncherStyle.shape(16.dp)).clickable(role = Role.Button, onClick = remove).padding(14.dp),
            colorFilter = ColorFilter.tint(Palette.red),
        )
    }) {
        Row(
            Modifier.widthIn(min = 150.dp).clip(LauncherStyle.shape(12.dp))
                .clickable(onClickLabel = stringResource(if (entry.folder) R.string.store_open else R.string.style_replace), onClick = open)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (entry.folder) {
                Image(Icons.Folder, null, Modifier.size(36.dp), colorFilter = ColorFilter.tint(Palette.accent))
            } else if (app != null) StudioAppIcon(runtime, app, 36.dp, LauncherStyle.monochromeIcons)
            Column(Modifier.weight(1f)) {
                BasicText(label, style = Mono.copy(fontSize = TextSize.Item), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = when {
                    entry.folder -> pluralStringResource(R.plurals.files_items, entry.keys.size, entry.keys.size)
                    app == null -> entry.keys.first().substringAfter(':')
                    else -> stringResource(R.string.style_replace)
                }
                BasicText(detail, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun DockMoveDialog(runtime: Runtime, draft: DockDraft, key: String) {
    val layout = remember(key) { draft.layout }
    val parent = draft.folderIndex
    val close = { draft.moving = null }
    DialogFrame(close) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(stringResource(R.string.dock_move_to), style = Mono.copy(fontSize = TextSize.Title))
            BasicText(studioApp(runtime, key)?.spoken ?: key.substringAfter(':'), style = Mono.copy(color = Palette.muted))
            if (parent != null) {
                val space = layout.items.size < MAX_DOCK_ITEMS || layout.items.getOrNull(parent)?.keys?.size == 1
                DockDestination(stringResource(R.string.dock_move_root), space) { draft.transfer(key, layout, null) }
            }
            layout.items.forEachIndexed { index, item ->
                if (item.folder && index != parent) {
                    DockDestination("${index + 1}. ${item.title}", item.keys.size < MAX_FOLDER_APPS) {
                        draft.transfer(key, layout, index)
                    }
                }
            }
            BracketAction(stringResource(R.string.files_cancel), Palette.muted, Modifier.align(Alignment.End), onClick = close)
        }
    }
}

@Composable
private fun DockDestination(title: String, available: Boolean, choose: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(LauncherStyle.shape(12.dp))
            .clickable(enabled = available, role = Role.Button, onClick = choose).heightIn(min = 48.dp).padding(8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        BasicText(title, style = Mono.copy(color = if (available) Palette.accent else Palette.muted, fontSize = TextSize.Item))
        if (!available) BasicText(stringResource(R.string.dock_full), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DockNameDialog(draft: DockDraft) {
    val parent = draft.folderIndex
    var name by remember { mutableStateOf(draft.folder?.title.orEmpty()) }
    fun confirm() {
        val title = name.trim()
        if (title.isBlank()) return
        draft.naming = false
        if (parent == null) draft.picker = DockPick(newFolder = title)
        else draft.edit(draft.layout.rename(parent, title))
    }
    DialogFrame({ draft.naming = false }) {
        BasicText(stringResource(R.string.dock_name), style = Mono.copy(fontSize = TextSize.Title))
        PanelSearchField(name, { if (it.length <= MAX_DOCK_TITLE && it.none(Char::isISOControl)) name = it },
            stringResource(R.string.dock_name), onSearch = ::confirm)
        BasicText("${name.length}/$MAX_DOCK_TITLE", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            BracketAction(stringResource(R.string.files_cancel), Palette.muted) { draft.naming = false }
            BracketAction(stringResource(if (parent == null) R.string.studio_pick else R.string.files_rename), Palette.accent, onClick = ::confirm)
        }
    }
}
