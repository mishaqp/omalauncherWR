package dev.omalauncher.ui.home

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.system.readUpTo
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.card
import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    if (before.backup.widgets != after.widgets || !home.compatible(after.screens, after.apps)) throw HomeMismatch()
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
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<RestorePreview?>(null) }
    var notice by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(service) { undo = service.hasUndo() }

    fun run(block: suspend () -> Int?) {
        if (busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                notice = block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = when (e) {
                    is InvalidHomeBackup -> R.string.home_backup_invalid
                    is HomeMismatch -> R.string.home_backup_mismatch
                    is HomeChanged, is DockConflict, is StudioConflict -> R.string.home_backup_busy
                    is HomeRecovery -> R.string.home_backup_recovery
                    else -> R.string.home_backup_failed
                }
            } finally {
                applying = false
                undo = service.hasUndo()
                busy = false
            }
        }
    }

    fun close() {
        if (!applying) state.backingUp = false
    }

    fun prepare(uri: Uri?) = run {
        val candidate = if (uri == null) service.previous() else withContext(Dispatchers.IO) {
            require(uri.scheme == "content")
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readUpTo(MAX_HOME_BACKUP + 1) }
                ?: throw IOException()
            HomeBackup.decode(bytes)
        }
        val pending = RestorePreview(service.snapshot(runtime), candidate)
        pending.check(runtime)
        preview = pending
        null
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) run {
            val current = service.snapshot(runtime)
            withContext(Dispatchers.IO) {
                require(uri.scheme == "content")
                val bytes = current.backup.encode()
                require(HomeBackup.decode(bytes) == current.backup)
                val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                stream.use { it.write(bytes) }
            }
            R.string.home_backup_saved
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) prepare(uri)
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
            BasicText(stringResource(R.string.home_backup_scope), Modifier.card(), style = Mono.copy(color = Palette.muted))
            if (busy) {
                BasicText(stringResource(R.string.pages_loading), style = Mono)
            } else {
                BracketAction(stringResource(R.string.home_backup_export), Palette.accent) {
                    pick { save.launch("OML-${LocalDate.now()}.json") }
                }
                BracketAction(stringResource(R.string.home_backup_import), Palette.accent) {
                    pick { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
                }
                if (undo) BracketAction(stringResource(R.string.home_backup_undo), Palette.foreground) { prepare(null) }
                notice?.let {
                    val ok = it == R.string.home_backup_saved || it == R.string.home_backup_restored
                    BasicText(stringResource(it), style = Mono.copy(color = if (ok) Palette.accent else Palette.red))
                }
            }
        }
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
                        val saved = service.apply(pending.before, next) {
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
