package dev.omalauncher.ui.home

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.omalauncher.FilesActivity
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.GuestEntry
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.storage.PhoneStorage
import dev.omalauncher.ui.files.FilesFs
import dev.omalauncher.ui.files.PhoneSources
import dev.omalauncher.ui.files.isText
import dev.omalauncher.ui.files.openFileUri
import dev.omalauncher.ui.files.windowDocuments
import dev.omalauncher.ui.files.windowParent
import dev.omalauncher.ui.settings.SettingsPage
import dev.omalauncher.ui.settings.rememberAddPhoneFolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun HyprFiles(
    runtime: Runtime,
    state: LauncherState,
    id: String,
    active: Boolean,
    focused: Boolean,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val installed = runtime.bootstrap.state.collectAsState().value == LinuxState.Installed
    val directories = runtime.windowDirectories
    val fs = remember(runtime) { FilesFs(runtime.proot.guestFs, runtime.phoneFolders) }
    var path by remember(directories, id, installed) { mutableStateOf(directories.current(id, installed)) }
    val parent = windowParent(path)
    var resumed by remember { mutableStateOf(false) }
    val available = active && resumed && !state.homeCovered && !state.homeMenuOpen && state.windowMenuId == null &&
        state.pulled == null && state.drawer.targetValue == 0f && runtime.widgets.openScreen == null
    val changes = runtime.phoneFolders.changes
    val scope = key(id, path, available, changes) { rememberCoroutineScope() }
    var reload by remember { mutableIntStateOf(0) }
    var listing by remember(id, path, changes) { mutableStateOf<Result<List<GuestEntry>>?>(null) }

    fun visit(folder: String) {
        directories.visit(id, folder)
        path = folder
    }

    LifecycleResumeEffect(Unit) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }

    LaunchedEffect(id, path, active, resumed, changes, reload) {
        if (!active || !resumed) return@LaunchedEffect
        val directory = path
        listing = withContext(Dispatchers.IO) {
            runCatching {
                if (!fs.isPhone(directory)) {
                    val dir = fs.host(directory)
                    check(dir.isDirectory && dir.canRead())
                }
                val entries = fs.list(directory, showHidden = false)
                if (fs.isPhone(directory)) windowDocuments(entries) else entries
            }
        }
    }

    fun open(entry: GuestEntry) {
        scope.launch {
            try {
                when (val target = withContext(Dispatchers.IO) { runtime.fileTarget(context, fs, entry) }) {
                    is FileTarget.Folder -> visit(target.path)
                    is FileTarget.Editor -> runtime.edit(target.path)
                    is FileTarget.Android -> context.openFileUri(target.uri, entry.name, false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, R.string.files_failed, Toast.LENGTH_SHORT).show()
                reload++
            }
        }
    }

    val addFolder = rememberAddPhoneFolder(runtime.phoneFolders)
    BackHandler(enabled = available && focused && parent != null) { parent?.let(::visit) }
    val ink = LocalWindowInk.current
    val tint = lerp(ink.text, ink.muted, 0.53f)
    val separator = ink.text.copy(alpha = 0.09f)
    val rows = listing?.getOrNull()
    val sources = path == PhoneSources
    BoxWithConstraints(modifier) {
        val compact = maxWidth <= 225.dp
        val short = maxHeight < 310.dp
        val fontSize = when {
            maxWidth <= 167.dp -> 13.sp
            compact -> 13.5.sp
            else -> 14.sp
        }
        val text = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = fontSize, letterSpacing = (-0.2).sp, color = ink.text)
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).testTag("windows-files-path")
                        .clickable(enabled = available, role = Role.Button, onClickLabel = stringResource(R.string.editor_show_in_files)) {
                            FilesActivity.openFromWindow(context, path)
                        }
                        .heightIn(min = 42.dp).padding(start = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WindowGlyph(if (fs.isPhone(path)) WindowIcon.Phone else WindowIcon.Home, tint)
                    BasicText(
                        when {
                            sources -> stringResource(R.string.files_place_phone_folders).replaceFirstChar(Char::titlecase)
                            path == FilesActivity.DEFAULT_PATH -> "~"
                            path.startsWith(FilesActivity.DEFAULT_PATH + "/") -> "~" + path.removePrefix(FilesActivity.DEFAULT_PATH)
                            else -> path.removePrefix(PhoneSources)
                        },
                        style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = tint),
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                if (parent != null) {
                    val up = stringResource(R.string.editor_key_up)
                    Box(
                        Modifier.testTag("windows-files-up").semantics { contentDescription = up }
                            .clickable(enabled = available, role = Role.Button) { visit(parent) }.size(42.dp),
                        contentAlignment = Alignment.Center,
                    ) { WindowGlyph(WindowIcon.Up, tint) }
                }
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(separator))
            key(id, path) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).testTag("windows-files-list"),
                    contentPadding = PaddingValues(vertical = 2.dp),
                ) {
                    if (sources) {
                        if (installed) {
                            item {
                                FileLine(stringResource(R.string.files_home).replaceFirstChar(Char::titlecase), WindowIcon.Home, text, tint, available) {
                                    visit(FilesActivity.DEFAULT_PATH)
                                }
                            }
                        }
                        item {
                            FileLine(stringResource(R.string.permissions_folders_add).replaceFirstChar(Char::titlecase), WindowIcon.Add, text, ink.accent, available, action = true, onClick = addFolder)
                        }
                        if (!installed) {
                            item {
                                FileLine(stringResource(R.string.window_setup_linux), WindowIcon.Terminal, text, tint, available, action = true) {
                                    state.show(SettingsPage.Linux)
                                }
                            }
                        }
                    }
                    if (listing?.isFailure == true) {
                        item {
                            FileLine(stringResource(R.string.files_failed) + " · " + stringResource(R.string.home_retry), WindowIcon.Reset, text, tint, available, action = true) {
                                reload++
                            }
                        }
                    } else if (rows != null) {
                        if (!sources && rows.isEmpty()) {
                            item { BasicText(stringResource(R.string.files_empty_folder).replaceFirstChar(Char::titlecase), Modifier.padding(12.dp), style = text.copy(color = ink.muted)) }
                        }
                        items(rows, key = { it.path }) { entry ->
                            FileLine(
                                entry.name,
                                if (entry.isDir) WindowIcon.Files else WindowIcon.File,
                                if (entry.isDir) text else text.copy(color = tint),
                                tint,
                                available,
                            ) { open(entry) }
                        }
                    }
                }
            }
            if (!short && !rows.isNullOrEmpty()) {
                Spacer(Modifier.fillMaxWidth().height(1.dp).background(separator))
                Box(Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(horizontal = 13.dp), contentAlignment = Alignment.CenterStart) {
                    BasicText(
                        pluralStringResource(R.plurals.files_items, rows.size, rows.size),
                        style = TextStyle(fontFamily = FontFamily.SansSerif, color = ink.muted, fontSize = 11.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private sealed interface FileTarget {
    class Folder(val path: String) : FileTarget
    class Editor(val path: String) : FileTarget
    class Android(val uri: Uri) : FileTarget
}

private fun Runtime.fileTarget(context: Context, fs: FilesFs, entry: GuestEntry): FileTarget {
    val path = fs.resolve(entry.path)
    if (entry.isDir) {
        if (path.startsWith(PhoneStorage.GUEST + "/")) {
            val grants = phoneFolders.folders().mapNotNull { folder -> folder.storagePath?.let { it to folder.name } }
            FilesFs.viaGrant(path, grants)?.let { return FileTarget.Folder(it) }
        }
        return FileTarget.Folder(path)
    }
    if (fs.isPhone(path)) return FileTarget.Android(checkNotNull(fs.uri(path)))
    val file = fs.host(path)
    check(file.isFile)
    if (isText(entry.name, file)) return FileTarget.Editor(path)
    return FileTarget.Android(FileProvider.getUriForFile(context, context.packageName + ".files", file))
}

@Composable
private fun FileLine(
    label: String,
    icon: WindowIcon,
    text: TextStyle,
    tint: Color,
    enabled: Boolean,
    action: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 46.dp).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        WindowGlyph(icon, tint)
        if (action) BasicText(label, style = text)
        else BasicText(label, style = text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
}
