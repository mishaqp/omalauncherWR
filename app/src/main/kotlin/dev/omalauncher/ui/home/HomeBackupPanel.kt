package dev.omalauncher.ui.home

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.App
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.storage.DesktopArchive
import dev.omalauncher.system.readUpTo
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDate
import java.util.zip.ZipException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class DesktopConfirmation(val desktop: DesktopBackup?) {
    val accepted = CompletableDeferred<Boolean>()
}

private data class RestorePreview(val before: HomeSnapshot, val after: HomeBackup)

private suspend fun HomeRestore.snapshot(runtime: Runtime): HomeSnapshot {
    val home = runtime.widgets.home
    home.settle()
    val pages = home.capture() ?: throw HomeChanged()
    val saved = capture(pages)
    if (home.capture() != pages) throw HomeChanged()
    return saved
}

private fun RestorePreview.check(runtime: Runtime) {
    val home = runtime.widgets.home
    if (home.capture() != before.screens) throw HomeChanged()
    if (before.backup.widgets != after.widgets || !after.fits(runtime.style.style) || !home.compatible(after.screens, after.apps)) throw HomeMismatch()
    val existing = before.backup.shortcuts
    val incoming = after.shortcuts
    if ((incoming - existing + (existing - incoming)).any { runtime.resolveStudioApp(it) == null }) throw HomeMismatch()
}

private fun LauncherState.showSnapshot(runtime: Runtime, saved: HomeSnapshot) {
    runtime.dockRecord = saved.dock
    studioPages.putAll(saved.studio)
}

@Composable
internal fun HomeBackupPanel(runtime: Runtime, state: LauncherState) {
    val context = LocalContext.current
    val service = remember(runtime, context) {
        HomeRestore(runtime.dock, runtime.studio, File(context.noBackupFilesDir, "oml-previous-home.json"))
    }
    val swap = remember(context) { DesktopGestures.swap(context) }
    var queued by remember { mutableStateOf(swap.queued) }
    var previous by remember { mutableStateOf(swap.canUndo) }
    var confirm by remember { mutableStateOf<DesktopConfirmation?>(null) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<RestorePreview?>(null) }
    var phase by remember { mutableIntStateOf(R.string.pages_loading) }
    var problemFile by remember { mutableStateOf("") }
    var notice by remember {
        val result = (context.applicationContext as? App)?.desktopResult
        mutableStateOf(result?.let { if (it) R.string.desktop_restored else R.string.desktop_failed })
    }
    LaunchedEffect(service) { undo = service.hasUndo() }

    fun run(block: suspend () -> Int?) {
        if (busy) return
        busy = true
        phase = R.string.pages_loading
        notice = null
        scope.launch {
            try {
                notice = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = when (e) {
                    is DesktopArchive.LimitExceeded -> R.string.desktop_limits
                    is BrokenDesktopWidget -> {
                        problemFile = e.widget
                        R.string.desktop_owl_error
                    }
                    is MissingDesktopPhoto -> {
                        problemFile = e.widget
                        R.string.desktop_photo_missing
                    }
                    is InvalidHomeBackup -> R.string.home_backup_invalid
                    is HomeMismatch -> R.string.home_backup_mismatch
                    is HomeChanged, is DockConflict, is StudioConflict -> R.string.home_backup_busy
                    is HomeRecovery -> R.string.home_backup_recovery
                    else -> R.string.home_backup_failed
                }
            } finally {
                applying = false
                queued = swap.queued
                previous = swap.canUndo
                confirm = null
                undo = service.hasUndo()
                busy = false
            }
        }
    }

    fun close() {
        if (!applying) state.backingUp = false
    }

    fun prepare(uri: Uri?) = run {
        val style = runtime.style.style
        val candidate = if (uri == null) service.previous(style) else withContext(Dispatchers.IO) {
            require(uri.scheme == "content")
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_HOME_BACKUP + 1) }
                ?: throw IOException()
            HomeBackup.decode(bytes, style)
        }
        val pending = RestorePreview(service.snapshot(runtime), candidate)
        pending.check(runtime)
        preview = pending
        null
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) run {
            val current = service.snapshot(runtime)
            val style = runtime.desktopStyle(current.backup)
            withContext(Dispatchers.IO) {
                require(uri.scheme == "content")
                val bytes = current.backup.encode(style)
                require(HomeBackup.decode(bytes, style) == current.backup)
                val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                stream.use { it.write(bytes) }
            }
            R.string.home_backup_saved
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) prepare(uri)
    }

    suspend fun stage(block: suspend (File) -> Int?): Int? {
        var directory: File? = null
        return try {
            val dir = withContext(Dispatchers.IO) {
                Files.createTempDirectory(context.cacheDir.toPath(), "desktop-").toFile().also { directory = it }
            }
            block(dir)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { directory?.deleteRecursively() }
        }
    }

    suspend fun requestRestore(desktop: DesktopBackup?): Int? {
        val prompt = DesktopConfirmation(desktop)
        confirm = prompt
        val accepted = prompt.accepted.await()
        confirm = null
        if (!accepted) return null
        applying = true
        phase = R.string.pages_loading
        withContext(NonCancellable + Dispatchers.IO) {
            if (desktop == null) swap.undo() else desktop.queue(swap)
        }
        return null
    }

    val exportZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) run {
            require(uri.scheme == "content")
            phase = R.string.desktop_collecting
            val current = service.snapshot(runtime)
            val style = runtime.desktopStyle(current.backup)
            val now = runtime.now.load()
            val gestures = DesktopGestures.capture(context)
            stage { dir ->
                withContext(Dispatchers.IO) {
                    DesktopBackup.capture(context.filesDir, dir, current.backup, style, now, gestures)
                }
                if (current != service.snapshot(runtime) || style != runtime.desktopStyle(current.backup) || now != runtime.now.load() ||
                    gestures != DesktopGestures.capture(context)) throw HomeChanged()
                phase = R.string.desktop_writing
                val receipt = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                    stream.use { DesktopArchive.write(dir, it) }
                }
                phase = R.string.desktop_checking
                val verified = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openInputStream(uri)?.use(receipt::matches)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
                when (verified) {
                    true -> R.string.desktop_verified
                    false -> R.string.desktop_corrupt
                    null -> R.string.desktop_unverified
                }
            }
        }
    }
    val importZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run {
            require(uri.scheme == "content")
            phase = R.string.desktop_checking
            stage { dir ->
                val desktop = try {
                    withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri) ?: throw IOException()
                        input.use { DesktopArchive.read(it, dir) }
                        DesktopBackup.prepare(dir)
                    }
                } catch (e: Exception) {
                    return@stage when (e) {
                        is CancellationException, is MissingDesktopPhoto, is BrokenDesktopWidget, is DesktopArchive.LimitExceeded -> throw e
                        is ZipException, is EOFException, is InvalidHomeBackup -> R.string.desktop_invalid
                        is IOException, is SecurityException -> R.string.desktop_import_io
                        else -> R.string.desktop_invalid
                    }
                }
                requestRestore(desktop)
            }
        }
    }

    fun pick(launch: () -> Unit) {
        try {
            launch()
        } catch (_: RuntimeException) {
            notice = R.string.home_backup_failed
        }
    }

    BackHandler { close() }
    OverlayPanel(stringResource(R.string.home_backup_title), ::close, contentWidth = ReadingWidth, onBack = null) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText(stringResource(R.string.desktop_scope), Modifier.card(), style = Mono.copy(color = Palette.muted))
            notice?.let { code ->
                val message = when {
                    code != R.string.desktop_restored -> code
                    !runtime.widgets.home.ready -> R.string.desktop_wait
                    runtime.widgets.home.errors.isNotEmpty() -> R.string.desktop_failed
                    else -> code
                }
                val color = when (message) {
                    R.string.home_backup_saved, R.string.home_backup_restored, R.string.desktop_verified, R.string.desktop_restored -> Palette.accent
                    R.string.desktop_wait -> Palette.muted
                    else -> Palette.red
                }
                val text = when (message) {
                    R.string.desktop_owl_error, R.string.desktop_photo_missing -> stringResource(message, problemFile)
                    else -> stringResource(message)
                }
                BasicText(text, style = Mono.copy(color = color))
            }
            if (!busy && runtime.androidApps.listingFailed) {
                BasicText(stringResource(R.string.desktop_catalog_loading), style = Mono)
                CatalogRetry(runtime)
            }
            if (busy) {
                BasicText(stringResource(phase), style = Mono)
            } else if (queued) {
                BasicText(stringResource(R.string.desktop_pending), style = Mono.copy(color = Palette.accent))
                BracketAction(stringResource(R.string.desktop_cancel), Palette.foreground) {
                    run { withContext(Dispatchers.IO) { swap.cancel() }; null }
                }
            } else {
                BracketAction(stringResource(R.string.desktop_export), Palette.accent) {
                    pick { exportZip.launch("OML-${LocalDate.now()}.zip") }
                }
                BracketAction(stringResource(R.string.desktop_review), Palette.accent) {
                    pick { importZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
                }
                if (previous) BracketAction(stringResource(R.string.desktop_undo), Palette.foreground) {
                    run { requestRestore(null) }
                }
                BasicText(stringResource(R.string.desktop_layout), style = Mono)
                BasicText(stringResource(R.string.home_backup_scope), Modifier.card(), style = Mono.copy(color = Palette.muted))
                BracketAction(stringResource(R.string.home_backup_export), Palette.accent) {
                    pick { save.launch("OML-${LocalDate.now()}.json") }
                }
                BracketAction(stringResource(R.string.home_backup_import), Palette.accent) {
                    pick { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                }
                if (undo) BracketAction(stringResource(R.string.home_backup_undo), Palette.foreground) { prepare(null) }
            }
        }
    }
    confirm?.let { prompt ->
        DesktopConfirmationDialog(runtime, prompt.desktop) { prompt.accepted.complete(it) }
    }
    preview?.let { pending ->
        val next = pending.after
        val detail = stringResource(R.string.home_backup_detail, next.main.pages.size, next.pinCount, next.dock.items.size)
        ConfirmDialog(
            stringResource(R.string.home_backup_confirm),
            detail + "\n\n" + stringResource(R.string.home_backup_replace),
            stringResource(R.string.home_backup_apply),
            { preview = null },
        ) {
            preview = null
            run {
                pending.check(runtime)
                applying = true
                withContext(NonCancellable) {
                    try {
                        val saved = service.apply(pending.before, next, runtime.desktopStyle(pending.before.backup)) {
                            pending.check(runtime)
                            runtime.widgets.home.restore(pending.before.screens, next.screens, next.apps)
                        }
                        state.showSnapshot(runtime, saved)
                    } catch (error: Exception) {
                        runCatching { service.snapshot(runtime) }.getOrNull()?.let { state.showSnapshot(runtime, it) }
                        throw error
                    }
                }
                R.string.home_backup_restored
            }
        }
    }
}

@Composable
private fun CatalogRetry(runtime: Runtime) {
    BracketAction(stringResource(R.string.home_retry), Palette.accent) { runtime.androidApps.checkShortcutAccess() }
}

@Composable
private fun DesktopConfirmationDialog(runtime: Runtime, desktop: DesktopBackup?, decide: (Boolean) -> Unit) {
    val review = desktop?.review
    val missing by remember(runtime, review) {
        derivedStateOf {
            if (review == null || !runtime.androidApps.listed || !runtime.linuxApps.listed) null else review.missing(
                runtime.androidApps.byKey.keys,
                runtime.androidApps.shortcuts.mapTo(HashSet()) { it.key },
                runtime.linuxApps.apps.mapTo(HashSet()) { it.id },
            )
        }
    }
    DialogFrame({ decide(false) }) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BasicText(stringResource(R.string.desktop_confirm), style = Mono.copy(fontSize = TextSize.Title))
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (desktop == null || review == null) {
                    item { BasicText(stringResource(R.string.desktop_undo), style = Mono) }
                } else {
                    item {
                        BasicText(stringResource(R.string.desktop_checked), style = Mono.copy(color = Palette.accent))
                        BasicText(stringResource(R.string.desktop_detail, desktop.pages, desktop.widgets, desktop.media), style = Mono)
                        BasicText(stringResource(R.string.desktop_contents, review.folders, review.dock, review.pins), style = Mono)
                        if (review.androidWidgets > 0) {
                            BasicText(stringResource(R.string.android_widget_restore, review.androidWidgets), style = Mono)
                        }
                    }
                }
                item { BasicText(stringResource(R.string.desktop_warning), style = Mono.copy(color = Palette.muted)) }
                if (review != null) {
                    val unavailable = missing
                    if (unavailable == null) {
                        item { BasicText(stringResource(R.string.desktop_catalog_loading), style = Mono) }
                    } else if (unavailable.isNotEmpty()) {
                        item { BasicText(stringResource(R.string.desktop_missing, unavailable.size), style = Mono.copy(color = Palette.red)) }
                        items(unavailable) { key ->
                            BasicText(key.substringAfter(':'), style = Mono, maxLines = 3)
                        }
                    }
                    if (review.linux.isNotEmpty()) {
                        item { BasicText(stringResource(R.string.desktop_linux), style = Mono.copy(color = Palette.accent)) }
                        items(review.linux) { name -> BasicText(name, style = Mono) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                BracketAction(stringResource(R.string.files_cancel), Palette.muted) { decide(false) }
                if (review != null && runtime.androidApps.listingFailed) {
                    CatalogRetry(runtime)
                } else if (review == null || missing != null) {
                    BracketAction(stringResource(R.string.home_backup_apply), Palette.red) { decide(true) }
                }
            }
        }
    }
}
