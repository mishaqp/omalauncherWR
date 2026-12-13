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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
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
    var naming by mutableStateOf(false)
    var removeFolder by mutableStateOf<Int?>(null)
    var discard by mutableStateOf(false)
    var conflict by mutableStateOf(false)
    var error by mutableStateOf<Int?>(null)

    fun edit(next: DockLayout) {
        layout = next
        error = null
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
    runtime: Runtime, entry: DockItem, index: Int, count: Int, open: () -> Unit, move: (Int) -> Unit, remove: () -> Unit,
) {
    val app = if (entry.folder) null else studioApp(runtime, entry.keys.first())
    val label = when {
        entry.folder -> entry.title
        app != null -> app.spoken
        else -> stringResource(R.string.studio_missing)
    }
    Row(Modifier.card(padding = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clip(LauncherStyle.shape(12.dp))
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
